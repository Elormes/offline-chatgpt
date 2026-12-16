package com.pocket.assistant.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IntentConfidenceTest {

    @Test
    fun acceptsClearHighConfidenceAction() {
        assertTrue(IntentConfidence.canExecute(mapOf("confidence" to "0.9")))
        assertTrue(IntentConfidence.canExecute(mapOf("confidence" to "85%")))
    }

    @Test
    fun rejectsLowOrUncertainIntent() {
        assertFalse(IntentConfidence.canExecute(mapOf("confidence" to "0.4")))
        assertFalse(IntentConfidence.canExecute(mapOf("confidence" to "low")))
    }

    @Test
    fun rejectsMissingOrMalformedConfidence() {
        assertFalse(IntentConfidence.canExecute(emptyMap()))
        assertFalse(IntentConfidence.canExecute(mapOf("confidence" to "unknown")))
    }

    @Test
    fun appliesThresholdAtBoundary() {
        assertTrue(IntentConfidence.canExecute(mapOf("confidence" to "0.65")))
        assertFalse(IntentConfidence.canExecute(mapOf("confidence" to "0.64")))
    }
}
