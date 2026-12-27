package app.companion

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/** A voice the phone's text-to-speech engine offers. female is null when the voice name doesn't say. */
data class VoiceOption(val name: String, val locale: String, val female: Boolean?)

/**
 * Reads replies aloud with the phone's own text-to-speech engine, so nothing leaves the device.
 * Voice gender comes from the voice name, which not every engine includes; female voices are listed first.
 */
class SpeechEngine(context: Context) {
    private val prefs = context.getSharedPreferences("companion_tts", Context.MODE_PRIVATE)
    private var engine: TextToSpeech? = null
    private var rawVoices: List<Voice> = emptyList()

    private val _voices = MutableStateFlow<List<VoiceOption>>(emptyList())
    val voices: StateFlow<List<VoiceOption>> = _voices

    private val _voice = MutableStateFlow(prefs.getString("voice", null))
    /** Name of the chosen voice. */
    val voice: StateFlow<String?> = _voice

    /** What is being read now: "m<messageId>" for a reply, "preview" for a voice sample. */
    private val _speaking = MutableStateFlow<String?>(null)
    val speaking: StateFlow<String?> = _speaking

    init {
        engine = TextToSpeech(context.applicationContext) { status ->
            val tts = engine ?: return@TextToSpeech
            if (status != TextToSpeech.SUCCESS) return@TextToSpeech
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) = finish(utteranceId)

                @Deprecated("Replaced by onError(String, Int)")
                override fun onError(utteranceId: String?) = finish(utteranceId)

                override fun onError(utteranceId: String?, errorCode: Int) = finish(utteranceId)
            })
            rawVoices = try {
                tts.voices?.toList().orEmpty()
            } catch (e: Exception) {
                emptyList()
            }
            val options = listVoices(rawVoices)
            _voices.value = options
            if (options.none { it.name == _voice.value }) setVoice(defaultVoice(options)?.name)
        }
    }

    fun setVoice(name: String?) {
        _voice.value = name
        prefs.edit().putString("voice", name).apply()
    }

    fun speak(text: String, id: String, voiceName: String? = _voice.value) {
        val tts = engine ?: return
        val spoken = cleanForSpeech(text)
        if (spoken.isEmpty()) return
        rawVoices.find { it.name == voiceName }?.let { tts.setVoice(it) }
        _speaking.value = id
        tts.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    fun stop() {
        engine?.stop()
        _speaking.value = null
    }

    fun shutdown() {
        engine?.shutdown()
    }

    private fun finish(id: String?) {
        if (_speaking.value == id) _speaking.value = null
    }

    private fun listVoices(all: List<Voice>): List<VoiceOption> {
        val lang = Locale.getDefault().language
        val offline = all.filter { !it.isNetworkConnectionRequired }
        val mine = offline.filter { it.locale.language == "en" || it.locale.language == lang }
        return (mine.ifEmpty { offline })
            .map { VoiceOption(it.name, it.locale.displayName, genderOf(it.name)) }
            .sortedWith(compareBy<VoiceOption>({ it.female != true }, { it.locale }, { it.name }))
    }

    private fun defaultVoice(options: List<VoiceOption>): VoiceOption? =
        options.firstOrNull { it.female == true } ?: options.firstOrNull()

    private companion object {
        /** Reads the gender from the voice name. "female" is checked first because it contains "male". */
        fun genderOf(name: String): Boolean? {
            val n = name.lowercase(Locale.ROOT)
            return when {
                "female" in n || "#f" in n -> true
                "male" in n -> false
                else -> null
            }
        }

        /** Removes roleplay markup so the voice reads the words, not the asterisks and quotes. */
        fun cleanForSpeech(text: String): String =
            text.replace(Regex("\\*+"), "")
                .replace(Regex("[\"\u201C\u201D]"), "")
                .replace(Regex("\\s+"), " ")
                .trim()
    }
}
