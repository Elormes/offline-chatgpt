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

    @Test
    fun musicCommands() {
        assertEquals(Command.Play("calm music"), CommandParser.parse("play calm music"))
        assertEquals(Command.MusicPause, CommandParser.parse("pause music"))
        assertEquals(Command.MusicNext, CommandParser.parse("next song"))
        assertEquals(Command.MusicStop, CommandParser.parse("stop music"))
    }

    @Test
    fun playWithNamedApp() {
        assertEquals(
            Command.Play("Halloween music", app = "YouTube"),
            CommandParser.parse("play Halloween music from YouTube")
        )
        assertEquals(
            Command.Play("music", app = "Spotify"),
            CommandParser.parse("play music on Spotify")
        )
        assertEquals(
            Command.Play("Thriller", app = "YouTube Music"),
            CommandParser.parse("play Thriller on YouTube Music")
        )
        assertEquals(Command.Play("calm music"), CommandParser.parse("play the calm music"))
    }

    @Test
    fun playDoesNotTakeATimer() {
        assertTrue(CommandParser.parse("start a timer for 5 minutes") !is Command.Play)
    }

    @Test
    fun mailCommands() {
        assertTrue(CommandParser.parse("check my email") is Command.Mail)
        assertEquals(Command.Mail(true), CommandParser.parse("show unread emails"))
        assertEquals(
            Command.MailMark(true, com.pocket.assistant.core.MailTarget.All),
            CommandParser.parse("mark all emails as read")
        )
        assertEquals(
            Command.MailDelete(com.pocket.assistant.core.MailTarget.Latest),
            CommandParser.parse("delete the latest email")
        )
    }

    @Test
    fun emailCommands() {
        assertEquals(
            Command.Email("anna@example.com", "I am late"),
            CommandParser.parse("email anna@example.com saying I am late")
        )
        assertEquals(
            Command.Reply("I will come at 5"),
            CommandParser.parse("reply saying I will come at 5")
        )
    }
}
