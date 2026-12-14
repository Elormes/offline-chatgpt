package com.pocket.assistant

import com.pocket.assistant.core.RouterReply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RouterReplyTest {

    @Test
    fun plainJson() {
        val reply = RouterReply.parse("""{"id":"alarm","hour":"6","minute":"30"}""")
        assertEquals("alarm", reply?.get("id"))
        assertEquals("6", reply?.get("hour"))
        assertEquals("30", reply?.get("minute"))
    }

    @Test
    fun jsonWithExtraWords() {
        val reply = RouterReply.parse("Here is the command: {\"id\": \"call\", \"target\": \"Amma\"} done")
        assertEquals("call", reply?.get("id"))
        assertEquals("Amma", reply?.get("target"))
    }

    @Test
    fun noCommand() {
        val reply = RouterReply.parse("""{"id":"none"}""")
        assertEquals("none", reply?.get("id"))
    }

    @Test
    fun brokenReplyGivesNull() {
        assertNull(RouterReply.parse("I cannot do that."))
        assertNull(RouterReply.parse("{not json"))
    }
}
