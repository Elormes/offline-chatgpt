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
        """^(previous|previous song|previous track|back a track|last song)$""",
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

    private fun messageCommand(raw: String): Command.Message? {
        val line = plain(raw)
        val head = Regex(
            """(?i)^(?:send\s+(?:a\s+)?(?:text\s+|sms\s+)?message\s+to|send\s+(?:a\s+)?(?:text|sms)\s+to|message|text|sms)\s+(.+)$"""
        ).find(line) ?: return null
        val body = head.groupValues[1].trim()
        if (body.isEmpty()) return null
        val colon = Regex("""^(.+?):\s*(.+)$""").find(body)
        if (colon != null) {
            return Command.Message(colon.groupValues[1].trim(), colon.groupValues[2].trim())
        }
        val parts = Regex("""(?i)^(.+?)\s+(?:saying|that|with)\s+(.+)$""").find(body)
        if (parts != null) {
            return Command.Message(parts.groupValues[1].trim(), parts.groupValues[2].trim())
        }
        val split = body.split(" ", limit = 2)
        return if (split.size == 2) Command.Message(split[0].trim(), split[1].trim())
        else Command.Message(body, "")
    }

    private fun volumeCommand(raw: String): Command.Volume? {
        val line = plain(raw).lowercase()
        return when (line) {
            "volume up", "turn volume up", "turn up the volume", "turn the volume up",
            "louder", "make it louder", "increase the volume", "increase volume",
            "raise the volume", "volume higher" -> Command.Volume(VolumeAction.UP)
            "volume down", "turn volume down", "turn down the volume", "turn the volume down",
            "quieter", "lower the volume", "decrease the volume", "decrease volume",
            "volume lower" -> Command.Volume(VolumeAction.DOWN)
            "mute", "mute the sound", "mute sound", "mute volume", "mute audio" ->
                Command.Volume(VolumeAction.MUTE)
            "unmute", "unmute the sound", "unmute sound", "unmute audio" ->
                Command.Volume(VolumeAction.UNMUTE)
            else -> null
        }
    }

    private fun keyCommand(raw: String): Command.PhoneKeyAction? {
        val line = plain(raw).lowercase()
        return when {
            Regex("""^(?:go|press|navigate)\s+back$|^back$|^press the back button$""").matches(line) ->
                Command.PhoneKeyAction(PhoneKey.BACK)
            Regex("""^(?:go|press|navigate)\s+home$|^home$|^home screen$|^go to (?:the )?home screen$""").matches(line) ->
                Command.PhoneKeyAction(PhoneKey.HOME)
            Regex("""^(?:open|show|view)\s+(?:the\s+)?recent\s+apps$|^(?:go to )?recent apps$|^show recents$|^recents$|^app switcher$""").matches(line) ->
                Command.PhoneKeyAction(PhoneKey.RECENTS)
            Regex("""^(?:take\s+)?(?:a\s+)?screenshot$|^capture (?:the )?screen$|^screen ?shot$""").matches(line) ->
                Command.PhoneKeyAction(PhoneKey.SCREENSHOT)
            else -> null
        }
    }

    private fun toggleCommand(raw: String): Command.Toggle? {
        val line = plain(raw).lowercase()
        fun kindOf(name: String): ToggleKind? = when (name) {
            "wi-fi", "wifi", "wlan" -> ToggleKind.WIFI
            "bluetooth" -> ToggleKind.BLUETOOTH
            "airplane mode", "flight mode" -> ToggleKind.AIRPLANE
            "do not disturb", "dnd" -> ToggleKind.DND
            "auto rotate", "auto-rotate", "auto rotation" -> ToggleKind.ROTATION
            else -> null
        }
        if (line == "lock rotation" || line == "lock screen rotation" ||
            line == "lock the rotation" || line == "lock the screen rotation"
        ) return Command.Toggle(ToggleKind.ROTATION, false)
        if (line == "unlock rotation" || line == "unlock screen rotation" ||
            line == "unlock the rotation" || line == "unlock the screen rotation"
        ) return Command.Toggle(ToggleKind.ROTATION, true)
        Regex("""^(?:turn|switch|set)\s+(on|off)\s+(?:the\s+)?(.+)$""").find(line)?.let { match ->
            val kind = kindOf(match.groupValues[2].trim()) ?: return@let
            return Command.Toggle(kind, match.groupValues[1] == "on")
        }
        Regex("""^(enable|disable)\s+(.+)$""").find(line)?.let { match ->
            val kind = kindOf(match.groupValues[2].trim()) ?: return@let
            return Command.Toggle(kind, match.groupValues[1] == "enable")
        }
        Regex("""^(.+?)\s+(on|off)$""").find(line)?.let { match ->
            val kind = kindOf(match.groupValues[1].trim()) ?: return@let
            return Command.Toggle(kind, match.groupValues[2] == "on")
        }
        return null
    }

    private fun openScreenCommand(raw: String): Command.OpenScreen? {
        val line = plain(raw).lowercase()
        val screens = listOf(
            Regex("""^(?:open|show|go to|view)\s+(?:the\s+)?(?:alarms?|alarm clock)$""") to "alarms",
            Regex("""^(?:alarms?|alarm clock)$""") to "alarms",
            Regex("""^(?:open|show|go to|view)\s+(?:the\s+)?timer$""") to "timer",
            Regex("""^(?:open|show|go to|view)\s+(?:the\s+)?(?:wi-?fi|wifi)(?:\s+settings)?$|^(?:wi-?fi|wifi)\s+settings$""") to "wifi",
            Regex("""^(?:open|show|go to|view)\s+(?:the\s+)?bluetooth(?:\s+settings)?$|^bluetooth\s+settings$""") to "bluetooth",
            Regex("""^(?:open|show|go to|view)\s+(?:the\s+)?sound(?:\s+settings)?$|^sound\s+settings$""") to "sound",
            Regex("""^(?:open|show|go to|view)\s+(?:the\s+)?display(?:\s+settings)?$|^display\s+settings$""") to "display",
            Regex("""^(?:open|show|go to|view)\s+(?:the\s+)?battery(?:\s+saver)?\s+settings$|^battery\s+saver$""") to "battery",
            Regex("""^(?:open|show|go to|view)\s+(?:the\s+)?location(?:\s+settings)?$|^location\s+settings$""") to "location",
            Regex("""^(?:open|show|go to|view)\s+(?:the\s+)?app(?:lication)?s?\s+settings$""") to "apps",
            Regex("""^(?:open|show|go to|view)\s+(?:the\s+)?notification(?:s)?\s+settings$""") to "notifications",
            Regex("""^(?:open|show|go to|view)\s+(?:the\s+)?date(?:\s+and\s+time)?\s+settings$|^(?:open|show)\s+date and time$""") to "date",
            Regex("""^(?:open|show|go to|view)\s+(?:the\s+)?language(?:\s+settings)?$|^language\s+settings$""") to "language",
            Regex("""^(?:open|show|go to|view)\s+(?:the\s+)?storage(?:\s+settings)?$|^storage\s+settings$""") to "storage",
            Regex("""^(?:open|show|go to|view)\s+(?:the\s+)?security(?:\s+settings)?$|^security\s+settings$""") to "security",
            Regex("""^(?:open|show|go to|view)\s+(?:the\s+)?accessibility(?:\s+settings)?$|^accessibility\s+settings$""") to "accessibility",
            Regex("""^(?:open|show|go to|view)\s+(?:the\s+)?developer(?:\s+options|\s+settings)?$|^developer\s+options$""") to "developer",
            Regex("""^(?:open|show|go to|view)\s+(?:the\s+)?airplane(?:\s+mode)?\s+settings$|^airplane\s+mode\s+settings$""") to "airplane",
        )
        for ((pattern, target) in screens) {
            if (pattern.matches(line)) return Command.OpenScreen(target)
        }
        return null
    }

    private fun searchCommand(raw: String): Command.Search? {
        val line = plain(raw)
        val afterApp = Regex(
            """(?i)^(?:search|look for|find)\s+(spotify|youtube music|you tube music|youtube|you tube|maps|google maps|play store|google play|contacts)\s+for\s+(.+)$"""
        ).find(line)
        if (afterApp != null) {
            val query = afterApp.groupValues[2].trim()
            if (query.isNotEmpty()) return Command.Search(afterApp.groupValues[1].trim(), query)
        }
        val onApp = Regex(
            """(?i)^(?:search|look for|find)\s+(?:for\s+)?(.+?)\s+(?:on|in)\s+(spotify|youtube music|you tube music|youtube|you tube|maps|google maps|play store|google play|contacts)$"""
        ).find(line)
        if (onApp != null) {
            val query = onApp.groupValues[1].trim()
            if (query.isNotEmpty()) return Command.Search(onApp.groupValues[2].trim(), query)
        }
        return null
    }

    private fun openTabCommand(raw: String): Command.OpenTab? {
        val line = plain(raw).lowercase()
        if (line == "new note" || line == "add a note" || line == "write a note") return Command.OpenTab("notes")
        val match = Regex("""^(?:open|show|go to)\s+(?:the\s+)?(assistant|notes|commands|model|settings|models)\s+(?:tab|page)$""").find(line)
            ?: return null
        val name = match.groupValues[1].let { if (it == "models") "model" else it }
        return Command.OpenTab(name)
    }

    private val notifReply = Regex(
        """^(?:reply|answer)\s+to\s+([A-Za-z][A-Za-z .'\-]{0,30}?)(?::|\s+(?:saying|with|and say))\s*(.+)$""",
        RegexOption.IGNORE_CASE
    )

    private fun notificationReplyCommand(raw: String): Command.NotificationReply? {
        val line = plain(raw)
        val match = notifReply.find(line) ?: return null
        val target = match.groupValues[1].trim()
        val text = match.groupValues[2].trim()
        if (target.isEmpty() || text.isEmpty()) return null
        val lower = target.lowercase()
        if (lower.contains("email") || lower.contains("mail") || lower in setOf("it", "this", "that", "the message")) {
            return null
        }
        return Command.NotificationReply(target, text)
    }

    private fun startConversationCommand(raw: String): Command.StartConversation? {
        val line = plain(raw)
        val session = Regex(
            """(?i)^(?:start|have|begin)\s+(?:a\s+)?conversation\s+with\s+(.+?)\s+(?:on|in|using)\s+(.+?)$"""
        ).find(line) ?: return null
        val target = session.groupValues[1].trim().trim('"', '“', '”')
        val app = session.groupValues[2].trim()
        return if (target.isNotBlank() && app.isNotBlank()) Command.StartConversation(app, target) else null
    }

    private fun screenTaskCommand(raw: String): Command.ScreenTask? {
        val line = plain(raw)

        // Natural-language direct messages: open Instagram and text Alex: "Hi".
        val naturalMessage = Regex(
            """(?i)^open\s+(.+?)\s+and\s+(?:text|message|dm)\s+(.+?)\s*(?::|\bsaying\b|\bwith\b)\s*["“]?(.+?)["”]?$"""
        ).find(line)
        if (naturalMessage != null) {
            val app = naturalMessage.groupValues[1].trim()
            val target = naturalMessage.groupValues[2].trim().trim('"', '“', '”')
            val message = naturalMessage.groupValues[3].trim().trim('"', '“', '”')
            if (app.isNotBlank() && target.isNotBlank() && message.isNotBlank()) {
                return Command.ScreenTask(app, "Find the conversation with $target and send the message: $message")
            }
        }

        // Deterministically capture the app, conversation name, and message.
        // This keeps multi-step app requests out of ordinary chat when the
        // small intent model returns malformed JSON or declines the route.
        val conversationMessage = Regex(
            """(?i)^open\s+(.+?),\s*(?:find|open)\s+(?:a\s+|the\s+)?conversation\s+with\s+["“](.+?)["”],?\s*(?:and\s+)?send\s+(?:them|a message)\s+["“](.+?)["”]$"""
        ).find(line)
        if (conversationMessage != null) {
            val app = conversationMessage.groupValues[1].trim()
            val target = conversationMessage.groupValues[2].trim()
            val message = conversationMessage.groupValues[3].trim()
            if (app.isNotEmpty() && target.isNotEmpty() && message.isNotEmpty()) {
                return Command.ScreenTask(
                    app,
                    "Find the conversation with $target and send the message $message."
                )
            }
        }

        if (Regex("""(?i)^(?:play|shuffle|start)\s+(?:my\s+)?liked\s+songs(?:\s+(?:on\s+shuffle|shuffled|shuffle))?$""").matches(line)) {
            return Command.ScreenTask("", "Open Liked Songs and start shuffle play.")
        }
        val afterTo = Regex(
            """(?i)^(?:send\s+(?:a\s+)?whatsapp(?:\s+message)?\s+to|whatsapp)\s+(.+?)(?::|\s+(?:saying|with|and say))\s*(.+)$"""
        ).find(line)
        if (afterTo != null) {
            val target = afterTo.groupValues[1].trim()
            val text = afterTo.groupValues[2].trim()
            if (target.isNotEmpty() && text.isNotEmpty()) {
                return Command.ScreenTask("WhatsApp", "Send the message \"$text\" to $target.")
            }
        }
        val onWhatsApp = Regex(
            """(?i)^(?:send\s+a\s+message\s+to|message|text)\s+(.+?)\s+(?:on|using)\s+whatsapp(?::|\s+(?:saying|with|and say))\s*(.+)$"""
        ).find(line)
        if (onWhatsApp != null) {
            val target = onWhatsApp.groupValues[1].trim()
            val text = onWhatsApp.groupValues[2].trim()
            if (target.isNotEmpty() && text.isNotEmpty()) {
                return Command.ScreenTask("WhatsApp", "Send the message \"$text\" to $target.")
            }
        }
        return null
    }

    private fun readScreenCommand(raw: String): Command.ScreenQuestion? {
        val line = plain(raw)
        val hit = Regex(
            """(?i)^(?:what(?:'s| is)\s+on\s+(?:my|the)\s+screen|what(?:'s| is)\s+this(?:\s+page)?|what\s+am\s+i\s+looking\s+at|read\s+(?:my|the|this)\s+(?:screen|page)|summari[sz]e\s+(?:this|my|the)\s+(?:page|screen|article)|describe\s+(?:my|the)\s+screen)$"""
        ).matches(line)
        return if (hit) Command.ScreenQuestion(line) else null
    }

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
            id = "notifications",
            title = "Read notifications",
            detail = "Read the newest notifications and messages on the phone.",
            fields = emptyList(),
            examples = listOf("read my notifications", "check my messages"),
            fromText = { text ->
                val line = plain(text).lowercase()
                if (Regex("""^(?:read|check|show|see|any)\s+(?:my\s+|the\s+)?(?:notifications?|messages?)$|^what\s+are\s+my\s+notifications?$|^what(?:'s| is)\s+my\s+notifications?$|^notifications$""").matches(line)) {
                    Command.Notifications
                } else null
            },
            fromArgs = { Command.Notifications }
        ),
        CommandSpec(
            id = "reply_message",
            title = "Reply to a person",
            detail = "Send a reply to a person who sent a notification or a message. Fields: target (the person's name) and text (the reply).",
            fields = listOf("target", "text"),
            examples = listOf("reply to Ana: on my way"),
            fromText = { text -> notificationReplyCommand(text) },
            fromArgs = { fields ->
                val target = fields["target"]?.trim().orEmpty()
                val text = fields["text"]?.trim().orEmpty()
                if (target.isEmpty() || text.isEmpty()) null else Command.NotificationReply(target, text)
            }
        ),
        CommandSpec(
            id = "conversation_session",
            title = "Start a conversation",
            detail = "Start a supervised conversation session with a named person in a named messaging app.",
            fields = listOf("app", "target"),
            examples = listOf("have a conversation with Alex on Instagram"),
            fromText = { text -> startConversationCommand(text) },
            fromArgs = { fields ->
                val app = fields["app"]?.trim().orEmpty()
                val target = fields["target"]?.trim().orEmpty()
                if (app.isBlank() || target.isBlank()) null else Command.StartConversation(app, target)
            }
        ),
        CommandSpec(
            id = "screen_task",
            title = "Do a task in an app",
            detail = "Do a multi-step task inside any installed app on AI-HUB's hidden virtual screen using its built-in ADB bridge. Use this when the user asks to navigate or perform actions inside an app and no more specific command fits. This does not require a separate OAuth connector. Fields: app (the installed app name) and task (what to do in simple words).",
            fields = listOf("app", "task"),
            examples = listOf(
                "open Instagram and send a DM to Ana saying I am running late",
                "send a WhatsApp to Ana saying I am late",
                "play my liked songs on shuffle"
            ),
            fromText = { text -> screenTaskCommand(text) },
            fromArgs = { fields ->
                val task = fields["task"]?.trim().orEmpty()
                if (task.isEmpty()) null
                else Command.ScreenTask(fields["app"]?.trim().orEmpty(), task.take(300))
            }
        ),
        CommandSpec(
            id = "read_screen",
            title = "Read the screen",
            detail = "Read the text on the phone screen and answer the user's question about it. Use when the user asks what is on the screen or asks to summarize the page.",
            fields = listOf("question"),
            examples = listOf("what is on my screen?", "summarize this page"),
            fromText = { text -> readScreenCommand(text) },
            fromArgs = { fields ->
                val question = fields["question"]?.trim().orEmpty()
                Command.ScreenQuestion(question.ifEmpty { "What is on the screen? Summarize it in a few short sentences." })
            }
        ),
        CommandSpec(
            id = "message",
            title = "Send a message",
            detail = "Open a text message to a person, with the words to send.",
            fields = listOf("target", "text"),
            examples = listOf("message Ali saying I am late"),
            fromText = { text -> messageCommand(text) },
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
            id = "open_tab",
            title = "Open a tab in this app",
            detail = "Open one tab of this app: assistant, notes, commands, model, or settings. Use for 'new note' too.",
            fields = listOf("name"),
            examples = listOf("new note", "open the notes tab"),
            fromText = { text -> openTabCommand(text) },
            fromArgs = { fields ->
                val raw = fields["name"]?.trim()?.lowercase().orEmpty()
                val name = if (raw == "models") "model" else raw
                if (name in setOf("assistant", "notes", "commands", "model", "settings")) {
                    Command.OpenTab(name)
                } else null
            }
        ),
        CommandSpec(
            id = "open_screen",
            title = "Open a phone screen",
            detail = "Open a phone setting screen, the alarms, or the timer by name, for example Wi-Fi settings, Bluetooth settings, sound settings, display settings, location settings, apps settings, notification settings, battery saver, accessibility, developer options, or alarms.",
            fields = listOf("target"),
            examples = listOf("open Wi-Fi settings", "open alarms"),
            fromText = { text -> openScreenCommand(text) },
            fromArgs = { fields ->
                val target = fields["target"]?.trim()?.lowercase().orEmpty()
                val known = setOf(
                    "alarms", "timer", "wifi", "bluetooth", "sound", "display", "battery",
                    "location", "apps", "notifications", "date", "language", "storage",
                    "security", "accessibility", "developer", "airplane"
                )
                if (target in known) Command.OpenScreen(target) else null
            }
        ),
        CommandSpec(
            id = "search",
            title = "Search inside an app",
            detail = "Open an app and search for something. Apps: Spotify, YouTube Music, YouTube, Maps, Play Store, Contacts. When the hidden screen is on, the first result is opened on the hidden screen. Otherwise the search opens on the phone screen.",
            fields = listOf("app", "query"),
            examples = listOf("search Spotify for Thriller", "find coffee shops on Maps"),
            fromText = { text -> searchCommand(text) },
            fromArgs = { fields ->
                val app = fields["app"]?.trim().orEmpty()
                val query = fields["query"]?.trim().orEmpty()
                if (app.isEmpty() || query.isEmpty()) null else Command.Search(app, query)
            }
        ),
        CommandSpec(
            id = "toggle",
            title = "Turn a phone switch on or off",
            detail = "Turn Wi-Fi, Bluetooth, Airplane mode, Do Not Disturb, or auto-rotate on or off. Fields: kind is wifi, bluetooth, airplane, dnd, or rotation; on is true or false. For rotation, true means auto-rotate is on and false means rotation is locked.",
            fields = listOf("kind", "on"),
            examples = listOf("turn on Wi-Fi", "turn off Bluetooth", "lock rotation"),
            fromText = { text -> toggleCommand(text) },
            fromArgs = { fields ->
                val kind = when (fields["kind"]?.trim()?.lowercase()?.replace("_", " ")) {
                    "wifi", "wi-fi", "wlan" -> ToggleKind.WIFI
                    "bluetooth" -> ToggleKind.BLUETOOTH
                    "airplane", "airplane mode", "flight mode" -> ToggleKind.AIRPLANE
                    "dnd", "do not disturb" -> ToggleKind.DND
                    "rotation", "auto rotate", "auto-rotate", "auto rotation" -> ToggleKind.ROTATION
                    else -> null
                } ?: return@CommandSpec null
                val raw = fields["on"]?.trim()?.lowercase()
                val on = when (raw) {
                    "true", "on", "yes", "1", "enable" -> true
                    "false", "off", "no", "0", "disable" -> false
                    else -> null
                } ?: return@CommandSpec null
                Command.Toggle(kind, on)
            }
        ),
        CommandSpec(
            id = "volume",
            title = "Change the media volume",
            detail = "Turn the media volume up or down, mute it, or unmute it. Fields: action is up, down, mute, or unmute.",
            fields = listOf("action"),
            examples = listOf("volume up", "volume down", "mute"),
            fromText = { text -> volumeCommand(text) },
            fromArgs = { fields ->
                when (fields["action"]?.trim()?.lowercase()) {
                    "up", "raise", "louder", "increase" -> Command.Volume(VolumeAction.UP)
                    "down", "lower", "quieter", "decrease" -> Command.Volume(VolumeAction.DOWN)
                    "mute", "silent" -> Command.Volume(VolumeAction.MUTE)
                    "unmute", "sound on" -> Command.Volume(VolumeAction.UNMUTE)
                    else -> null
                }
            }
        ),
        CommandSpec(
            id = "phone_key",
            title = "Phone keys and screenshot",
            detail = "Press the Back, Home, or Recent apps key, or take a screenshot. Fields: action is back, home, recents, or screenshot.",
            fields = listOf("action"),
            examples = listOf("go home", "take a screenshot"),
            fromText = { text -> keyCommand(text) },
            fromArgs = { fields ->
                when (fields["action"]?.trim()?.lowercase()) {
                    "back" -> Command.PhoneKeyAction(PhoneKey.BACK)
                    "home" -> Command.PhoneKeyAction(PhoneKey.HOME)
                    "recents", "recent apps", "app switcher" -> Command.PhoneKeyAction(PhoneKey.RECENTS)
                    "screenshot", "screen shot", "capture" -> Command.PhoneKeyAction(PhoneKey.SCREENSHOT)
                    else -> null
                }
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
