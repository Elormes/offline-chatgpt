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

    private fun number(fields: Map<String, String>, key: String, max: Int): Int? {
        val digits = fields[key]?.filter { it.isDigit() } ?: return null
        val value = digits.toIntOrNull() ?: return null
        return if (value in 0..max) value else null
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
