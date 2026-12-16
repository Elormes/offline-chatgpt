package com.pocket.assistant.core

/**
 * Guards model-selected actions when natural-language intent is ambiguous.
 * Exact commands still use CommandParser and do not pass through this gate.
 */
internal object IntentConfidence {
    const val MINIMUM_ACTION_CONFIDENCE = 0.65

    fun canExecute(fields: Map<String, String>): Boolean {
        if (!fields.containsKey("confidence")) return false
        return RouterReply.confidence(fields) >= MINIMUM_ACTION_CONFIDENCE
    }
}
