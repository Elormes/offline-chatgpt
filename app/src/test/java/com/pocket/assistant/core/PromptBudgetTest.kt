package com.pocket.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptBudgetTest {
    @Test fun leavesShortPromptsUnchanged() {
        val result = PromptBudget.fit("hello", "Be helpful.")
        assertEquals("hello", result.prompt)
        assertEquals("Be helpful.", result.system)
    }

    @Test fun boundsCombinedPromptAndSystemInstruction() {
        val result = PromptBudget.fit("p".repeat(20_000), "s".repeat(8_000))
        assertTrue(result.prompt.length + result.system.length <= PromptBudget.MAX_TOTAL_CHARS)
        assertTrue(result.system.length <= PromptBudget.MAX_SYSTEM_CHARS)
        assertTrue(result.prompt.contains("Earlier context shortened"))
    }

    @Test fun preservesBothPersonalityAndLiveCapabilityTail() {
        val system = "PERSONALITY" + "x".repeat(4_000) + "LIVE DEVICE CAPABILITIES"
        val result = PromptBudget.fit("hello", system)
        assertTrue(result.system.startsWith("PERSONALITY"))
        assertTrue(result.system.endsWith("LIVE DEVICE CAPABILITIES"))
    }

    @Test fun preservesTheLatestPromptContent() {
        val result = PromptBudget.fit("old context ".repeat(2_000) + "LATEST USER REQUEST", "system")
        assertTrue(result.prompt.endsWith("LATEST USER REQUEST"))
    }
}
