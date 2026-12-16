package com.pocket.assistant.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Device-wide assistant memory. It is deliberately owned by the app, not by
 * whichever language model happens to be loaded.
 *
 * Stores completed conversation exchanges locally in private app preferences.
 * The bounded history is shared by every text model and survives process death.
 */
class PersistentMemoryStore(context: Context) {
    data class Turn(val user: String, val assistant: String, val savedAt: Long)

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun add(user: String, assistant: String) {
        val cleanUser = user.trim().take(MAX_MESSAGE_CHARS)
        val cleanAssistant = assistant.trim().take(MAX_MESSAGE_CHARS)
        if (cleanUser.isBlank() || cleanAssistant.isBlank()) return

        val turns = readTurns().toMutableList()
        turns += Turn(cleanUser, cleanAssistant, System.currentTimeMillis())
        while (turns.size > MAX_TURNS) turns.removeAt(0)
        writeTurns(turns)
    }

    /** Recent exchanges, newest last, for normal conversational continuity. */
    @Synchronized
    fun recent(limit: Int = RECENT_TURNS): List<Turn> =
        readTurns().takeLast(limit.coerceIn(0, MAX_TURNS))

    /** Keyword-ranked older exchanges, useful when a past topic comes back. */
    @Synchronized
    fun search(query: String, limit: Int = SEARCH_LIMIT): List<Turn> {
        val terms = query.lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 }
            .toSet()
        if (terms.isEmpty()) return emptyList()

        return readTurns().map { turn ->
            val haystack = "${turn.user} ${turn.assistant}".lowercase()
            val score = terms.count { term -> haystack.contains(term) }
            turn to score
        }.filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<Turn, Int>> { it.second }.thenByDescending { it.first.savedAt })
            .take(limit.coerceIn(0, MAX_TURNS))
            .map { it.first }
    }

    @Synchronized
    fun count(): Int = readTurns().size

    @Synchronized
    fun clear() {
        prefs.edit().remove(KEY_TURNS).apply()
    }

    private fun readTurns(): List<Turn> {
        val raw = prefs.getString(KEY_TURNS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val user = item.optString("user").take(MAX_MESSAGE_CHARS)
                    val assistant = item.optString("assistant").take(MAX_MESSAGE_CHARS)
                    if (user.isNotBlank() && assistant.isNotBlank()) {
                        add(Turn(user, assistant, item.optLong("savedAt")))
                    }
                }
            }.takeLast(MAX_TURNS)
        }.getOrDefault(emptyList())
    }

    private fun writeTurns(turns: List<Turn>) {
        val array = JSONArray()
        turns.forEach { turn ->
            array.put(
                JSONObject()
                    .put("user", turn.user)
                    .put("assistant", turn.assistant)
                    .put("savedAt", turn.savedAt)
            )
        }
        prefs.edit().putString(KEY_TURNS, array.toString()).apply()
    }

    private companion object {
        const val PREFS_NAME = "ai_hub_shared_memory"
        const val KEY_TURNS = "conversation_turns"
        const val MAX_TURNS = 40
        const val MAX_MESSAGE_CHARS = 2_000
        const val RECENT_TURNS = 6
        const val SEARCH_LIMIT = 3
    }
}
