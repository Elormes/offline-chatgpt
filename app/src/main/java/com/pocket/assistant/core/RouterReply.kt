package com.pocket.assistant.core

import org.json.JSONObject

/**
 * Reads the JSON that Gemma returns for a command.
 *
 * Small models add words around the JSON, so this takes the first object it
 * finds and ignores the rest. A broken reply returns null, and the app then
 * treats the sentence as a normal question.
 */
object RouterReply {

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
}
