package com.pocket.assistant.core

/**
 * Lightweight, fully on-device retrieval for saved conversation turns.
 *
 * This is lexical ranking, not an embedding model: it normalizes words,
 * avoids substring false positives, weights user-authored details more
 * heavily, and uses recency only after relevance.
 */
internal object MemorySearch {
    private val ignoredWords = setOf(
        "a", "an", "and", "are", "as", "at", "be", "been", "but", "by",
        "did", "do", "does", "for", "from", "had", "has", "have", "how",
        "i", "if", "in", "into", "is", "it", "its", "me", "my", "of",
        "on", "or", "our", "please", "so", "that", "the", "their",
        "them", "there", "these", "they", "this", "those", "to", "too",
        "us", "was", "we", "were", "what", "when", "where", "which",
        "who", "why", "will", "with", "you", "your"
    )

    fun rank(
        query: String,
        turns: List<PersistentMemoryStore.Turn>,
        limit: Int
    ): List<PersistentMemoryStore.Turn> {
        val queryTokens = tokens(query).filterNot(ignoredWords::contains).distinct()
        val safeLimit = limit.coerceAtLeast(0)
        if (queryTokens.isEmpty() || safeLimit == 0) return emptyList()

        val phrase = queryTokens.joinToString(" ")
        return turns.mapNotNull { turn ->
            val userText = normalize(turn.user)
            val assistantText = normalize(turn.assistant)
            val userTokens = tokens(turn.user).toSet()
            val assistantTokens = tokens(turn.assistant).toSet()

            var score = 0
            queryTokens.forEach { term ->
                score += tokenScore(term, userTokens) * 2
                score += tokenScore(term, assistantTokens)
            }

            if (phrase.length >= 4 && userText.contains(phrase)) score += 6
            if (phrase.length >= 4 && assistantText.contains(phrase)) score += 3

            if (score > 0) turn to score else null
        }.sortedWith(
            compareByDescending<Pair<PersistentMemoryStore.Turn, Int>> { it.second }
                .thenByDescending { it.first.savedAt }
        ).take(safeLimit).map { it.first }
    }

    private fun tokenScore(query: String, candidates: Set<String>): Int {
        if (query in candidates) return 3
        val stem = stem(query)
        if (stem in candidates) return 2
        if (candidates.any { candidate ->
                candidate.length >= 4 && query.length >= 4 &&
                    (candidate.startsWith(query) || query.startsWith(candidate))
            }) return 1
        return 0
    }

    private fun tokens(value: String): List<String> =
        normalize(value).split(Regex("[^\\p{L}\\p{N}]+"))
            .filter(String::isNotBlank)
            .map(::stem)

    private fun normalize(value: String): String =
        value.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    private fun stem(token: String): String = when {
        token.length > 5 && token.endsWith("ies") -> token.dropLast(3) + "y"
        token.length > 5 && token.endsWith("es") -> token.dropLast(2)
        token.length > 4 && token.endsWith("s") -> token.dropLast(1)
        else -> token
    }
}
