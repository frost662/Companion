package app.companion

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = ChatDatabase.create(app).chatDao()
    private val profileStore = ProfileStore(app)
    private val model: LanguageModel = PlaceholderModel()

    val messages: StateFlow<List<ChatMessage>> = dao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _profile = MutableStateFlow(profileStore.load())
    val profile: StateFlow<CompanionProfile> = _profile

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    fun send(text: String) {
        val message = text.trim()
        if (message.isEmpty() || _busy.value) return

        viewModelScope.launch {
            _busy.value = true
            var replyId = 0L
            try {
                val history = dao.latest(HISTORY_LIMIT).reversed()
                val prompt = PromptBuilder.build(_profile.value, history, message)
                dao.insert(ChatMessage(role = ROLE_USER, text = message))
                replyId = dao.insert(ChatMessage(role = ROLE_COMPANION, text = ""))
                model.reply(prompt).collect { partial -> dao.updateText(replyId, partial) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (replyId != 0L) dao.updateText(replyId, "Sorry, I couldn't reply just now.")
            } finally {
                _busy.value = false
            }
        }
    }

    fun saveProfile(profile: CompanionProfile) {
        profileStore.save(profile)
        _profile.value = profile
    }

    private companion object {
        const val HISTORY_LIMIT = 20
    }
}
