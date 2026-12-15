package com.pocket.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationMemoryTest {

    @Test
    fun keepsOnlyTheMostRecentTurns() {
        val memory = ConversationMemory(maxTurns = 2)
        memory.add("first", "one")
        memory.add("second", "two")
        memory.add("third", "three")

        assertEquals(
            listOf(
                ConversationMemory.Turn("second", "two"),
                ConversationMemory.Turn("third", "three")
            ),
            memory.snapshot()
        )
    }

    @Test
    fun ignoresBlankOrIncompleteExchanges() {
        val memory = ConversationMemory()
        memory.add(" ", "reply")
        memory.add("question", " ")
        assertTrue(memory.snapshot().isEmpty())
    }

    @Test
    fun rendersBothSidesOfTheConversation() {
        val memory = ConversationMemory()
        memory.add("hello", "Hi there.")
        assertEquals("User: hello\nAssistant: Hi there.", memory.render())
    }

    @Test
    fun clearRemovesTheSessionHistory() {
        val memory = ConversationMemory()
        memory.add("hello", "Hi.")
        memory.clear()
        assertTrue(memory.snapshot().isEmpty())
    }
}
