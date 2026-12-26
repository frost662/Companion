package app.companion

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/** One message in the conversation. Role is "system", "user" or "assistant". */
data class ChatTurn(val role: String, val text: String)

/**
 * Writes the companion's replies. Each emitted String is the full reply so far,
 * so the UI can show it growing.
 */
interface LanguageModel {
    val name: String
    fun reply(turns: List<ChatTurn>): Flow<String>
}

/** Used until a real model is loaded. Streams a fixed message word by word. */
class PlaceholderModel : LanguageModel {
    override val name = "Placeholder"

    override fun reply(turns: List<ChatTurn>): Flow<String> = flow {
        val text = "I'm not connected to a language model yet, so this is a placeholder reply. " +
            "Load a model file to get real answers."
        val shown = StringBuilder()
        for (word in text.split(" ")) {
            delay(60)
            if (shown.isNotEmpty()) shown.append(' ')
            shown.append(word)
            emit(shown.toString())
        }
    }
}

/** A GGUF model running on the phone through llama.cpp. */
class LlamaModel(private val handle: Long, override val name: String) : LanguageModel {

    override fun reply(turns: List<ChatTurn>): Flow<String> = flow {
        val roles = turns.map { it.role }.toTypedArray()
        val contents = turns.map { it.text }.toTypedArray()
        check(NativeLlm.nativeStart(handle, roles, contents, MAX_REPLY_TOKENS)) {
            "the conversation is too long for this model"
        }
        val text = StringBuilder()
        while (true) {
            val piece = NativeLlm.nativeNext(handle) ?: break
            text.append(piece)
            emit(text.toString())
        }
        if (text.isEmpty()) {
            error("the model produced no text (${NativeLlm.nativeDebug(handle)})")
        }
    }.flowOn(Dispatchers.IO)

    fun close() {
        NativeLlm.nativeFree(handle)
    }

    companion object {
        const val MAX_REPLY_TOKENS = 512
        const val CONTEXT_TOKENS = 2048
        const val THREADS = 4
    }
}
