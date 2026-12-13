package com.elormes.offlinechat

/**
 * Reads a short chat line and decides what the app should do.
 * A long line, or a line this class does not know, goes to the model.
 */
object Assistant {

    /** Which emails an action works on. */
    sealed class Target {
        object All : Target()
        object Latest : Target()
        data class Index(val number: Int) : Target()
        data class Person(val name: String) : Target()
    }

    sealed class Command {
        data class Mail(val unreadOnly: Boolean) : Command()
        data class Mark(val read: Boolean, val target: Target) : Command()
        data class Delete(val target: Target) : Command()
        data class Send(val to: String, val about: String, val replyTo: Target?) : Command()
        data class Play(val query: String) : Command()
        object Pause : Command()
        object Resume : Command()
        object Next : Command()
        object Previous : Command()
        object Stop : Command()
    }

    private const val MAX_COMMAND_CHARS = 90

    private val pauseWords = Regex(
        "^(pause|pause music|pause the music|pause the song)$",
        RegexOption.IGNORE_CASE,
    )
    private val resumeWords = Regex(
        "^(resume|resume music|continue|unpause|carry on)$",
        RegexOption.IGNORE_CASE,
    )
    private val nextWords = Regex("^(next|next song|next track|skip|skip song)$", RegexOption.IGNORE_CASE)
    private val previousWords = Regex(
        "^(previous|previous song|go back|back a track|last song)$",
        RegexOption.IGNORE_CASE,
    )
    private val stopWords = Regex(
        "^(stop|stop music|stop the music|turn off the music|silence)$",
        RegexOption.IGNORE_CASE,
    )
    private val playStart = Regex("^(play|start|put on)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val playTail = Regex("^(.+?)\\s+(music|song|songs)$", RegexOption.IGNORE_CASE)
    private val mailWords = Regex("\\b(e-?mails?|mails?|inbox|gmail)\\b", RegexOption.IGNORE_CASE)
    private val markStart = Regex(
        "^(mark|set)\\s+(.+?)\\s+(?:as\\s+)?(read|unread)$",
        RegexOption.IGNORE_CASE,
    )
    private val deleteStart = Regex("^(delete|remove|trash)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val sendStart = Regex(
        "^(?:send|write|compose|draft)\\s+(?:an?\\s+)?(?:new\\s+)?(?:e-?mail|mail|message)?\\s*" +
            "(?:to\\s+)?([^\\s]+@[^\\s]+)\\.?\\s*(.*)$",
        RegexOption.IGNORE_CASE,
    )
    private val emailStart = Regex(
        "^email\\s+([^\\s]+@[^\\s]+)\\.?\\s*(.*)$",
        RegexOption.IGNORE_CASE,
    )
    private val replyStart = Regex(
        "^(?:reply|answer)\\s*(?:to\\s+(.+?))?(?:\\s+(?:saying|about|and say)\\s+(.+))?$",
        RegexOption.IGNORE_CASE,
    )

    fun parse(text: String): Command? {
        val line = text.trim().replace(Regex("\\s+"), " ")
        if (line.isEmpty() || line.length > MAX_COMMAND_CHARS) return null
        val plain = line.trimEnd('.', '!', '?').trim()

        if (pauseWords.matches(plain)) return Command.Pause
        if (resumeWords.matches(plain)) return Command.Resume
        if (nextWords.matches(plain)) return Command.Next
        if (previousWords.matches(plain)) return Command.Previous
        if (stopWords.matches(plain)) return Command.Stop

        markStart.find(plain)?.let { match ->
            val target = parseTarget(match.groupValues[2]) ?: return null
            return Command.Mark(match.groupValues[3].equals("read", true), target)
        }

        deleteStart.find(plain)?.let { match ->
            val target = parseTarget(match.groupValues[2]) ?: return null
            return Command.Delete(target)
        }

        sendStart.find(plain)?.let { match ->
            return Command.Send(
                to = match.groupValues[1].trim(),
                about = cleanAbout(match.groupValues[2]),
                replyTo = null,
            )
        }

        emailStart.find(plain)?.let { match ->
            return Command.Send(
                to = match.groupValues[1].trim(),
                about = cleanAbout(match.groupValues[2]),
                replyTo = null,
            )
        }

        replyStart.find(plain)?.let { match ->
            val target = parseTarget(match.groupValues[1]) ?: Target.Latest
            return Command.Send(
                to = "",
                about = cleanAbout(match.groupValues[2]),
                replyTo = target,
            )
        }

        if (mailWords.containsMatchIn(plain)) {
            val unread = Regex("\\b(unread|new|latest|recent)\\b", RegexOption.IGNORE_CASE)
                .containsMatchIn(plain)
            return Command.Mail(unreadOnly = unread)
        }

        playStart.find(plain)?.let { match ->
            var query = match.groupValues[2].trim()
            // "play the music" -> "music"
            query = query.removePrefix("the ").removePrefix("some ").trim()
            query = playTail.find(query)?.groupValues?.get(1)?.trim() ?: query
            return Command.Play(query.trimEnd('.', '!', '?').trim())
        }
        return null
    }

    /** "the second email", "email 3", "it", "all", "from Anna". */
    fun parseTarget(text: String): Target? {
        var value = text.lowercase().trim().removeSuffix(".")
        value = value.removePrefix("the ").removePrefix("email ").removePrefix("mail ")
            .removePrefix("message ").trim()
        value = value.removeSuffix(" emails").removeSuffix(" mails").removeSuffix(" messages")
            .removeSuffix(" email").removeSuffix(" mail").removeSuffix(" message")
            .removeSuffix(" one").trim()

        if (value.isEmpty()) return null
        if (value in setOf("it", "them", "this", "that", "last", "latest")) {
            return Target.Latest
        }
        if (value in setOf("all", "everything", "all of them", "them all", "every email")) {
            return Target.All
        }

        numberWord(value)?.let { return Target.Index(it) }
        Regex("(?:number\\s*|no\\.?\\s*|#\\s*)?(\\d{1,2})").find(value)?.let {
            return Target.Index(it.groupValues[1].toInt())
        }
        if (value.startsWith("from ")) return Target.Person(value.removePrefix("from ").trim())
        if (value.startsWith("by ")) return Target.Person(value.removePrefix("by ").trim())
        return Target.Person(value.removeSuffix("'s").trim())
    }

    private fun numberWord(value: String): Int? = mapOf(
        "first" to 1, "1st" to 1,
        "second" to 2, "2nd" to 2,
        "third" to 3, "3rd" to 3,
        "fourth" to 4, "4th" to 4,
        "fifth" to 5, "5th" to 5,
        "sixth" to 6, "6th" to 6,
        "seventh" to 7, "7th" to 7,
        "eighth" to 8, "8th" to 8,
        "ninth" to 9, "9th" to 9,
        "tenth" to 10, "10th" to 10,
    )[value]

    private fun cleanAbout(text: String): String {
        var value = text.trim()
        for (prefix in listOf("about ", "saying ", "that says ", "to say ", "with the text ")) {
            if (value.startsWith(prefix, ignoreCase = true)) {
                value = value.substring(prefix.length).trim()
            }
        }
        return value.trimEnd('.', '!', '?').trim()
    }

    /** Picks the emails an action must change. */
    fun pick(mails: List<Mail>, target: Target): List<Mail> = when (target) {
        Target.All -> mails
        Target.Latest -> mails.take(1)
        is Target.Index -> listOfNotNull(mails.getOrNull(target.number - 1))
        is Target.Person -> {
            val name = target.name.lowercase()
            mails.filter { mail -> name.isNotEmpty() && mail.from.lowercase().contains(name) }
        }
    }

    /** True for words that mean "just play something". */
    fun isAnyMusic(query: String): Boolean {
        val words = setOf(
            "", "music", "a song", "song", "songs", "something", "anything",
            "any song", "some music", "a tune", "tune", "the music",
        )
        return words.contains(query.trim().lowercase())
    }

    /**
     * Picks the songs for a query. Every word of the query must appear in the
     * title, the artist or the album.
     */
    fun match(tracks: List<Track>, query: String): List<Track> {
        val words = query.lowercase().split(Regex("\\s+")).filter { it.length > 1 }
        if (words.isEmpty()) return emptyList()
        return tracks.filter { track ->
            val text = (track.title + " " + track.artist + " " + track.album).lowercase()
            words.all { text.contains(it) }
        }
    }

    /** The text the model gets so it can talk about the newest emails. */
    fun mailDigest(mails: List<Mail>, unreadOnly: Boolean): String {
        if (mails.isEmpty()) return ""
        val builder = StringBuilder()
        builder.append("Newest emails from the user's Gmail")
        if (unreadOnly) builder.append(" that are not read yet")
        builder.append(". Use only this list. Do not invent emails or senders.\n\n")
        mails.forEachIndexed { index, mail ->
            builder.append(index + 1).append(". ")
            builder.append("From: ").append(mail.from).append('\n')
            builder.append("   Subject: ").append(mail.subject).append('\n')
            if (mail.date.isNotBlank()) builder.append("   Date: ").append(mail.date).append('\n')
            builder.append("   ").append(if (mail.unread) "Not read yet" else "Read").append('\n')
            if (mail.preview.isNotBlank()) {
                builder.append("   Start: ").append(mail.preview).append('\n')
            }
        }
        return builder.toString()
    }
}
