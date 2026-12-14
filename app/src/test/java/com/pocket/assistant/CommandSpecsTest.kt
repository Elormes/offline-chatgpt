package com.pocket.assistant

import com.pocket.assistant.core.Command
import com.pocket.assistant.core.CommandSpecs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class CommandSpecsTest {

    @Test
    fun tableHasTenUniqueCommands() {
        assertEquals(10, CommandSpecs.all.size)
        assertEquals(10, CommandSpecs.all.map { it.id }.toSet().size)
    }

    @Test
    fun idsCanBeFound() {
        assertNotNull(CommandSpecs.byId("call"))
        assertNotNull(CommandSpecs.byId("alarm"))
        assertNotNull(CommandSpecs.byId("ask"))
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
}
