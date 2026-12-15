package com.pocket.assistant.core

/**
 * One entry in the command table.
 *
 * [fromText] is the fast keyword matcher. It runs with no model, so it is
 * instant and always the same. [fromArgs] builds the same command from the
 * fields that Gemma returns as JSON. Gemma also reads [detail], [fields]
 * and [examples] to make its choice.
 *
 * To add a command later: add one CommandSpec to [CommandSpecs.all], and
 * one case in CommandRunner. Nothing else changes.
 */
data class CommandSpec(
    val id: String,
    val title: String,
    val detail: String,
    val fields: List<String> = emptyList(),
    val examples: List<String> = emptyList(),
    val fromText: (String) -> Command?,
    val fromArgs: (Map<String, String>) -> Command?
)

object CommandSpecs {

    private fun textOf(text: String, vararg prefixes: String): String? {
        val lower = text.lowercase()
        for (prefix in prefixes) {
            if (lower.startsWith(prefix)) return text.substring(prefix.length).trim()
        }
        return null
    }

    private fun plain(text: String): String =
        text.trim().replace(Regex("\\s+"), " ").trimEnd('.', '!', '?').trim()

    private fun number(fields: Map<String, String>, key: String, max: Int): Int? {
        val digits = fields[key]?.filter { it.isDigit() } ?: return null
        val value = digits.toIntOrNull() ?: return null
        return if (value in 0..max) value else null
    }

    private val mailWords = Regex("""\b(e-?mails?|mails?|inbox|gmail|messages?)\b""", RegexOption.IGNORE_CASE)

    private val pauseWords = Regex("""^(pause|pause music|pause the music|pause the song)$""", RegexOption.IGNORE_CASE)
    private val resumeWords = Regex(
        """^(resume|resume music|continue|continue music|unpause|carry on)$""",
        RegexOption.IGNORE_CASE
    )
    private val nextWords = Regex("""^(next|next song|next track|skip|skip song|skip track)$""", RegexOption.IGNORE_CASE)
    private val previousWords = Regex(
        """^(previous|previous song|previous track|go back|back a track|last song)$""",
        RegexOption.IGNORE_CASE
    )
    private val stopWords = Regex(
        """^(stop|stop music|stop the music|turn off the music|silence)$""",
        RegexOption.IGNORE_CASE
    )
    private val playStart = Regex("""(?i)^(play|put on)\s+(.+)$""")
    /** "from YouTube", "on Spotify" and other app names at the end of a play sentence. */
    private val playAppSuffix = Regex(
        """(?i)(?:\s|^)(?:on|from|in|using|via|with)\s+""" +
            """(spotify|youtube\s*music|you\s*tube\s*music|yt\s*music|ytmusic|youtube|you\s*tube|""" +
            """samsung\s*music|phone\s*music(?:\s*app)?|this\s+app|built-?in(?:\s+player)?)$"""
    )
    /** App words the model may give for "the default app". */
    private val emptyAppWords = setOf(
        "", "none", "any", "default", "auto", "null", "n/a",
        "default app", "the default app", "any app", "music app"
    )
    private val markStart = Regex("""(?i)^(mark|set)\s+(.+?)\s+(?:as\s+)?(read|unread)$""")
    private val markOnly = Regex("""(?i)^(mark|set)\s+(?:as\s+)?(read|unread)$""")
    private val deleteStart = Regex("""(?i)^(delete|remove|trash)\s+(.+)$""")
    private val sendStart = Regex(
        """(?i)^(?:send\s+(?:an?\s+)?(?:e-?mail|mail)\s+(?:to\s+)?|e-?mail\s+|mail\s+)(\S+@\S+)(.*)$"""
    )
    private val replyStart = Regex(
        """(?i)^(?:reply|answer)\s*(?:(?:to\s+)?(?:it|the\s+(?:newest\s+|latest\s+|last\s+)?(?:e-?mail|mail|message)))?\s*(?:saying|with|and say|:)\s*(.+)$"""
    )
    private val mailVerb = Regex(
        """^(send|write|compose|draft|e-?mail|mail|reply|answer|mark|set|delete|remove|trash)\b""",
        RegexOption.IGNORE_CASE
    )

    private fun emailCommand(text: String): Command.Email? {
        val match = sendStart.find(plain(text)) ?: return null
        val to = match.groupValues[1].trimEnd('.', ',', ';', ':')
        var rest = match.groupValues[2].trim().trimStart(':', '-', ',').trim()
        for (prefix in listOf("saying ", "about ", "with ", "that says ", "to say ", "and say ")) {
            if (rest.startsWith(prefix, ignoreCase = true)) {
                rest = rest.substring(prefix.length).trim()
                break
            }
        }
        if (!to.contains('@')) return null
        return Command.Email(to, rest)
    }

    private fun replyCommand(text: String): Command.Reply? {
        val match = replyStart.find(plain(text)) ?: return null
        val body = match.groupValues[1].trim()
        return if (body.isEmpty()) null else Command.Reply(body)
    }

    private fun markCommand(text: String): Command.MailMark? {
        val line = plain(text)
        markStart.find(line)?.let { match ->
            val target = parseTarget(match.groupValues[2]) ?: return null
            return Command.MailMark(match.groupValues[3].equals("read", true), target)
        }
        markOnly.find(line)?.let { match ->
            return Command.MailMark(match.groupValues[2].equals("read", true), MailTarget.Latest)
        }
        return null
    }

    private fun deleteMailCommand(text: String): Command.MailDelete? {
        val line = plain(text)
        val match = deleteStart.find(line) ?: return null
        val rest = match.groupValues[2].trim()
        val lower = rest.lowercase()
        val looksLikeMail = mailWords.containsMatchIn(line) ||
            lower in setOf("it", "them", "this", "that") ||
            lower.startsWith("latest") || lower.startsWith("the latest")
        if (!looksLikeMail) return null
        val target = parseTarget(rest) ?: return null
        return Command.MailDelete(target)
    }

    private fun mailCommand(text: String): Command.Mail? {
        val line = plain(text)
        if (!mailWords.containsMatchIn(line)) return null
        if (mailVerb.containsMatchIn(line)) return null
        if (line.contains('@')) return null
        val unread = Regex("""\b(unread|new)\b""", RegexOption.IGNORE_CASE).containsMatchIn(line)
        return Command.Mail(unread)
    }

    /** "the second email", "email 3", "it", "all", "from Anna". */
    fun parseTarget(text: String): MailTarget? {
        var value = text.lowercase().trim().removeSuffix(".")
        value = value.removePrefix("the ").removePrefix("email ").removePrefix("mail ")
            .removePrefix("message ").trim()
        value = value.removeSuffix(" emails").removeSuffix(" mails").removeSuffix(" messages")
            .removeSuffix(" email").removeSuffix(" mail").removeSuffix(" message")
            .removeSuffix(" one").trim()
        if (value.isEmpty()) return null
        if (value in setOf("it", "them", "this", "that", "last", "latest", "newest")) {
            return MailTarget.Latest
        }
        if (value in setOf("all", "everything", "all of them", "them all", "every email")) {
            return MailTarget.All
        }
        numberWord(value)?.let { return MailTarget.Index(it) }
        Regex("""(?:number\s*|no\.?\s*|#\s*)?(\d{1,2})""").find(value)?.let {
            return MailTarget.Index(it.groupValues[1].toInt())
        }
        if (value.startsWith("from ")) return MailTarget.Person(value.removePrefix("from ").trim())
        if (value.startsWith("by ")) return MailTarget.Person(value.removePrefix("by ").trim())
        return MailTarget.Person(value.removeSuffix("'s").trim())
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
        "tenth" to 10, "10th" to 10
    )[value]

    val all: List<CommandSpec> = listOf(
        CommandSpec(
            id = "call",
            title = "Call a contact",
            detail = "Call a person by name, or dial a number.",
            fields = listOf("target"),
            examples = listOf("call Amma", "call 5551234"),
            fromText = { text -> textOf(text, "call ", "dial ")?.let { Command.Call(it) } },
            fromArgs = { fields ->
                fields["target"]?.trim()?.takeIf { it.isNotEmpty() }?.let { Command.Call(it) }
            }
        ),
        CommandSpec(
            id = "message",
            title = "Send a message",
            detail = "Open a text message to a person, with the words to send.",
            fields = listOf("target", "text"),
            examples = listOf("message Ali saying I am late"),
            fromText = { text ->
                val body = textOf(text, "message ", "text ", "sms ")
                if (body == null) {
                    null
                } else {
                    val parts = Regex("""(?i)^(.+?) (saying|that|:)\s*(.+)$""").find(body)
                    if (parts != null) {
                        Command.Message(parts.groupValues[1].trim(), parts.groupValues[3].trim())
                    } else {
                        val split = body.split(" ", limit = 2)
                        if (split.size == 2) {
                            Command.Message(split[0].trim(), split[1].trim())
                        } else {
                            Command.Message(body, "")
                        }
                    }
                }
            },
            fromArgs = { fields ->
                val target = fields["target"]?.trim().orEmpty()
                if (target.isEmpty()) null
                else Command.Message(target, fields["text"].orEmpty().trim())
            }
        ),
        CommandSpec(
            id = "alarm",
            title = "Set an alarm",
            detail = "Set an alarm at a time on a 24 hour clock.",
            fields = listOf("hour", "minute"),
            examples = listOf("alarm 6:30"),
            fromText = { text ->
                val lower = text.lowercase()
                if (lower.contains("alarm") || lower.startsWith("wake me")) {
                    TextTime.parse(lower)?.let { Command.Alarm(it.first, it.second) }
                } else {
                    null
                }
            },
            fromArgs = { fields ->
                val hour = number(fields, "hour", 23)
                val minute = number(fields, "minute", 59) ?: 0
                if (hour == null) null else Command.Alarm(hour, minute)
            }
        ),
        CommandSpec(
            id = "timer",
            title = "Start a timer",
            detail = "Start a countdown timer in minutes.",
            fields = listOf("minutes"),
            examples = listOf("timer 10 minutes"),
            fromText = { text ->
                val lower = text.lowercase()
                if (lower.startsWith("timer ") || lower.startsWith("set a timer")) {
                    Regex("""(\d{1,3})""").find(lower)?.value?.toIntOrNull()
                        ?.takeIf { it > 0 }
                        ?.let { Command.Timer(it) }
                } else {
                    null
                }
            },
            fromArgs = { fields ->
                number(fields, "minutes", 999)?.takeIf { it > 0 }?.let { Command.Timer(it) }
            }
        ),
        CommandSpec(
            id = "event",
            title = "Add a calendar event",
            detail = "Add an event to the calendar with a title and a time.",
            fields = listOf("title", "hour", "minute"),
            examples = listOf("remind me to pay the bill at 5"),
            fromText = { text ->
                val lower = text.lowercase()
                val isEvent = lower.startsWith("remind me") || lower.startsWith("reminder") ||
                    lower.startsWith("event ") || lower.startsWith("calendar ") ||
                    lower.startsWith("meeting ") || lower.startsWith("add an event")
                if (isEvent) {
                    TextTime.parse(lower)?.let { Command.Event(TextTime.title(lower), it.first, it.second) }
                } else {
                    null
                }
            },
            fromArgs = { fields ->
                val hour = number(fields, "hour", 23)
                val minute = number(fields, "minute", 59) ?: 0
                val title = fields["title"]?.trim().orEmpty()
                if (hour == null) null
                else Command.Event(title.ifEmpty { "Reminder" }, hour, minute)
            }
        ),
        CommandSpec(
            id = "note",
            title = "Save a note",
            detail = "Save one short note on the phone.",
            fields = listOf("text"),
            examples = listOf("note buy milk"),
            fromText = { text ->
                textOf(text, "note ", "remember ")?.takeIf { it.isNotEmpty() }?.let { Command.Note(it) }
            },
            fromArgs = { fields ->
                fields["text"]?.trim()?.takeIf { it.isNotEmpty() }?.let { Command.Note(it) }
            }
        ),
        CommandSpec(
            id = "open",
            title = "Open an app",
            detail = "Open an app on the phone by its name.",
            fields = listOf("name"),
            examples = listOf("open WhatsApp"),
            fromText = { text -> textOf(text, "open ")?.let { Command.OpenApp(it) } },
            fromArgs = { fields ->
                fields["name"]?.trim()?.takeIf { it.isNotEmpty() }?.let { Command.OpenApp(it) }
            }
        ),
        CommandSpec(
            id = "torch",
            title = "Flashlight on or off",
            detail = "Turn the flashlight on or off. Fields: on is true or false.",
            fields = listOf("on"),
            examples = listOf("turn on the flashlight"),
            fromText = { text ->
                val lower = text.lowercase()
                val hit = Regex("""^(turn )?(on|off) (the )?(torch|flashlight)$""").matches(lower) ||
                    Regex("""^(torch|flashlight) (on|off)$""").matches(lower)
                if (hit) Command.Torch(on = !lower.contains("off")) else null
            },
            fromArgs = { fields ->
                val on = fields["on"]?.lowercase()
                when {
                    on == null -> null
                    on == "true" || on == "on" || on == "1" -> Command.Torch(true)
                    else -> Command.Torch(false)
                }
            }
        ),
        CommandSpec(
            id = "battery",
            title = "Battery level",
            detail = "Read the battery level of the phone.",
            fields = emptyList(),
            examples = listOf("battery"),
            fromText = { text ->
                val lower = text.lowercase()
                if (lower == "battery" || lower.contains("battery level") || lower.contains("battery status")) {
                    Command.Battery
                } else {
                    null
                }
            },
            fromArgs = { Command.Battery }
        ),
        CommandSpec(
            id = "play",
            title = "Play music",
            detail = "Play a song, a mood, or music in a music app. " +
                "The app field is optional: it is the music app that the user names, " +
                "for example Spotify, YouTube, YouTube Music, or Samsung Music. " +
                "Leave app empty when the user did not name a music app.",
            fields = listOf("query", "app"),
            examples = listOf("play Heat Waves", "play calm music on YouTube Music", "play music from YouTube"),
            fromText = { text ->
                val match = playStart.find(plain(text)) ?: return@CommandSpec null
                var query = match.groupValues[2].trim().trimEnd('.', '!', '?').trim()
                var app = ""
                playAppSuffix.find(query)?.let { hit ->
                    app = hit.groupValues[1].trim()
                    query = query.removeRange(hit.range).trim()
                }
                if (query.startsWith("the ", ignoreCase = true)) query = query.substring(4).trim()
                if (query.isEmpty()) query = "music"
                Command.Play(query, app = app)
            },
            fromArgs = { fields ->
                val query = fields["query"]?.trim().orEmpty()
                val rawApp = fields["app"]?.trim().orEmpty()
                if (rawApp.lowercase() in emptyAppWords) {
                    Command.Play(query.ifEmpty { "music" })
                } else {
                    Command.Play(query.ifEmpty { "music" }, app = rawApp.take(40))
                }
            }
        ),
        CommandSpec(
            id = "pause",
            title = "Pause music",
            detail = "Pause the music that is playing.",
            fields = emptyList(),
            examples = listOf("pause music"),
            fromText = { text -> if (pauseWords.matches(plain(text))) Command.MusicPause else null },
            fromArgs = { Command.MusicPause }
        ),
        CommandSpec(
            id = "resume",
            title = "Resume music",
            detail = "Play the music again after a pause.",
            fields = emptyList(),
            examples = listOf("resume music"),
            fromText = { text -> if (resumeWords.matches(plain(text))) Command.MusicResume else null },
            fromArgs = { Command.MusicResume }
        ),
        CommandSpec(
            id = "next",
            title = "Next song",
            detail = "Go to the next song.",
            fields = emptyList(),
            examples = listOf("next song"),
            fromText = { text -> if (nextWords.matches(plain(text))) Command.MusicNext else null },
            fromArgs = { Command.MusicNext }
        ),
        CommandSpec(
            id = "previous",
            title = "Previous song",
            detail = "Go back to the song before this one.",
            fields = emptyList(),
            examples = listOf("previous song"),
            fromText = { text -> if (previousWords.matches(plain(text))) Command.MusicPrevious else null },
            fromArgs = { Command.MusicPrevious }
        ),
        CommandSpec(
            id = "stop",
            title = "Stop music",
            detail = "Stop the music that is playing.",
            fields = emptyList(),
            examples = listOf("stop music"),
            fromText = { text -> if (stopWords.matches(plain(text))) Command.MusicStop else null },
            fromArgs = { Command.MusicStop }
        ),
        CommandSpec(
            id = "email",
            title = "Send an email",
            detail = "Send a short email to an address. Gmail must be set in the Settings tab.",
            fields = listOf("to", "text"),
            examples = listOf("email anna@example.com saying I am late"),
            fromText = { text -> emailCommand(text) },
            fromArgs = { fields ->
                val to = fields["to"]?.trim().orEmpty()
                val text = fields["text"]?.trim().orEmpty()
                if (to.contains('@') && text.isNotEmpty()) Command.Email(to, text) else null
            }
        ),
        CommandSpec(
            id = "reply",
            title = "Reply to the newest email",
            detail = "Send a short reply to the newest email in Gmail.",
            fields = listOf("text"),
            examples = listOf("reply saying I will come at 5"),
            fromText = { text -> replyCommand(text) },
            fromArgs = { fields ->
                fields["text"]?.trim()?.takeIf { it.isNotEmpty() }?.let { Command.Reply(it) }
            }
        ),
        CommandSpec(
            id = "mail_mark",
            title = "Mark email read or unread",
            detail = "Mark one, some, or all emails as read or unread. Target can be all, latest, a number, or a name.",
            fields = listOf("state", "target"),
            examples = listOf("mark all emails as read"),
            fromText = { text -> markCommand(text) },
            fromArgs = { fields ->
                val state = fields["state"]?.trim()?.lowercase()
                if (state != "read" && state != "unread") return@CommandSpec null
                val target = parseTarget(fields["target"]?.trim().orEmpty()) ?: MailTarget.Latest
                Command.MailMark(state == "read", target)
            }
        ),
        CommandSpec(
            id = "mail_delete",
            title = "Delete an email",
            detail = "Move one or more emails to the Gmail trash. Read email first. Target can be all, latest, a number, or a name.",
            fields = listOf("target"),
            examples = listOf("delete the latest email"),
            fromText = { text -> deleteMailCommand(text) },
            fromArgs = { fields ->
                val target = parseTarget(fields["target"]?.trim().orEmpty()) ?: return@CommandSpec null
                Command.MailDelete(target)
            }
        ),
        CommandSpec(
            id = "mail",
            title = "Read email",
            detail = "Read the newest emails from Gmail. Say if you want only unread email.",
            fields = listOf("unread"),
            examples = listOf("check my email", "show unread emails"),
            fromText = { text -> mailCommand(text) },
            fromArgs = { fields ->
                val unread = fields["unread"]?.trim()?.lowercase()
                Command.Mail(unread == "true" || unread == "yes" || unread == "1" || unread == "unread")
            }
        ),
        CommandSpec(
            id = "ask",
            title = "Ask a question",
            detail = "Ask Gemma a question. Gemma may also use your notes.",
            fields = listOf("question"),
            examples = listOf("what is my rent?"),
            fromText = { null },
            fromArgs = { fields ->
                val question = fields["question"]?.trim().orEmpty()
                if (question.isEmpty()) null else Command.Ask(question)
            }
        )
    )

    fun byId(id: String): CommandSpec? = all.firstOrNull { it.id == id }
}
