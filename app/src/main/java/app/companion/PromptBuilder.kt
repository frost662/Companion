package app.companion

object PromptBuilder {
    // Keeps the history small enough to fit the model's context window.
    private const val HISTORY_CHAR_BUDGET = 4000

    /**
     * Builds the conversation sent to the model: a system message with the personality,
     * recent history (oldest first), then the new user message.
     */
    fun build(profile: CompanionProfile, history: List<ChatMessage>, userMessage: String): List<ChatTurn> {
        val system = profile.personality.trim() + "\nYour name is " + profile.name + "."

        val kept = ArrayDeque<ChatTurn>()
        var budget = HISTORY_CHAR_BUDGET
        for (message in history.asReversed()) {
            if (message.text.isBlank()) continue
            budget -= message.text.length
            if (budget < 0) break
            val role = if (message.role == ROLE_USER) "user" else "assistant"
            kept.addFirst(ChatTurn(role, message.text.trim()))
        }

        return buildList {
            add(ChatTurn("system", system))
            addAll(kept)
            add(ChatTurn("user", userMessage.trim()))
        }
    }
}
