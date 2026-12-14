package com.pocket.assistant

import com.pocket.assistant.core.Command
import com.pocket.assistant.core.CommandParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandParserTest {

    @Test
    fun callCommand() {
        assertEquals(Command.Call("Amma"), CommandParser.parse("Call Amma"))
    }

    @Test
    fun messageCommand() {
        assertEquals(
            Command.Message("Ali", "I am late"),
            CommandParser.parse("message Ali saying I am late")
        )
    }

    @Test
    fun alarmCommand() {
        assertEquals(Command.Alarm(6, 30), CommandParser.parse("set an alarm for 6:30"))
    }

    @Test
    fun pmAlarm() {
        assertEquals(Command.Alarm(19, 15), CommandParser.parse("alarm 7:15 pm"))
    }

    @Test
    fun timerCommand() {
        assertEquals(Command.Timer(10), CommandParser.parse("timer 10 minutes"))
    }

    @Test
    fun noteCommand() {
        assertEquals(Command.Note("buy milk"), CommandParser.parse("note buy milk"))
    }

    @Test
    fun torchOff() {
        assertEquals(Command.Torch(false), CommandParser.parse("turn off the flashlight"))
    }

    @Test
    fun plainQuestionGoesToModel() {
        assertTrue(CommandParser.parse("what is my rent?") is Command.Ask)
    }
}
