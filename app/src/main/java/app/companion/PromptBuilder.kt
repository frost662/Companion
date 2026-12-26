package app.companion

object PromptBuilder {
    private const val MAX_HISTORY = 20

    /**
     * Builds the text sent to the model: the personality, then recent messages
     * (oldest first), then the new user message and a cue for the reply.
     */
    fun build(profile: CompanionProfile, history: List<ChatMessage>, userMessage: String): String {
        val sb = StringBuilder()
        sb.append(profile.personality.trim()).append('\n')
        sb.append("Your name is ").append(profile.name).append(".\n\n")
        for (message in history.takeLast(MAX_HISTORY)) {
            val speaker = if (message.role == ROLE_USER) "User" else profile.name
            sb.append(speaker).append(": ").append(message.text.trim()).append('\n')
        }
        sb.append("User: ").append(userMessage.trim()).append('\n')
        sb.append(profile.name).append(':')
        return sb.toString()
    }
}
