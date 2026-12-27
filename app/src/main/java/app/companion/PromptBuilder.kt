package app.companion

object PromptBuilder {
    private const val HISTORY_CHAR_BUDGET = 4000
    const val USER_NAME = "User"

    /** The system message: the chosen character card, or the companion profile when none is chosen. */
    fun systemPrompt(profile: CompanionProfile, character: Character?): String {
        if (character == null) {
            return profile.personality.trim() + "\nYour name is " + profile.name + "."
        }
        val parts = mutableListOf(
            "You are ${character.name}. Stay in character and reply as ${character.name}, " +
                "speaking to the user directly.",
        )
        if (character.description.isNotBlank()) parts += "Description: " + character.description.trim()
        if (character.personality.isNotBlank()) parts += "Personality: " + character.personality.trim()
        if (character.scenario.isNotBlank()) parts += "Scenario: " + character.scenario.trim()
        if (character.exampleDialogue.isNotBlank()) {
            parts += "Example dialogue:\n" + character.exampleDialogue.trim()
        }
        return fillMacros(parts.joinToString("\n\n"), character.name, USER_NAME)
    }

    /** Replaces the SillyTavern placeholders {{char}} and {{user}}. */
    fun fillMacros(text: String, charName: String, userName: String): String =
        text.replace("{{char}}", charName, ignoreCase = true)
            .replace("{{user}}", userName, ignoreCase = true)

    /**
     * Builds the conversation sent to the model: the system message, recent history
     * (oldest first), then the new user message.
     */
    fun build(system: String, history: List<ChatMessage>, userMessage: String): List<ChatTurn> {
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
