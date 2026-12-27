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

/** Saves settings, the download folder and the active model on this phone only. */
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

    /** Folder picked with the system folder picker, or null for app storage. */
    fun downloadFolder(): String? = prefs.getString(KEY_FOLDER, null)

    fun setDownloadFolder(uri: String?) {
        prefs.edit().putString(KEY_FOLDER, uri).apply()
    }

    /** Where the active model was copied from, so it is not copied again on reload. */
    fun activeSource(): String? = prefs.getString(KEY_ACTIVE_SOURCE, null)

    fun activeName(): String? = prefs.getString(KEY_ACTIVE_NAME, null)

    fun setActive(source: String, name: String) {
        prefs.edit().putString(KEY_ACTIVE_SOURCE, source).putString(KEY_ACTIVE_NAME, name).apply()
    }

    /** The chosen character's id, or 0 for the default companion. */
    fun activeCharacterId(): Long = prefs.getLong(KEY_CHARACTER, 0L)

    fun setActiveCharacter(id: Long) {
        prefs.edit().putLong(KEY_CHARACTER, id).apply()
    }

    fun clearActive() {
        prefs.edit().remove(KEY_ACTIVE_SOURCE).remove(KEY_ACTIVE_NAME).apply()
    }

    private companion object {
        const val KEY_TEMPERATURE = "temperature"
        const val KEY_TOP_K = "top_k"
        const val KEY_TOP_P = "top_p"
        const val KEY_REPEAT_PENALTY = "repeat_penalty"
        const val KEY_MAX_REPLY = "max_reply_tokens"
        const val KEY_CONTEXT = "context_tokens"
        const val KEY_THREADS = "threads"
        const val KEY_FOLDER = "download_folder"
        const val KEY_ACTIVE_SOURCE = "active_source"
        const val KEY_ACTIVE_NAME = "active_name"
        const val KEY_CHARACTER = "active_character"
    }
}
