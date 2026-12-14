package com.pocket.assistant.core

/** Small text helpers used by more than one command. */
object TextTime {

    /** Reads "6:30", "7 pm", "alarm at 7" and similar. */
    fun parse(s: String): Pair<Int, Int>? {
        Regex("""(\d{1,2}):(\d{2})\s*(am|pm)?""").find(s)?.let { m ->
            var hour = m.groupValues[1].toIntOrNull() ?: return@let
            val minute = m.groupValues[2].toIntOrNull() ?: return@let
            hour = fix(hour, m.groupValues[3])
            if (hour in 0..23 && minute in 0..59) return hour to minute
        }
        Regex("""(\d{1,2})\s*(am|pm)""").find(s)?.let { m ->
            var hour = m.groupValues[1].toIntOrNull() ?: return@let
            hour = fix(hour, m.groupValues[2])
            if (hour in 0..23) return hour to 0
        }
        Regex("""\bat\s+(\d{1,2})\b|\balarm\s+(?:for\s+|at\s+)?(\d{1,2})\b""").find(s)?.let { m ->
            val hour = (m.groupValues[1].ifEmpty { m.groupValues[2] }).toIntOrNull() ?: return@let
            if (hour in 0..23) return hour to 0
        }
        return null
    }

    /** Removes the command words and the time from an event title. */
    fun title(s: String): String {
        var t = s
        t = t.replace(
            Regex("""^(remind me to|remind me|reminder|add an event|event|calendar|meeting)\s*"""),
            ""
        )
        t = t.replace(Regex("""\b(at|on|for|tomorrow|today|tonight)\b"""), " ")
        t = t.replace(Regex("""\d{1,2}(:\d{2})?\s*(am|pm)?"""), " ")
        t = t.replace(Regex("""\s+"""), " ").trim()
        return t.ifEmpty { "Reminder" }
    }

    private fun fix(hour: Int, suffix: String): Int = when {
        suffix == "pm" && hour < 12 -> hour + 12
        suffix == "am" && hour == 12 -> 0
        else -> hour
    }
}
