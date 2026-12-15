package com.pocket.assistant.core

import org.json.JSONObject

/**
 * Reads the JSON that Gemma returns for a command.
 *
 * Small models add words around the JSON, so this takes the first object it
 * finds and ignores the rest. A broken reply returns null, and the app then
 * falls back to the keyword table.
 *
 * The model also says how sure it is, with a "confidence" from 0 to 1. The
 * app uses it to decide between doing the action and asking the user again.
 */
object RouterReply {

    /** Used when the model gives no confidence. Medium, so the app stays careful. */
    const val DEFAULT_CONFIDENCE = 0.5

    fun parse(raw: String): Map<String, String>? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val body = raw.substring(start, end + 1)
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val out = mutableMapOf<String, String>()
        for (key in json.keys()) {
            out[key.lowercase()] = json.optString(key, "").trim()
        }
        return out
    }

    /**
     * Reads the confidence from 0 to 1. Accepts "0.8", "80", "80%", "high" or
     * "low". A missing or strange value returns [DEFAULT_CONFIDENCE].
     */
    fun confidence(fields: Map<String, String>): Double {
        val raw = (fields["confidence"] ?: fields["chance"] ?: fields["probability"] ?: fields["sure"])
            ?.trim()?.lowercase().orEmpty()
        if (raw.isEmpty()) return DEFAULT_CONFIDENCE
        Regex("""\d+(?:\.\d+)?""").find(raw)?.value?.toDoubleOrNull()?.let { value ->
            // 0 to 1 is a part. A larger number is a percent, like 80.
            return if (value > 1.0) (value / 100.0).coerceIn(0.0, 1.0) else value.coerceIn(0.0, 1.0)
        }
        return when {
            raw.contains("very low") -> 0.1
            raw.contains("low") || raw.contains("unsure") || raw.contains("uncertain") ||
                raw.contains("guess") -> 0.2
            raw.contains("none") || raw.contains("zero") -> 0.0
            raw.contains("very high") || raw.contains("certain") -> 0.95
            raw == "sure" || raw.contains("very sure") -> 0.9
            raw.contains("high") -> 0.85
            raw.contains("medium") || raw.contains("moderate") || raw.contains("maybe") -> 0.5
            raw == "true" -> 0.9
            raw == "false" -> 0.1
            else -> DEFAULT_CONFIDENCE
        }
    }
}
