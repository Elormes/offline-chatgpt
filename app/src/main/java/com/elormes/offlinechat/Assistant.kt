package com.elormes.offlinechat

/**
 * Reads a short chat line and decides what the app should do.
 * A long line is normal chat: it goes to the model.
 */
object Assistant {

    sealed class Command {
        data class Play(val query: String) : Command()
        object Pause : Command()
        object Resume : Command()
        object Next : Command()
        object Stop : Command()
        data class Mail(val unreadOnly: Boolean) : Command()
    }

    private const val MAX_COMMAND_CHARS = 80

    private val playStart = Regex("^(play|start|put on)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val playTail = Regex("^(.+?)\\s+(music|song|songs)$", RegexOption.IGNORE_CASE)
    private val pauseWords = Regex("^(pause|pause music|pause the music|hold on)$", RegexOption.IGNORE_CASE)
    private val resumeWords = Regex("^(resume|resume music|continue|unpause|carry on)$", RegexOption.IGNORE_CASE)
    private val nextWords = Regex("^(next|next song|next track|skip|skip song)$", RegexOption.IGNORE_CASE)
    private val stopWords = Regex("^(stop|stop music|stop the music|turn off the music|silence)$", RegexOption.IGNORE_CASE)
    private val mailWords = Regex("\\b(e-?mails?|mails?|inbox|gmail)\\b", RegexOption.IGNORE_CASE)

    fun parse(text: String): Command? {
        val line = text.trim().replace(Regex("\\s+"), " ")
        if (line.isEmpty() || line.length > MAX_COMMAND_CHARS) return null
        val plain = line.trimEnd('.', '!', '?').trim()

        if (pauseWords.matches(plain)) return Command.Pause
        if (resumeWords.matches(plain)) return Command.Resume
        if (nextWords.matches(plain)) return Command.Next
        if (stopWords.matches(plain)) return Command.Stop

        val play = playStart.find(plain)
        if (play != null) {
            var query = play.groupValues[2].trim()
            // "play the music" -> "music"
            query = query.removePrefix("the ").removePrefix("some ").trim()
            query = playTail.find(query)?.groupValues?.get(1)?.trim() ?: query
            return Command.Play(query.trimEnd('.', '!', '?').trim())
        }

        if (mailWords.containsMatchIn(plain)) {
            val unread = Regex("\\b(unread|new|latest|recent)\\b", RegexOption.IGNORE_CASE)
                .containsMatchIn(plain)
            return Command.Mail(unreadOnly = unread)
        }
        return null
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
