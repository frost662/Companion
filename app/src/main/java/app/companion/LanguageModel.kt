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
    fun reply(turns: List<ChatTurn>, settings: InferenceSettings): Flow<String>
}

/** Used until a real model is loaded. Streams a fixed message word by word. */
class PlaceholderModel : LanguageModel {
    override val name = "Placeholder"

    override fun reply(turns: List<ChatTurn>, settings: InferenceSettings): Flow<String> = flow {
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

    /** Timing of the last reply, for the status line. Empty until a reply finishes. */
    @Volatile
    var lastStats: String = ""
        private set

    override fun reply(turns: List<ChatTurn>, settings: InferenceSettings): Flow<String> = flow {
        lastStats = ""
        val roles = turns.map { it.role }.toTypedArray()
        val contents = turns.map { it.text }.toTypedArray()
        val promptStart = System.nanoTime()
        check(
            NativeLlm.nativeStart(
                handle,
                roles,
                contents,
                settings.maxReplyTokens,
                settings.temperature,
                settings.topK,
                settings.topP,
                settings.repeatPenalty,
            ),
        ) {
            "the conversation is too long for this model"
        }
        val promptEnd = System.nanoTime()

        val text = StringBuilder()
        while (true) {
            val piece = NativeLlm.nativeNext(handle) ?: break
            text.append(piece)
            emit(text.toString())
        }
        val genEnd = System.nanoTime()

        val info = NativeLlm.nativeDebug(handle)
        val generated = Regex("generated=(\\d+)").find(info)?.groupValues?.get(1)?.toInt() ?: 0
        val promptTokens = Regex("prompt_tokens=(\\d+)").find(info)?.groupValues?.get(1) ?: "?"
        val promptSeconds = (promptEnd - promptStart) / 1e9
        val genSeconds = (genEnd - promptEnd) / 1e9
        lastStats = "read $promptTokens tokens in %.1fs, %d words at %.1f tok/s".format(
            promptSeconds,
            generated,
            generated / genSeconds.coerceAtLeast(0.001),
        )

        if (text.isEmpty()) {
            error("the model produced no text ($info)")
        }
    }.flowOn(Dispatchers.IO)

    fun close() {
        NativeLlm.nativeFree(handle)
    }
}
