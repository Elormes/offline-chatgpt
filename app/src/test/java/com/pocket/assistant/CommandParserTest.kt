package com.pocket.assistant

import com.pocket.assistant.core.Command
import com.pocket.assistant.core.CommandParser
import com.pocket.assistant.core.PhoneKey
import com.pocket.assistant.core.ToggleKind
import com.pocket.assistant.core.VolumeAction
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

    @Test
    fun volumeCommands() {
        assertEquals(Command.Volume(VolumeAction.UP), CommandParser.parse("volume up"))
        assertEquals(Command.Volume(VolumeAction.UP), CommandParser.parse("turn up the volume"))
        assertEquals(Command.Volume(VolumeAction.DOWN), CommandParser.parse("volume down"))
        assertEquals(Command.Volume(VolumeAction.MUTE), CommandParser.parse("mute"))
        assertEquals(Command.Volume(VolumeAction.UNMUTE), CommandParser.parse("unmute"))
    }

    @Test
    fun phoneKeyCommands() {
        assertEquals(Command.PhoneKeyAction(PhoneKey.BACK), CommandParser.parse("go back"))
        assertEquals(Command.PhoneKeyAction(PhoneKey.HOME), CommandParser.parse("go home"))
        assertEquals(Command.PhoneKeyAction(PhoneKey.RECENTS), CommandParser.parse("recent apps"))
        assertEquals(Command.PhoneKeyAction(PhoneKey.SCREENSHOT), CommandParser.parse("take a screenshot"))
        assertEquals(Command.MusicPrevious, CommandParser.parse("previous song"))
    }

    @Test
    fun toggleCommands() {
        assertEquals(Command.Toggle(ToggleKind.WIFI, true), CommandParser.parse("turn on Wi-Fi"))
        assertEquals(Command.Toggle(ToggleKind.BLUETOOTH, false), CommandParser.parse("turn off Bluetooth"))
        assertEquals(Command.Toggle(ToggleKind.AIRPLANE, true), CommandParser.parse("turn on airplane mode"))
        assertEquals(Command.Toggle(ToggleKind.DND, true), CommandParser.parse("turn on do not disturb"))
        assertEquals(Command.Toggle(ToggleKind.ROTATION, false), CommandParser.parse("lock rotation"))
        assertEquals(Command.Toggle(ToggleKind.ROTATION, true), CommandParser.parse("unlock rotation"))
        assertEquals(Command.Torch(true), CommandParser.parse("turn on the flashlight"))
    }

    @Test
    fun openScreenAndTabCommands() {
        assertEquals(Command.OpenScreen("alarms"), CommandParser.parse("open alarms"))
        assertEquals(Command.OpenScreen("wifi"), CommandParser.parse("open Wi-Fi settings"))
        assertEquals(Command.OpenScreen("bluetooth"), CommandParser.parse("open bluetooth settings"))
        assertEquals(Command.OpenTab("notes"), CommandParser.parse("new note"))
        assertEquals(Command.OpenTab("notes"), CommandParser.parse("open the notes tab"))
    }

    @Test
    fun searchCommands() {
        assertEquals(Command.Search("Spotify", "Thriller"), CommandParser.parse("search Spotify for Thriller"))
        assertEquals(Command.Search("Maps", "coffee shops"), CommandParser.parse("find coffee shops on Maps"))
        assertEquals(Command.Search("contacts", "Ana"), CommandParser.parse("search contacts for Ana"))
        assertTrue(CommandParser.parse("play Thriller on Spotify") is Command.Play)
    }

    @Test
    fun notificationCommands() {
        assertEquals(Command.Notifications, CommandParser.parse("read my notifications"))
        assertEquals(Command.Notifications, CommandParser.parse("check my messages"))
        assertEquals(
            Command.NotificationReply("Ana", "on my way"),
            CommandParser.parse("reply to Ana: on my way")
        )
        assertEquals(Command.Reply("I will come at 5"), CommandParser.parse("reply saying I will come at 5"))
    }

    @Test
    fun screenCommands() {
        assertTrue(CommandParser.parse("what is on my screen?") is Command.ScreenQuestion)
        assertTrue(CommandParser.parse("summarize this page") is Command.ScreenQuestion)
        assertEquals(
            Command.ScreenTask("", "Open Liked Songs and start shuffle play."),
            CommandParser.parse("play my liked songs on shuffle")
        )
        assertEquals(
            Command.ScreenTask("WhatsApp", "Send the message \"hello\" to Ana."),
            CommandParser.parse("send a WhatsApp to Ana saying hello")
        )
    }

    @Test
    fun genericAppConversationMessageRoutesToHiddenScreen() {
        assertEquals(
            Command.ScreenTask(
                "Instagram",
                "Find the conversation with oh🤔 and send the message Hey, how are you?."
            ),
            CommandParser.parse(
                """Open Instagram, find a conversation with "oh🤔", and send them "Hey, how are you?""""
            )
        )
    }

    @Test
    fun naturalLanguageInstagramMessage() {
        assertEquals(
            Command.ScreenTask(
                "Instagram",
                "Find the conversation with oh🤔 and send the message: Hey, how are you?"
            ),
            CommandParser.parse("""open Instagram and text oh🤔: "Hey, how are you?"""")
        )
    }

    @Test
    fun naturalLanguageConversationSession() {
        assertEquals(
            Command.StartConversation("Instagram", "oh🤔"),
            CommandParser.parse("""have a conversation with "oh🤔" on Instagram""")
        )
    }

    @Test
    fun messageWithColonAndReplyTo() {
        assertEquals(Command.Message("Ana", "I am late"), CommandParser.parse("message Ana: I am late"))
        assertEquals(Command.Message("Ana", "I am late"), CommandParser.parse("send a message to Ana saying I am late"))
        assertEquals(Command.Message("Ali", ""), CommandParser.parse("message Ali"))
    }
}
