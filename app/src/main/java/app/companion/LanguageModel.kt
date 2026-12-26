package app.companion

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Writes the companion's replies. Each emitted String is the full reply so far,
 * so the UI can show it growing. The on-device llama.cpp engine will implement this next.
 */
interface LanguageModel {
    val name: String
    fun reply(prompt: String): Flow<String>
}

/** Used until a real model is loaded. Streams a fixed message word by word. */
class PlaceholderModel : LanguageModel {
    override val name = "Placeholder"

    override fun reply(prompt: String): Flow<String> = flow {
        val text = "I'm not connected to a language model yet, so this is a placeholder reply. " +
            "Once a model is loaded, I'll answer for real."
        val shown = StringBuilder()
        for (word in text.split(" ")) {
            delay(60)
            if (shown.isNotEmpty()) shown.append(' ')
            shown.append(word)
            emit(shown.toString())
        }
    }
}
