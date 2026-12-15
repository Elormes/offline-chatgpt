package com.pocket.assistant

import com.pocket.assistant.core.NotificationDump
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationDumpTest {

    private val sample = """
        NotificationRecord(0x0a1: pkg=com.whatsapp user=UserHandle{0} id=42 tag=null importance=3)
          extras={
            android.title=Ana
            android.text=Are you coming?
          }
          postTime=1765800000000
        NotificationRecord(0x0a2: pkg=com.android.systemui user=UserHandle{0} id=1 tag=null importance=2)
          extras={
            android.title=Wireless debugging
            android.text=Connected
          }
        NotificationRecord(0x0a3: pkg=com.google.android.gm user=UserHandle{0} id=7 tag=null importance=3)
          extras={
            android.title="Bank"
            android.bigText=Your statement is ready
          }
    """.trimIndent()

    @Test
    fun readsAppsTitlesAndText() {
        val notes = NotificationDump.parse(sample)
        assertEquals(2, notes.size)
        assertEquals("com.whatsapp", notes[0].pkg)
        assertEquals("Ana", notes[0].title)
        assertEquals("Are you coming?", notes[0].text)
        assertEquals("Bank", notes[1].title)
        assertEquals("Your statement is ready", notes[1].text)
    }

    @Test
    fun readsAndroid15WrappedValues() {
        val dump = """
            NotificationRecord(0x040b437d: pkg=com.android.shell user=UserHandle{0} id=2020 tag=tag1 importance=3)
              extras={
                android.title=String (Ana)
                android.text=String (Are you coming?)
              }
        """.trimIndent()
        val notes = NotificationDump.parse(dump)
        assertEquals(1, notes.size)
        assertEquals("Ana", notes[0].title)
        assertEquals("Are you coming?", notes[0].text)
    }

    @Test
    fun skipsSystemUiAndNoise() {
        val dump = """
            NotificationRecord(0x1: pkg=com.android.systemui user=UserHandle{0} id=1)
              extras={
                android.title=Charging
                android.text=80%
              }
            NotificationRecord(0x2: pkg=android user=UserHandle{0} id=2)
              extras={
                android.title=Android
                android.text=Something
              }
        """.trimIndent()
        assertTrue(NotificationDump.parse(dump).isEmpty())
    }
}
