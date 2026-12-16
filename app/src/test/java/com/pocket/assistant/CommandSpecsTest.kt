package com.pocket.assistant

import com.pocket.assistant.core.Command
import com.pocket.assistant.core.CommandSpecs
import com.pocket.assistant.core.MailTarget
import com.pocket.assistant.core.PhoneKey
import com.pocket.assistant.core.ToggleKind
import com.pocket.assistant.core.VolumeAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandSpecsTest {

    @Test
    fun tableHasUniqueCommands() {
        val ids = CommandSpecs.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(
            ids.containsAll(
                listOf(
                    "call", "message", "alarm", "timer", "event", "note", "open",
                    "torch", "battery", "play", "pause", "resume", "next", "previous",
                    "stop", "email", "reply", "mail_mark", "mail_delete", "mail", "ask",
                    "notifications", "reply_message", "screen_task", "read_screen",
                    "open_tab", "open_screen", "search", "toggle", "volume", "phone_key"
                )
            )
        )
    }

    @Test
    fun idsCanBeFound() {
        assertNotNull(CommandSpecs.byId("call"))
        assertNotNull(CommandSpecs.byId("alarm"))
        assertNotNull(CommandSpecs.byId("ask"))
        assertNotNull(CommandSpecs.byId("play"))
        assertNotNull(CommandSpecs.byId("mail"))
        assertNotNull(CommandSpecs.byId("toggle"))
        assertNotNull(CommandSpecs.byId("search"))
        assertNotNull(CommandSpecs.byId("screen_task"))
        assertNotNull(CommandSpecs.byId("notifications"))
    }

    @Test
    fun modelFieldsBuildAnAlarm() {
        val spec = CommandSpecs.byId("alarm")!!
        val command = spec.fromArgs(
            mapOf("id" to "alarm", "hour" to "7", "minute" to "15")
        )
        assertEquals(Command.Alarm(7, 15), command)
    }

    @Test
    fun modelFieldsBuildAMessage() {
        val spec = CommandSpecs.byId("message")!!
        val command = spec.fromArgs(
            mapOf("id" to "message", "target" to "Ali", "text" to "I am late")
        )
        assertEquals(Command.Message("Ali", "I am late"), command)
    }

    @Test
    fun badHourIsRejected() {
        val spec = CommandSpecs.byId("alarm")!!
        assertEquals(null, spec.fromArgs(mapOf("id" to "alarm", "hour" to "77")))
    }

    @Test
    fun modelFieldsBuildMailMark() {
        val spec = CommandSpecs.byId("mail_mark")!!
        val command = spec.fromArgs(mapOf("state" to "read", "target" to "all emails"))
        assertEquals(Command.MailMark(true, MailTarget.All), command)
    }

    @Test
    fun modelFieldsBuildPlayWithApp() {
        val spec = CommandSpecs.byId("play")!!
        val command = spec.fromArgs(
            mapOf("id" to "play", "query" to "music", "app" to "YouTube")
        )
        assertEquals(Command.Play("music", app = "YouTube"), command)
        val plain = spec.fromArgs(mapOf("id" to "play", "query" to "calm music", "app" to ""))
        assertEquals(Command.Play("calm music"), plain)
    }

    @Test
    fun modelFieldsBuildEmail() {
        val spec = CommandSpecs.byId("email")!!
        val command = spec.fromArgs(
            mapOf("to" to "anna@example.com", "text" to "I am late")
        )
        assertEquals(Command.Email("anna@example.com", "I am late"), command)
    }

    @Test
    fun modelFieldsBuildNewCommands() {
        assertEquals(
            Command.Volume(VolumeAction.UP),
            CommandSpecs.byId("volume")!!.fromArgs(mapOf("action" to "up"))
        )
        assertEquals(
            Command.PhoneKeyAction(PhoneKey.SCREENSHOT),
            CommandSpecs.byId("phone_key")!!.fromArgs(mapOf("action" to "screenshot"))
        )
        assertEquals(
            Command.Toggle(ToggleKind.ROTATION, false),
            CommandSpecs.byId("toggle")!!.fromArgs(mapOf("kind" to "rotation", "on" to "false"))
        )
        assertEquals(
            Command.OpenScreen("wifi"),
            CommandSpecs.byId("open_screen")!!.fromArgs(mapOf("target" to "wifi"))
        )
        assertEquals(
            Command.Search("Maps", "coffee"),
            CommandSpecs.byId("search")!!.fromArgs(mapOf("app" to "Maps", "query" to "coffee"))
        )
        assertEquals(
            Command.ScreenTask("WhatsApp", "Send hi to Ana"),
            CommandSpecs.byId("screen_task")!!.fromArgs(
                mapOf("app" to "WhatsApp", "task" to "Send hi to Ana")
            )
        )
        assertEquals(
            Command.ScreenTask("Instagram", "Open the chat with Ana and draft a DM"),
            CommandSpecs.byId("screen_task")!!.fromArgs(
                mapOf("app" to "Instagram", "task" to "Open the chat with Ana and draft a DM")
            )
        )
        assertTrue(CommandSpecs.byId("screen_task")!!.examples.any { it.contains("Instagram") })
        assertEquals(
            Command.NotificationReply("Ana", "on my way"),
            CommandSpecs.byId("reply_message")!!.fromArgs(
                mapOf("target" to "Ana", "text" to "on my way")
            )
        )
        assertEquals(
            Command.Notifications,
            CommandSpecs.byId("notifications")!!.fromArgs(emptyMap())
        )
        assertTrue(CommandSpecs.byId("read_screen")!!.fromArgs(emptyMap()) is Command.ScreenQuestion)
        assertEquals(
            Command.OpenTab("model"),
            CommandSpecs.byId("open_tab")!!.fromArgs(mapOf("name" to "models"))
        )
    }
}
