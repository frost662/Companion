package app.companion

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = ChatDatabase.create(app).chatDao()
    private val profileStore = ProfileStore(app)
    private var model: LanguageModel = PlaceholderModel()

    val messages: StateFlow<List<ChatMessage>> = dao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _profile = MutableStateFlow(profileStore.load())
    val profile: StateFlow<CompanionProfile> = _profile

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private val _modelStatus = MutableStateFlow("No model loaded. Tap Model to pick a .gguf file.")
    val modelStatus: StateFlow<String> = _modelStatus

    fun send(text: String) {
        val message = text.trim()
        if (message.isEmpty() || _busy.value) return

        viewModelScope.launch {
            _busy.value = true
            var replyId = 0L
            try {
                val history = dao.latest(HISTORY_LIMIT).reversed()
                val turns = PromptBuilder.build(_profile.value, history, message)
                dao.insert(ChatMessage(role = ROLE_USER, text = message))
                replyId = dao.insert(ChatMessage(role = ROLE_COMPANION, text = ""))
                model.reply(turns).collect { partial -> dao.updateText(replyId, partial) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (replyId != 0L) dao.updateText(replyId, "Sorry, I couldn't reply: ${e.message}")
            } finally {
                _busy.value = false
            }
        }
    }

    /** Loads a GGUF file picked by the user. The file is read in place, never copied. */
    fun loadModel(uri: Uri) {
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            _modelStatus.value = "Loading model..."
            try {
                val path = withContext(Dispatchers.IO) {
                    val pfd = getApplication<Application>().contentResolver.openFileDescriptor(uri, "r")
                        ?: error("can't open the file")
                    // Keep the descriptor open for the model's lifetime; llama.cpp reads it through /proc.
                    "/proc/self/fd/${pfd.detachFd()}"
                }
                val threads = minOf(LlamaModel.THREADS, Runtime.getRuntime().availableProcessors())
                val handle = withContext(Dispatchers.IO) {
                    NativeLlm.nativeLoad(path, threads, LlamaModel.CONTEXT_TOKENS)
                }
                check(handle != 0L) { "this file isn't a model llama.cpp can load" }

                (model as? LlamaModel)?.close()
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "model"
                model = LlamaModel(handle, name)
                _modelStatus.value = "Model: $name"
            } catch (e: Exception) {
                _modelStatus.value = "Couldn't load model: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    fun saveProfile(profile: CompanionProfile) {
        profileStore.save(profile)
        _profile.value = profile
    }

    override fun onCleared() {
        (model as? LlamaModel)?.close()
        super.onCleared()
    }

    private companion object {
        const val HISTORY_LIMIT = 20
    }
}
