package app.companion

import android.content.Context

/** Settings for writing replies and for loading the model. */
data class InferenceSettings(
    val temperature: Float = 0.7f,
    val topK: Int = 40,
    val topP: Float = 0.9f,
    val repeatPenalty: Float = 1.1f,
    val maxReplyTokens: Int = 512,
    val contextTokens: Int = 2048,
    val threads: Int = 4,
)

/** Saves settings and the last model's name on this phone only. */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("companion_settings", Context.MODE_PRIVATE)
    private val defaults = InferenceSettings()

    fun load(): InferenceSettings = InferenceSettings(
        temperature = prefs.getFloat(KEY_TEMPERATURE, defaults.temperature),
        topK = prefs.getInt(KEY_TOP_K, defaults.topK),
        topP = prefs.getFloat(KEY_TOP_P, defaults.topP),
        repeatPenalty = prefs.getFloat(KEY_REPEAT_PENALTY, defaults.repeatPenalty),
        maxReplyTokens = prefs.getInt(KEY_MAX_REPLY, defaults.maxReplyTokens),
        contextTokens = prefs.getInt(KEY_CONTEXT, defaults.contextTokens),
        threads = prefs.getInt(KEY_THREADS, defaults.threads),
    )

    fun save(s: InferenceSettings) {
        prefs.edit()
            .putFloat(KEY_TEMPERATURE, s.temperature)
            .putInt(KEY_TOP_K, s.topK)
            .putFloat(KEY_TOP_P, s.topP)
            .putFloat(KEY_REPEAT_PENALTY, s.repeatPenalty)
            .putInt(KEY_MAX_REPLY, s.maxReplyTokens)
            .putInt(KEY_CONTEXT, s.contextTokens)
            .putInt(KEY_THREADS, s.threads)
            .apply()
    }

    fun modelName(): String? = prefs.getString(KEY_MODEL, null)

    fun setModelName(name: String) {
        prefs.edit().putString(KEY_MODEL, name).apply()
    }

    private companion object {
        const val KEY_TEMPERATURE = "temperature"
        const val KEY_TOP_K = "top_k"
        const val KEY_TOP_P = "top_p"
        const val KEY_REPEAT_PENALTY = "repeat_penalty"
        const val KEY_MAX_REPLY = "max_reply_tokens"
        const val KEY_CONTEXT = "context_tokens"
        const val KEY_THREADS = "threads"
        const val KEY_MODEL = "model_name"
    }
}
