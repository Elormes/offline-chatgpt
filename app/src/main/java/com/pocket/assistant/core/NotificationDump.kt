package com.pocket.assistant.core

/**
 * Turns the text from `dumpsys notification --noredact` into a short list.
 * The helper runs the command as the shell user, so no extra app permission
 * is needed. Plain Kotlin, so it is easy to test.
 */
object NotificationDump {
    data class Note(val pkg: String, val title: String, val text: String, val time: Long)

    private val recordStart = Regex("""NotificationRecord\(.*?pkg=([A-Za-z0-9_.]+)""")
    private val titleLine = Regex("""android\.title=(.*)$""")
    private val textLine = Regex("""android\.text=(.*)$""")
    private val bigTextLine = Regex("""android\.bigText=(.*)$""")
    private val postTimeLine = Regex("""postTime=(\d+)""")

    private val noise = setOf(
        "Updating…", "Updating...", "Charging", "Battery", "USB debugging connected",
        "Wireless debugging connected", "Wireless debugging", "System UI"
    )

    fun parse(dump: String): List<Note> {
        val out = ArrayList<Note>()
        var pkg = ""
        var title = ""
        var text = ""
        var big = ""
        var time = 0L

        fun flush() {
            val cleanTitle = clean(title)
            val cleanText = clean(text).ifEmpty { clean(big) }
            if (pkg.isNotEmpty() && pkg != "android" && (cleanTitle.isNotEmpty() || cleanText.isNotEmpty())) {
                if (cleanTitle !in noise && cleanText !in noise) {
                    out += Note(pkg, cleanTitle, cleanText, time)
                }
            }
            pkg = ""
            title = ""
            text = ""
            big = ""
            time = 0L
        }

        for (raw in dump.lineSequence()) {
            val line = raw.trim()
            val start = recordStart.find(line)
            if (start != null) {
                flush()
                pkg = start.groupValues[1]
                continue
            }
            if (pkg.isEmpty()) continue
            val titleMatch = titleLine.find(line)
            if (titleMatch != null) {
                title = titleMatch.groupValues[1]
                continue
            }
            val textMatch = textLine.find(line)
            if (textMatch != null) {
                text = textMatch.groupValues[1]
                continue
            }
            val bigMatch = bigTextLine.find(line)
            if (bigMatch != null) {
                big = bigMatch.groupValues[1]
                continue
            }
            val timeMatch = postTimeLine.find(line)
            if (timeMatch != null && time == 0L) time = timeMatch.groupValues[1].toLongOrNull() ?: 0L
        }
        flush()
        return out.distinctBy { it.pkg to (it.title + it.text) }
    }

    private fun clean(value: String): String {
        var text = value.trim()
        // Android 15 writes String (words) around the value.
        val wrapped = Regex("""^(?:String|SpannableString)\s*\((.*)\)$""").find(text)
        if (wrapped != null) text = wrapped.groupValues[1]
        return text.trim().removeSurrounding("\"").replace(Regex("\\s+"), " ").take(160)
    }
}
