package app.companion

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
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
    private val settingsStore = SettingsStore(app)
    private val modelFile = File(app.filesDir, "model.gguf")
    private var model: LanguageModel = PlaceholderModel()

    // Threads and context size are fixed when a model loads, so remember what it was loaded with.
    private var loadedThreads = 0
    private var loadedContext = 0

    val messages: StateFlow<List<ChatMessage>> = dao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _profile = MutableStateFlow(profileStore.load())
    val profile: StateFlow<CompanionProfile> = _profile

    private val _settings = MutableStateFlow(settingsStore.load())
    val settings: StateFlow<InferenceSettings> = _settings

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private val _modelStatus = MutableStateFlow("No model loaded. Tap the model icon to pick a .gguf file.")
    val modelStatus: StateFlow<String> = _modelStatus

    init {
        // Load the model used last time from the copy kept in app storage.
        val saved = settingsStore.modelName()
        if (saved != null && modelFile.exists()) {
            runBusy { loadModelFile(saved) }
        }
    }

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
                model.reply(turns, _settings.value).collect { partial ->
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

    /** Copies the GGUF file the user picked into app storage, then loads it. */
    fun pickModel(uri: Uri) = runBusy {
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "model.gguf"
        // Release the old model first: its file may be memory-mapped and must not change underneath it.
        unloadModel()
        withContext(Dispatchers.IO) {
            copyModel(uri) { copied -> _modelStatus.value = "Copying $name: $copied" }
        }
        settingsStore.setModelName(name)
        loadModelFile(name)
    }

    /** Loads the model again if threads or context size changed since it was loaded. */
    fun applyModelSettings() {
        val s = _settings.value
        if (s.threads == loadedThreads && s.contextTokens == loadedContext) return
        val name = settingsStore.modelName() ?: return
        if (!modelFile.exists()) return
        runBusy { loadModelFile(name) }
    }

    fun changeSettings(newSettings: InferenceSettings) {
        _settings.value = newSettings
        settingsStore.save(newSettings)
    }

    fun saveProfile(profile: CompanionProfile) {
        profileStore.save(profile)
        _profile.value = profile
    }

    private fun runBusy(block: suspend () -> Unit) {
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _modelStatus.value = "Couldn't load model: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    private suspend fun loadModelFile(name: String) {
        unloadModel()
        _modelStatus.value = "Loading $name..."
        val s = _settings.value
        val handle = withContext(Dispatchers.IO) {
            NativeLlm.nativeLoad(modelFile.absolutePath, s.threads, s.contextTokens)
        }
        if (handle == 0L) error(NativeLlm.nativeLastError())
        model = LlamaModel(handle, name)
        loadedThreads = s.threads
        loadedContext = s.contextTokens
        _modelStatus.value = "Model: $name"
    }

    private fun unloadModel() {
        (model as? LlamaModel)?.close()
        model = PlaceholderModel()
    }

    private fun copyModel(uri: Uri, onProgress: (String) -> Unit) {
        val input = getApplication<Application>().contentResolver.openInputStream(uri)
            ?: error("can't open the file")
        input.use { src ->
            modelFile.outputStream().use { dst ->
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
    }

    override fun onCleared() {
        (model as? LlamaModel)?.close()
        super.onCleared()
    }

    private companion object {
        const val HISTORY_LIMIT = 20
    }
}
