package app.companion

import android.app.Application
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.Vad
import android.content.Context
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ChatViewModel(private val app: Application) : AndroidViewModel(app) {
    private val dao = ChatDatabase.create(app).chatDao()
    private val profileStore = ProfileStore(app)
    private val settingsStore = SettingsStore(app)
    private val characterStore = CharacterStore(app)
    private val modelsDir = File(app.filesDir, "models").apply { mkdirs() }

    // Only models picked from a system-picked folder need a copy, because llama.cpp needs a real file path.
    // The copy lives in the cache folder (Android may clear it), and only one copy is ever kept.
    private val cacheModel = File(app.cacheDir, "active-model.gguf")
    private val partialCopy = File(app.cacheDir, "active-model.part")
    private var model: LanguageModel = PlaceholderModel()

    // Threads and context size are fixed when a model loads, so remember what it was loaded with.
    private var loadedThreads = 0
    private var loadedContext = 0

    private val speech = SpeechEngine(app)
    private val narratorSpeaking = MutableStateFlow<String?>(null)

    /** What is being read aloud: "m<messageId>" for a reply, "preview", "voice" in voice chat, or null. */
    val speaking: StateFlow<String?> = combine(speech.speaking, narratorSpeaking) { phone, piper -> piper ?: phone }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val ttsVoices: StateFlow<List<VoiceOption>> = speech.voices
    val ttsVoice: StateFlow<String?> = speech.voice

    // Voice models: which Piper voice speaks, what is installed, and downloads in progress.
    private val voicePrefs = app.getSharedPreferences("companion_voice", Context.MODE_PRIVATE)
    private val _piperVoice = MutableStateFlow(voicePrefs.getString("tts_model", "") ?: "")
    /** The downloaded Piper voice that speaks replies, or "" for the phone's own voice. */
    val piperVoice: StateFlow<String> = _piperVoice
    private val _voiceInstalled = MutableStateFlow(VoiceModels.installedIds(app))
    val voiceInstalled: StateFlow<Set<String>> = _voiceInstalled
    private val _voiceDownloads = MutableStateFlow<Map<String, Float>>(emptyMap())
    val voiceDownloads: StateFlow<Map<String, Float>> = _voiceDownloads
    private val _voiceNotice = MutableStateFlow("")
    val voiceNotice: StateFlow<String> = _voiceNotice

    private val _voiceChat = MutableStateFlow(VoiceChatState.OFF)
    val voiceChat: StateFlow<VoiceChatState> = _voiceChat

    private var narrator: Narrator? = null
    private var narratorModel = ""
    private var narrationJob: Job? = null
    private var voiceJob: Job? = null
    private var ears: Ears? = null

    fun toggleSpeak(message: ChatMessage) {
        val key = "m${message.id}"
        if (speaking.value == key) stopSpeaking() else say(message.text, key)
    }

    /** Reads a reply aloud with the chosen voice: a downloaded Piper voice, or the phone's own voice. */
    private fun say(text: String, key: String) {
        stopSpeaking()
        val model = pickedPiper()
        if (model == null) {
            speech.speak(text, key)
        } else {
            narrationJob = viewModelScope.launch(Dispatchers.IO) { narrateNow(text, key, model) }
        }
    }

    fun stopSpeaking() {
        speech.stop()
        narrationJob?.cancel()
        narrationJob = null
        narratorSpeaking.value = null
    }

    fun setVoice(name: String) = speech.setVoice(name)

    fun previewVoice(name: String, sample: String) = speech.speak(sample, "preview", name)

    /** Plays a voice sample with a downloaded Piper voice. */
    fun previewModel(id: String, sample: String) {
        stopSpeaking()
        narrationJob = viewModelScope.launch(Dispatchers.IO) { narrateNow(sample, "preview", id) }
    }

    /** Chooses the voice for replies: a downloaded Piper voice, or "" for the phone's own voice. */
    fun usePiperVoice(id: String) {
        voicePrefs.edit().putString("tts_model", id).apply()
        _piperVoice.value = id
    }

    /** The chosen Piper voice, if it is downloaded. */
    private fun pickedPiper(): String? {
        val id = _piperVoice.value
        val model = VoiceModels.find(id) ?: return null
        return id.takeIf { VoiceModels.isInstalled(app, model) }
    }

    /** Generates and plays text with a Piper voice. Returns when playback ends or is stopped. */
    private suspend fun narrateNow(text: String, key: String, modelId: String) {
        val spoken = cleanForSpeech(text)
        if (spoken.isEmpty()) return
        try {
            val n = narratorFor(modelId) ?: return
            narratorSpeaking.value = key
            val audio = n.generate(spoken)
            n.play(audio) { narratorSpeaking.value != key }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            _voiceNotice.value = "Couldn't speak: ${e.message}"
        } finally {
            if (narratorSpeaking.value == key) narratorSpeaking.value = null
        }
    }

    @Synchronized
    private fun narratorFor(modelId: String): Narrator? {
        if (narrator != null && narratorModel == modelId) return narrator
        val files = VoiceModels.piperFiles(app, modelId) ?: return null
        narrator?.release()
        narrator = null
        return Narrator(files[0], files[1]).also {
            narrator = it
            narratorModel = modelId
        }
    }

    /** Downloads a voice model in the background and reports progress. */
    fun downloadVoice(model: VoiceModel) {
        if (_voiceDownloads.value.containsKey(model.id)) return
        _voiceDownloads.value = _voiceDownloads.value + (model.id to 0f)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                VoiceModels.install(app, model) { fraction ->
                    _voiceDownloads.value = _voiceDownloads.value + (model.id to fraction)
                }
                _voiceNotice.value = "${model.title} is ready"
            } catch (e: Exception) {
                _voiceNotice.value = "Couldn't download ${model.title}: ${e.message}"
            } finally {
                _voiceDownloads.value = _voiceDownloads.value - model.id
                _voiceInstalled.value = VoiceModels.installedIds(app)
            }
        }
    }

    /** Starts or stops hands-free voice chat. The microphone permission must already be granted. */
    fun toggleVoiceChat() {
        if (_voiceChat.value == VoiceChatState.OFF) startVoiceChat() else stopVoiceChat()
    }

    private fun startVoiceChat() {
        _voiceChat.value = VoiceChatState.LOADING
        voiceJob = viewModelScope.launch(Dispatchers.IO) {
            var recorder: AudioRecord? = null
            var detector: Vad? = null
            try {
                val listener = loadEars()
                    ?: error("download the Whisper and Silero voice models in Settings first")
                detector = listener.newDetector()
                val bufferSize = maxOf(
                    AudioRecord.getMinBufferSize(Ears.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT),
                    16_384,
                )
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    Ears.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_FLOAT,
                    bufferSize,
                )
                recorder.startRecording()
                val chunk = FloatArray(512)
                _voiceChat.value = VoiceChatState.LISTENING
                while (isActive) {
                    val n = recorder.read(chunk, 0, chunk.size, AudioRecord.READ_BLOCKING)
                    // Audio is skipped while the reply is made and spoken, so the phone doesn't hear itself.
                    if (n <= 0 || _voiceChat.value != VoiceChatState.LISTENING) continue
                    detector.acceptWaveform(chunk.copyOf(n))
                    while (!detector.empty()) {
                        val heard = listener.transcribe(detector.front().samples).trim()
                        detector.pop()
                        if (heard.isNotEmpty()) answerAloud(heard)
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _voiceNotice.value = "Voice chat stopped: ${e.message}"
                _modelStatus.value = "Voice chat stopped: ${e.message}"
            } finally {
                recorder?.let {
                    runCatching { it.stop() }
                    it.release()
                }
                detector?.release()
                _voiceChat.value = VoiceChatState.OFF
            }
        }
    }

    fun stopVoiceChat() {
        _voiceChat.value = VoiceChatState.OFF
        voiceJob?.cancel()
        voiceJob = null
        stopSpeaking()
    }

    /** Sends what was heard, waits for the reply, and speaks it. */
    private suspend fun answerAloud(heard: String) {
        _voiceChat.value = VoiceChatState.THINKING
        send(heard)
        withTimeoutOrNull(3_000) { busy.first { it } }
        busy.first { !it }
        val reply = latestReply() ?: return
        _voiceChat.value = VoiceChatState.SPEAKING
        speakAloud(reply)
        delay(400)
        if (_voiceChat.value != VoiceChatState.OFF) _voiceChat.value = VoiceChatState.LISTENING
    }

    /**
     * With voice on, a reply that finishes on its own (regenerate, extend, edit, or a
     * reply the voice loop didn't ask for) is read aloud with the chosen voice.
     * While the voice loop is thinking it speaks the reply itself, so nothing is spoken twice.
     */
    private suspend fun autoSpeak(text: String) {
        val state = _voiceChat.value
        if (state == VoiceChatState.OFF || state == VoiceChatState.THINKING) return
        if (cleanForSpeech(text).isEmpty()) return
        _voiceChat.value = VoiceChatState.SPEAKING
        try {
            speakAloud(text)
        } finally {
            delay(400)
            if (_voiceChat.value == VoiceChatState.SPEAKING) _voiceChat.value = VoiceChatState.LISTENING
        }
    }

    /** Speaks text with the chosen voice and returns when it has finished. Generates on the IO thread. */
    private suspend fun speakAloud(text: String) = withContext(Dispatchers.IO) {
        val model = pickedPiper()
        if (model != null) {
            narrateNow(text, "voice", model)
        } else {
            speech.speak(text, "voice")
            withTimeoutOrNull(60_000) { speaking.first { it != "voice" } }
        }
    }

    private suspend fun latestReply(): String? {
        val last = dao.latest(_chatId.value, _threadId.value, 1).firstOrNull() ?: return null
        return last.takeIf { it.role == ROLE_COMPANION }?.text?.takeIf { it.isNotBlank() }
    }

    @Synchronized
    private fun loadEars(): Ears? {
        ears?.let { return it }
        val whisper = VoiceModels.whisperFiles(app) ?: return null
        val detector = VoiceModels.detectorFile(app) ?: return null
        return Ears(whisper, detector).also { ears = it }
    }

    /** The chat currently shown: 0 for the default companion, otherwise a character's id. */
    private val _chatId = MutableStateFlow(settingsStore.activeCharacterId())
    val activeCharacterId: StateFlow<Long> = _chatId

    // Each character remembers which of its chats was open.
    private val chatPrefs = app.getSharedPreferences("companion_chats", Context.MODE_PRIVATE)
    private val _threadId = MutableStateFlow(chatPrefs.getLong("thread_${_chatId.value}", 0L))

    /** The open chat of the current character. 0 is the original chat. */
    val activeThreadId: StateFlow<Long> = _threadId

    val messages: StateFlow<List<ChatMessage>> = combine(_chatId, _threadId) { c, t -> c to t }
        .flatMapLatest { (c, t) -> dao.observe(c, t) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The current character's chats. The original chat is always listed, last. */
    val threads: StateFlow<List<ChatThread>> = _chatId
        .flatMapLatest { c ->
            dao.observeThreads(c).map { rows ->
                if (rows.any { it.threadId == 0L }) rows else rows + ChatThread(c, 0L, "Chat", 0L)
            }
        }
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

    /** Size of the model copy in the cache, in bytes. */
    private val _cacheBytes = MutableStateFlow(0L)
    val cacheBytes: StateFlow<Long> = _cacheBytes

    /** Download progress by file name. -1 means the size is unknown. */
    private val _downloads = MutableStateFlow<Map<String, Float>>(emptyMap())
    val downloads: StateFlow<Map<String, Float>> = _downloads

    private val _downloadFolder = MutableStateFlow(settingsStore.downloadFolder())
    val downloadFolder: StateFlow<String?> = _downloadFolder

    private val _characters = MutableStateFlow<List<Character>>(emptyList())
    val characters: StateFlow<List<Character>> = _characters

    private val _activeCharacter = MutableStateFlow<Character?>(null)
    val activeCharacter: StateFlow<Character?> = _activeCharacter

    private val _characterNotice = MutableStateFlow("")
    val characterNotice: StateFlow<String> = _characterNotice

    init {
        // Older versions kept a full second copy of the model in app storage. Remove it.
        File(app.filesDir, "active.gguf").delete()
        File(app.filesDir, "model.gguf").delete()

        val name = settingsStore.activeName()
        val path = activePath()
        if (name != null && path != null) {
            runBusy { loadFile(path, name) }
        } else {
            settingsStore.clearActive()
            _activeName.value = null
            deleteCache()
        }
        refreshInstalled()
        refreshCharacters()
    }

    fun send(text: String) {
        val message = text.trim()
        if (message.isEmpty() || _busy.value) return

        viewModelScope.launch {
            _busy.value = true
            try {
                val chatId = _chatId.value
                val threadId = _threadId.value
                val history = dao.latest(chatId, threadId, HISTORY_LIMIT).reversed()
                val turns = PromptBuilder.build(systemFor(), history, message)
                dao.insert(ChatMessage(role = ROLE_USER, text = message, characterId = chatId, threadId = threadId))
                val replyId = dao.insert(
                    ChatMessage(role = ROLE_COMPANION, text = "", characterId = chatId, threadId = threadId),
                )
                answer(replyId, "", turns)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _modelStatus.value = "Couldn't send: ${e.message}"
            } finally {
                _busy.value = false
                showStats()
            }
        }
    }

    /** Asks the model again for a companion reply, from the user message before it. */
    fun regenerate(reply: ChatMessage, shown: List<ChatMessage>) {
        if (_busy.value) return
        val i = shown.indexOfFirst { it.id == reply.id }
        if (i < 0) return
        val j = (i - 1 downTo 0).firstOrNull { shown[it].role == ROLE_USER } ?: return
        val userText = shown[j].text
        val history = shown.subList(0, j)
        viewModelScope.launch {
            _busy.value = true
            try {
                val turns = PromptBuilder.build(systemFor(), history, userText)
                dao.updateText(reply.id, "")
                answer(reply.id, "", turns)
            } finally {
                _busy.value = false
                showStats()
            }
        }
    }

    /** Asks the model to carry on a companion reply, adding to the same message. */
    fun extend(reply: ChatMessage, shown: List<ChatMessage>) {
        if (_busy.value) return
        val i = shown.indexOfFirst { it.id == reply.id }
        if (i < 0) return
        val existing = shown[i].text
        val turns = PromptBuilder.build(systemFor(), shown.subList(0, i + 1), CONTINUE_PROMPT)
        viewModelScope.launch {
            _busy.value = true
            try {
                answer(reply.id, existing, turns)
            } finally {
                _busy.value = false
                showStats()
            }
        }
    }

    /**
     * Saves an edited message. Editing the last message answers it again, which covers a reply that was deleted.
     */
    fun editMessage(message: ChatMessage, text: String, shown: List<ChatMessage>) {
        val edited = text.trim()
        if (edited.isEmpty()) return
        val i = shown.indexOfFirst { it.id == message.id }
        val answerAgain = message.role == ROLE_USER && i >= 0 && i == shown.lastIndex && !_busy.value
        if (!answerAgain) {
            viewModelScope.launch(Dispatchers.IO) { dao.updateText(message.id, edited) }
            return
        }
        val history = shown.subList(0, i)
        viewModelScope.launch {
            _busy.value = true
            try {
                dao.updateText(message.id, edited)
                val replyId = dao.insert(
                    ChatMessage(
                        role = ROLE_COMPANION,
                        text = "",
                        characterId = message.characterId,
                        threadId = message.threadId,
                    ),
                )
                answer(replyId, "", PromptBuilder.build(systemFor(), history, edited))
            } finally {
                _busy.value = false
                showStats()
            }
        }
    }

    /** Starts a new chat for the current character and opens it. */
    fun startNewChat() {
        val id = _chatId.value
        val threadId = System.currentTimeMillis()
        viewModelScope.launch(Dispatchers.IO) {
            dao.upsertThread(ChatThread(id, threadId, "New chat", threadId))
        }
        switchThread(threadId)
        greet(_activeCharacter.value, threadId)
    }

    fun switchThread(threadId: Long) {
        chatPrefs.edit().putLong("thread_${_chatId.value}", threadId).apply()
        _threadId.value = threadId
    }

    fun renameThread(thread: ChatThread, title: String) {
        val name = title.trim()
        if (name.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) { dao.upsertThread(thread.copy(title = name)) }
    }

    fun deleteThread(thread: ChatThread) {
        stopSpeaking()
        viewModelScope.launch(Dispatchers.IO) {
            dao.deleteThreadMessages(thread.characterId, thread.threadId)
            dao.deleteThread(thread.characterId, thread.threadId)
        }
        if (_chatId.value == thread.characterId && _threadId.value == thread.threadId) switchThread(0L)
    }

    fun deleteMessage(id: Long) {
        // Deleting the reply being read aloud stops it.
        if (speaking.value == "m$id") stopSpeaking()
        viewModelScope.launch(Dispatchers.IO) { dao.delete(id) }
    }

    fun toggleFavorite(message: ChatMessage) {
        viewModelScope.launch(Dispatchers.IO) { dao.setFavorite(message.id, !message.favorite) }
    }

    private fun systemFor(): String = PromptBuilder.systemPrompt(_profile.value, _activeCharacter.value)

    /** Streams the model's reply into one message. The text shown is prefix + what the model writes. */
    private suspend fun answer(replyId: Long, prefix: String, turns: List<ChatTurn>) {
        val started = System.currentTimeMillis()
        var firstSeen = false
        _modelStatus.value = "Thinking..."
        var lastText = prefix
        try {
            model.reply(turns, _settings.value).collect { partial ->
                if (!firstSeen) {
                    firstSeen = true
                    val seconds = (System.currentTimeMillis() - started) / 1000.0
                    _modelStatus.value = "First words after %.1fs".format(seconds)
                }
                lastText = prefix + partial
                dao.updateText(replyId, lastText)
            }
            autoSpeak(lastText)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            dao.updateText(replyId, prefix + "Sorry, I couldn't reply: ${e.message}")
        }
    }

    private fun showStats() {
        (model as? LlamaModel)?.let {
            val stats = it.lastStats
            _modelStatus.value = if (stats.isEmpty()) "Model: ${it.name}" else "${it.name}: $stats"
        }
    }

    /** Switches the chat to a character, or to the default companion with 0. */
    fun selectCharacter(id: Long) {
        settingsStore.setActiveCharacter(id)
        _chatId.value = id
        _threadId.value = chatPrefs.getLong("thread_$id", 0L)
        val character = if (id == 0L) null else _characters.value.find { it.id == id }
        _activeCharacter.value = character
        greet(character, _threadId.value)
    }

    /**
     * A chat is greeted once, when it is first opened. Deleting its messages
     * later must not bring the greeting back.
     */
    private fun greet(character: Character?, threadId: Long) {
        if (character == null || character.firstMessage.isBlank()) return
        val id = character.id
        viewModelScope.launch(Dispatchers.IO) {
            val key = if (threadId == 0L) "greeted_$id" else "greeted_${id}_$threadId"
            if (!chatPrefs.getBoolean(key, false)) {
                chatPrefs.edit().putBoolean(key, true).apply()
                if (dao.count(id, threadId) == 0) dao.insert(
                    ChatMessage(
                        role = ROLE_COMPANION,
                        text = PromptBuilder.fillMacros(
                            character.firstMessage.trim(),
                            character.name,
                            PromptBuilder.USER_NAME,
                        ),
                        characterId = id,
                        threadId = threadId,
                    ),
                )
            }
        }
    }

    fun newCharacterId(): Long = characterStore.newId()

    fun avatarFile(id: Long): File? = characterStore.avatar(id)

    fun saveCharacter(character: Character, avatarPng: ByteArray?) {
        viewModelScope.launch(Dispatchers.IO) {
            characterStore.save(character, avatarPng)
            if (_chatId.value == character.id) _activeCharacter.value = character
            _characterNotice.value = "Saved ${character.name}"
            refreshCharacters()
        }
    }

    /** Deletes a character and its chat. */
    fun deleteCharacter(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            val name = _characters.value.find { it.id == id }?.name ?: "character"
            characterStore.delete(id)
            dao.deleteChat(id)
            dao.deleteThreads(id)
            if (_chatId.value == id) selectCharacter(0L)
            _characterNotice.value = "Deleted $name and its chat"
            refreshCharacters()
        }
    }

    /** Imports a SillyTavern/TavernAI card: a JSON file or a PNG with the card inside. */
    fun importCard(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val bytes = getApplication<Application>().contentResolver.openInputStream(uri)
                    ?.use { it.readBytes() } ?: error("can't open the file")
                val (character, avatar) = CardImport.read(bytes, characterStore.newId())
                characterStore.save(character, avatar)
                _characterNotice.value = "Imported ${character.name}"
            } catch (e: Exception) {
                _characterNotice.value = "Couldn't import: ${e.message}"
            }
            refreshCharacters()
        }
    }

    /** Reloads the character list from app storage. */
    fun refreshCharacters() {
        viewModelScope.launch(Dispatchers.IO) {
            val list = characterStore.list()
            _characters.value = list
            val id = _chatId.value
            if (id != 0L) {
                val found = list.find { it.id == id }
                if (found == null) selectCharacter(0L) else _activeCharacter.value = found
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

    /**
     * Makes an installed model the active one. Models in app storage load in place.
     * Models in a picked folder are copied once into the cache, and the copy is replaced when another is chosen.
     */
    fun activate(item: LocalModel) = runBusy {
        unloadModel()
        val isFile = item.uri.scheme == "file"
        if (isFile) {
            deleteCache()
        } else if (settingsStore.activeSource() != item.uri.toString() || !cacheModel.exists()) {
            withContext(Dispatchers.IO) {
                deleteCache()
                try {
                    copyStream(item.uri, partialCopy.outputStream()) { done ->
                        _modelStatus.value = "Preparing ${item.name}: ${done shr 20} MB"
                    }
                    check(partialCopy.renameTo(cacheModel)) { "can't finish copying ${item.name}" }
                } catch (e: Exception) {
                    partialCopy.delete()
                    throw e
                }
            }
        }
        val path = (if (isFile) item.uri.path else cacheModel.absolutePath) ?: error("bad model location")
        settingsStore.setActive(item.uri.toString(), item.name)
        _activeName.value = item.name
        loadFile(path, item.name)
        refreshInstalled()
    }

    /** Deletes a model file. If it was active, it is unloaded and its cache copy is removed too. */
    fun deleteModel(item: LocalModel) = runBusy {
        val wasActive = settingsStore.activeSource() == item.uri.toString()
        if (wasActive) {
            unloadModel()
            settingsStore.clearActive()
            _activeName.value = null
        }
        withContext(Dispatchers.IO) {
            deleteUri(item.uri)
            if (wasActive) deleteCache()
        }
        _modelStatus.value = if (wasActive) {
            "Deleted ${item.name} and freed its cache"
        } else {
            "Deleted ${item.name}"
        }
        refreshInstalled()
    }

    /** Removes the model copy in the cache. If that copy is in use, the model is unloaded. */
    fun clearCache() = runBusy {
        val copyInUse = settingsStore.activeSource()?.let { Uri.parse(it).scheme != "file" } == true
        if (copyInUse) {
            unloadModel()
            settingsStore.clearActive()
            _activeName.value = null
        }
        withContext(Dispatchers.IO) { deleteCache() }
        _modelStatus.value = if (copyInUse) {
            "Cache cleared. Open Models and load the model again."
        } else {
            "Cache cleared"
        }
        refreshInstalled()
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

    /** Lists the .gguf files in the download folder (or app storage) and the size of the cache. */
    fun refreshInstalled() {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) {
                _cacheBytes.value = cacheModel.length() + partialCopy.length()
                listInstalled()
            }
            _installed.value = list
        }
    }

    /** Reloads the active model when threads or context size changed. */
    fun applyModelSettings() {
        val s = _settings.value
        if (s.threads == loadedThreads && s.contextTokens == loadedContext) return
        val name = settingsStore.activeName() ?: return
        val path = activePath() ?: return
        runBusy { loadFile(path, name) }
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

    /** The file llama.cpp should load for the active model, or null if it is missing. */
    private fun activePath(): String? {
        val source = settingsStore.activeSource()?.let { Uri.parse(it) } ?: return null
        val path = if (source.scheme == "file") source.path else cacheModel.absolutePath
        return path?.takeIf { File(it).exists() }
    }

    private suspend fun loadFile(path: String, name: String) {
        unloadModel()
        _modelStatus.value = "Loading $name..."
        val s = _settings.value
        val handle = withContext(Dispatchers.IO) {
            NativeLlm.nativeLoad(path, s.threads, s.contextTokens)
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

    private fun deleteCache() {
        cacheModel.delete()
        partialCopy.delete()
    }

    private fun deleteUri(uri: Uri): Boolean =
        if (uri.scheme == "file") {
            File(uri.path ?: "").delete()
        } else {
            DocumentFile.fromSingleUri(getApplication(), uri)?.delete() == true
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
        speech.shutdown()
        voiceJob?.cancel()
        ears?.release()
        narrator?.release()
        super.onCleared()
    }

    private companion object {
        const val HISTORY_LIMIT = 20
        const val CONTINUE_PROMPT =
            "Continue your last reply exactly where it stopped. Do not repeat anything you already wrote."
    }
}
