package com.pocket.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemorySearchTest {
    private fun turn(user: String, assistant: String = "", savedAt: Long = 1) =
        PersistentMemoryStore.Turn(user, assistant, savedAt)

    @Test
    fun ranksUserDetailsAboveIncidentalAssistantMentions() {
        val userDetail = turn("My project is called offline chatgpt", savedAt = 1)
        val incidental = turn("Tell me about another project", "Offline chatgpt is an example.", savedAt = 9)

        assertEquals(
            listOf(userDetail, incidental),
            MemorySearch.rank("offline chatgpt", listOf(incidental, userDetail), 5)
        )
    }

    @Test
    fun matchesCasePunctuationAndSimplePlurals() {
        val saved = turn("I enjoy astronomy and planets.")
        assertEquals(listOf(saved), MemorySearch.rank("ASTRONOMY, PLANETS!", listOf(saved), 3))
    }

    @Test
    fun doesNotMatchInsideAnUnrelatedWord() {
        val saved = turn("The party starts tomorrow.")
        assertTrue(MemorySearch.rank("art", listOf(saved), 3).isEmpty())
    }

    @Test
    fun ignoresCommonWordsButKeepsMeaningfulTerms() {
        val saved = turn("My favourite subject is astronomy.")
        assertEquals(listOf(saved), MemorySearch.rank("what is my favourite subject", listOf(saved), 3))
        assertTrue(MemorySearch.rank("what is my", listOf(saved), 3).isEmpty())
    }

    @Test
    fun usesRecencyOnlyToBreakEqualRelevance() {
        val older = turn("I like astronomy", savedAt = 10)
        val newer = turn("I like astronomy", savedAt = 20)
        assertEquals(
            listOf(newer, older),
            MemorySearch.rank("astronomy", listOf(older, newer), 2)
        )
    }

    @Test
    fun respectsLimitsAndReturnsNoResultsForEmptyQueries() {
        val turns = listOf(turn("astronomy"), turn("biology"))
        assertEquals(1, MemorySearch.rank("astronomy biology", turns, 1).size)
        assertTrue(MemorySearch.rank("!!!", turns, 5).isEmpty())
        assertTrue(MemorySearch.rank("astronomy", turns, 0).isEmpty())
        assertTrue(MemorySearch.rank("astronomy", turns, -1).isEmpty())
    }

    @Test
    fun returnsNoResultsWhenNothingMatches() {
        assertTrue(MemorySearch.rank("astronomy", listOf(turn("chemistry")), 3).isEmpty())
    }
}
