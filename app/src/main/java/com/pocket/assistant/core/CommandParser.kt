package com.pocket.assistant.core

/**
 * Turns one spoken or typed sentence into one Command.
 *
 * The table in [CommandSpecs] is checked in order. No model runs here, so a
 * known command is instant and the same every time. A sentence that matches
 * nothing becomes a question, and the view model may then ask Gemma to pick
 * a command from the same table.
 */
object CommandParser {

    fun parse(raw: String): Command {
        val text = raw.trim().replace(Regex("\\s+"), " ")
        if (text.isEmpty()) return Command.Ask("")
        for (spec in CommandSpecs.all) {
            val command = spec.fromText(text)
            if (command != null) return command
        }
        return Command.Ask(text)
    }
}
