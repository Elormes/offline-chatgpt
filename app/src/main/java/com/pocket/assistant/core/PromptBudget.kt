package com.pocket.assistant.core

/** Conservative character budget for local models with no exposed tokenizer. */
internal object PromptBudget {
    const val MAX_TOTAL_CHARS = 7_400
    const val MAX_SYSTEM_CHARS = 2_600
    private const val MARKER = "\n[Earlier context shortened to fit the model context window]\n"

    data class BoundedPrompt(val prompt: String, val system: String)

    fun fit(prompt: String, system: String): BoundedPrompt {
        val safeSystem = preserveEdges(system, MAX_SYSTEM_CHARS)
        val promptLimit = (MAX_TOTAL_CHARS - safeSystem.length).coerceAtLeast(1)
        return BoundedPrompt(preserveEdges(prompt, promptLimit), safeSystem)
    }

    private fun preserveEdges(value: String, limit: Int): String {
        if (value.length <= limit) return value
        if (limit <= MARKER.length + 2) return value.takeLast(limit)
        val available = limit - MARKER.length
        val head = (available * 0.65).toInt()
        val tail = available - head
        return value.take(head) + MARKER + value.takeLast(tail)
    }
}
