package app.companion

import android.content.Context

data class CompanionProfile(
    val name: String = "Companion",
    val personality: String = DEFAULT_PERSONALITY,
) {
    companion object {
        const val DEFAULT_PERSONALITY =
            "You are a friendly, warm and neutral companion. You listen well, answer clearly, " +
                "and say so honestly when you don't know something."
    }
}

/** Saves the companion's name and personality on this phone only. */
class ProfileStore(context: Context) {
    private val prefs = context.getSharedPreferences("companion_profile", Context.MODE_PRIVATE)

    fun load(): CompanionProfile = CompanionProfile(
        name = prefs.getString(KEY_NAME, null)?.takeIf { it.isNotBlank() } ?: "Companion",
        personality = prefs.getString(KEY_PERSONALITY, null)?.takeIf { it.isNotBlank() }
            ?: CompanionProfile.DEFAULT_PERSONALITY,
    )

    fun save(profile: CompanionProfile) {
        prefs.edit()
            .putString(KEY_NAME, profile.name.trim())
            .putString(KEY_PERSONALITY, profile.personality.trim())
            .apply()
    }

    private companion object {
        const val KEY_NAME = "name"
        const val KEY_PERSONALITY = "personality"
    }
}
