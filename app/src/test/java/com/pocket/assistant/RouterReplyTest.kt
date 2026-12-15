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

    @Test
    fun confidenceNumbers() {
        assertEquals(0.9, RouterReply.confidence(mapOf("confidence" to "0.9")), 0.001)
        assertEquals(0.8, RouterReply.confidence(mapOf("confidence" to "80")), 0.001)
        assertEquals(0.2, RouterReply.confidence(mapOf("confidence" to "20%")), 0.001)
        assertEquals(1.0, RouterReply.confidence(mapOf("confidence" to "1")), 0.001)
    }

    @Test
    fun confidenceWords() {
        assertEquals(0.85, RouterReply.confidence(mapOf("confidence" to "high")), 0.001)
        assertEquals(0.2, RouterReply.confidence(mapOf("confidence" to "low")), 0.001)
        assertEquals(0.2, RouterReply.confidence(mapOf("confidence" to "unsure")), 0.001)
    }

    @Test
    fun missingConfidenceIsMedium() {
        assertEquals(RouterReply.DEFAULT_CONFIDENCE, RouterReply.confidence(emptyMap()), 0.001)
        assertEquals(RouterReply.DEFAULT_CONFIDENCE, RouterReply.confidence(mapOf("confidence" to "?")), 0.001)
    }
}
