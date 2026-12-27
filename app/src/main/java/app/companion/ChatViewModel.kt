package app.companion

import android.app.Application
import android.net.Uri
import java.io.File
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
                val started = System.currentTimeMillis()
                var firstSeen = false
                _modelStatus.value = "Thinking..."
                model.reply(turns).collect { partial ->
                    if (!firstSeen) {
                        firstSeen = true
                        val seconds = (System.currentTimeMillis() - started) / 1000.0
                        _modelStatus.value = "First words after %.1fs".format(seconds)
                    }
                    dao.updateText(replyId, partial)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (replyId != 0L) dao.updateText(replyId, "Sorry, I couldn't reply: ${e.message}")
            } finally {
                _busy.value = false
                (model as? LlamaModel)?.let {
                    val stats = it.lastStats
                    _modelStatus.value = if (stats.isEmpty()) "Model: ${it.name}" else "${it.name}: $stats"
                }
            }
        }
    }

    /** Copies the GGUF file picked by the user into app storage, then loads it. */
    fun loadModel(uri: Uri) {
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            val name = uri.lastPathSegment?.substringAfterLast('/') ?: "model.gguf"
            try {
                // Unload first: the old file is memory-mapped and must not be overwritten underneath it.
                (model as? LlamaModel)?.close()
                model = PlaceholderModel()

                val file = withContext(Dispatchers.IO) {
                    copyModel(uri) { copied -> _modelStatus.value = "Copying $name: $copied" }
                }

                _modelStatus.value = "Loading $name..."
                val threads = minOf(LlamaModel.THREADS, Runtime.getRuntime().availableProcessors())
                val handle = withContext(Dispatchers.IO) {
                    NativeLlm.nativeLoad(file.absolutePath, threads, LlamaModel.CONTEXT_TOKENS)
                }
                if (handle == 0L) error(NativeLlm.nativeLastError())

                model = LlamaModel(handle, name)
                _modelStatus.value = "Model: $name"
            } catch (e: Exception) {
                _modelStatus.value = "Couldn't load $name: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    private fun copyModel(uri: Uri, onProgress: (String) -> Unit): File {
        val app = getApplication<Application>()
        val target = File(app.filesDir, "model.gguf")
        val input = app.contentResolver.openInputStream(uri) ?: error("can't open the file")
        input.use { src ->
            target.outputStream().use { dst ->
                val buffer = ByteArray(1 shl 20)
                var total = 0L
                var lastReport = 0L
                while (true) {
                    val read = src.read(buffer)
                    if (read < 0) break
                    dst.write(buffer, 0, read)
                    total += read
                    if (total - lastReport >= (64L shl 20)) {
                        lastReport = total
                        onProgress("${total shr 20} MB")
                    }
                }
            }
        }
        return target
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
