package app.companion

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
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
    private val modelsDir = File(app.filesDir, "models").apply { mkdirs() }
    private val activeFile = File(app.filesDir, "active.gguf")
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

    private val _modelStatus = MutableStateFlow("No model loaded. Open Models to load one.")
    val modelStatus: StateFlow<String> = _modelStatus

    private val _installed = MutableStateFlow<List<LocalModel>>(emptyList())
    val installed: StateFlow<List<LocalModel>> = _installed

    private val _activeName = MutableStateFlow(settingsStore.activeName())
    val activeName: StateFlow<String?> = _activeName

    /** Download progress by file name. -1 means the size is unknown. */
    private val _downloads = MutableStateFlow<Map<String, Float>>(emptyMap())
    val downloads: StateFlow<Map<String, Float>> = _downloads

    private val _downloadFolder = MutableStateFlow(settingsStore.downloadFolder())
    val downloadFolder: StateFlow<String?> = _downloadFolder

    init {
        refreshInstalled()
        // Load the model used last time from the copy kept in app storage.
        val name = settingsStore.activeName()
        if (name != null && activeFile.exists()) {
            runBusy { loadActive(name) }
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

    /** Copies a .gguf file the user picked into the download folder (or app storage). */
    fun importModel(uri: Uri) = runBusy {
        val name = displayName(uri)
        _modelStatus.value = "Importing $name..."
        withContext(Dispatchers.IO) {
            copyStream(uri, openNewModel(name)) { done ->
                _modelStatus.value = "Importing $name: ${done shr 20} MB"
            }
        }
        refreshInstalled()
        _modelStatus.value = "Imported $name. Open Models to load it."
    }

    /** Makes an installed model the active one. Its file is copied once into app storage. */
    fun activate(item: LocalModel) = runBusy {
        unloadModel()
        if (settingsStore.activeSource() != item.uri.toString() || !activeFile.exists()) {
            withContext(Dispatchers.IO) {
                copyStream(item.uri, activeFile.outputStream()) { done ->
                    _modelStatus.value = "Preparing ${item.name}: ${done shr 20} MB"
                }
            }
        }
        settingsStore.setActive(item.uri.toString(), item.name)
        _activeName.value = item.name
        loadActive(item.name)
    }

    fun deleteModel(item: LocalModel) {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val deleted = if (item.uri.scheme == "file") {
                File(item.uri.path ?: "").delete()
            } else {
                DocumentFile.fromSingleUri(app, item.uri)?.delete() == true
            }
            _modelStatus.value = if (deleted) "Deleted ${item.name}" else "Couldn't delete ${item.name}"
            refreshInstalled()
        }
    }

    /** Downloads a file from Hugging Face into the download folder (or app storage). */
    fun download(url: String, fileName: String) {
        if (_downloads.value.containsKey(fileName)) return
        setProgress(fileName, 0f)
        _modelStatus.value = "Downloading $fileName..."
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 60_000
                    instanceFollowRedirects = true
                }
                try {
                    if (conn.responseCode !in 200..299) error("server answered ${conn.responseCode}")
                    val total = conn.contentLengthLong
                    var done = 0L
                    var lastShown = 0L
                    conn.inputStream.use { src ->
                        openNewModel(fileName).use { dst ->
                            val buffer = ByteArray(1 shl 16)
                            while (true) {
                                val n = src.read(buffer)
                                if (n < 0) break
                                dst.write(buffer, 0, n)
                                done += n
                                if (done - lastShown >= (4L shl 20)) {
                                    lastShown = done
                                    setProgress(fileName, if (total > 0) done.toFloat() / total else -1f)
                                }
                            }
                        }
                    }
                    _modelStatus.value = "Downloaded $fileName"
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                _modelStatus.value = "Download failed for $fileName: ${e.message}"
            } finally {
                _downloads.value = _downloads.value - fileName
                refreshInstalled()
            }
        }
    }

    fun setDownloadFolder(uri: String?) {
        settingsStore.setDownloadFolder(uri)
        _downloadFolder.value = uri
        refreshInstalled()
    }

    /** Lists the .gguf files in the download folder (or app storage). */
    fun refreshInstalled() {
        viewModelScope.launch {
            _installed.value = withContext(Dispatchers.IO) { listInstalled() }
        }
    }

    /** Reloads the active model when threads or context size changed. */
    fun applyModelSettings() {
        val s = _settings.value
        if (s.threads == loadedThreads && s.contextTokens == loadedContext) return
        val name = settingsStore.activeName() ?: return
        if (!activeFile.exists()) return
        runBusy { loadActive(name) }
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

    private suspend fun loadActive(name: String) {
        unloadModel()
        _modelStatus.value = "Loading $name..."
        val s = _settings.value
        val handle = withContext(Dispatchers.IO) {
            NativeLlm.nativeLoad(activeFile.absolutePath, s.threads, s.contextTokens)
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

    private fun setProgress(fileName: String, progress: Float) {
        _downloads.value = _downloads.value + (fileName to progress)
    }

    private fun listInstalled(): List<LocalModel> {
        val app = getApplication<Application>()
        val folder = settingsStore.downloadFolder()
        if (folder != null) {
            val dir = DocumentFile.fromTreeUri(app, Uri.parse(folder)) ?: return emptyList()
            return dir.listFiles()
                .filter { it.isFile && (it.name ?: "").endsWith(".gguf", ignoreCase = true) }
                .map { LocalModel(it.name ?: "model.gguf", it.length(), it.uri) }
                .sortedBy { it.name }
        }
        return (modelsDir.listFiles() ?: emptyArray())
            .filter { it.name.endsWith(".gguf", ignoreCase = true) }
            .map { LocalModel(it.name, it.length(), Uri.fromFile(it)) }
            .sortedBy { it.name }
    }

    /** Opens a new file for writing in the download folder, or in app storage if none is set. */
    private fun openNewModel(name: String): OutputStream {
        val app = getApplication<Application>()
        val folder = settingsStore.downloadFolder()
        if (folder != null) {
            val dir = DocumentFile.fromTreeUri(app, Uri.parse(folder))
                ?: error("the download folder is not available")
            dir.findFile(name)?.delete()
            val file = dir.createFile("application/octet-stream", name)
                ?: error("can't create $name in the download folder")
            return app.contentResolver.openOutputStream(file.uri) ?: error("can't write $name")
        }
        return File(modelsDir, name).outputStream()
    }

    private fun copyStream(src: Uri, out: OutputStream, onProgress: (Long) -> Unit) {
        val input = getApplication<Application>().contentResolver.openInputStream(src)
            ?: error("can't open the file")
        input.use { ins ->
            out.use { dst ->
                val buffer = ByteArray(1 shl 20)
                var total = 0L
                var lastReport = 0L
                while (true) {
                    val read = ins.read(buffer)
                    if (read < 0) break
                    dst.write(buffer, 0, read)
                    total += read
                    if (total - lastReport >= (64L shl 20)) {
                        lastReport = total
                        onProgress(total)
                    }
                }
            }
        }
    }

    private fun displayName(uri: Uri): String {
        val fromProvider = getApplication<Application>().contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        return fromProvider ?: uri.lastPathSegment?.substringAfterLast('/') ?: "model.gguf"
    }

    override fun onCleared() {
        (model as? LlamaModel)?.close()
        super.onCleared()
    }

    private companion object {
        const val HISTORY_LIMIT = 20
    }
}
