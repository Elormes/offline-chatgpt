package com.pocket.assistant.core

/**
 * Small session memory for conversational follow-ups.
 *
 * It intentionally keeps only a bounded number of recent exchanges. Device
 * commands are not stored here, and callers add only completed chat replies.
 */
class ConversationMemory(private val maxTurns: Int = 8) {
    data class Turn(val user: String, val assistant: String)

    private val turns = mutableListOf<Turn>()

    init {
        require(maxTurns > 0) { "maxTurns must be greater than zero." }
    }

    @Synchronized
    fun add(user: String, assistant: String) {
        val cleanUser = user.trim()
        val cleanAssistant = assistant.trim()
        if (cleanUser.isEmpty() || cleanAssistant.isEmpty()) return
        turns += Turn(
            user = cleanUser.take(MAX_MESSAGE_CHARS),
            assistant = cleanAssistant.take(MAX_MESSAGE_CHARS)
        )
        while (turns.size > maxTurns) turns.removeAt(0)
    }

    @Synchronized
    fun snapshot(): List<Turn> = turns.toList()

    @Synchronized
    fun render(): String = turns.joinToString("\n\n") {
        "User: ${it.user}\nAssistant: ${it.assistant}"
    }

    @Synchronized
    fun clear() {
        turns.clear()
    }

    private companion object {
        const val MAX_MESSAGE_CHARS = 2_000
    }
}
