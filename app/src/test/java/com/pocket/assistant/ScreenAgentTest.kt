package com.pocket.assistant

import com.pocket.assistant.core.ScreenAction
import com.pocket.assistant.core.ScreenAgent
import com.pocket.assistant.core.ScreenText
import com.pocket.assistant.hidden.UiNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenAgentTest {

    private val width = 1080
    private val height = 2340

    private fun node(
        text: String = "",
        desc: String = "",
        left: Int = 0,
        top: Int = 0,
        right: Int = 500,
        bottom: Int = 100,
        clickable: Boolean = false
    ) = UiNode(text, desc, "android.widget.TextView", left, top, right, bottom, clickable)

    @Test
    fun buildsLabeledElementsWithCenters() {
        val elements = ScreenAgent.elements(
            listOf(
                node("Search", desc = "Search", left = 0, top = 100, right = 200, bottom = 200, clickable = true),
                node("Liked Songs", left = 0, top = 400, right = 600, bottom = 520, clickable = true),
                node("", desc = ""),
            ),
            width,
            height
        )
        assertEquals(2, elements.size)
        assertEquals("Search", elements[0].label)
        assertEquals(100, elements[0].x)
        assertEquals(150, elements[0].y)
        assertEquals("Liked Songs", elements[1].label)
        assertTrue(elements[1].clickable)
    }

    @Test
    fun readsTapByIdAndByLabel() {
        val elements = ScreenAgent.elements(
            listOf(
                node("Search", left = 0, top = 100, right = 200, bottom = 200, clickable = true),
                node("Liked Songs", left = 0, top = 400, right = 600, bottom = 520, clickable = true),
            ),
            width,
            height
        )
        val byId = ScreenAgent.action(mapOf("action" to "tap", "id" to "1"), elements)
        assertEquals(ScreenAction.Tap(300, 460), byId)
        val byText = ScreenAgent.action(mapOf("action" to "tap", "text" to "Liked"), elements)
        assertEquals(ScreenAction.Tap(300, 460), byText)
    }

    @Test
    fun readsTypeKeyAndDone() {
        val elements = emptyList<com.pocket.assistant.core.ScreenElement>()
        assertEquals(
            ScreenAction.Type("hello"),
            ScreenAgent.action(mapOf("action" to "type", "text" to "hello"), elements)
        )
        assertEquals(
            ScreenAction.Key("back"),
            ScreenAgent.action(mapOf("action" to "key", "name" to "back"), elements)
        )
        assertEquals(
            ScreenAction.Key("enter"),
            ScreenAgent.action(mapOf("action" to "key", "name" to "return"), elements)
        )
        assertEquals(
            ScreenAction.Done("Playing."),
            ScreenAgent.action(mapOf("action" to "done", "say" to "Playing."), elements)
        )
        assertEquals(
            ScreenAction.Invalid,
            ScreenAgent.action(mapOf("action" to "dance"), elements)
        )
    }

    @Test
    fun promptListsElementsAndTask() {
        val elements = ScreenAgent.elements(
            listOf(node("Shuffle", desc = "Shuffle", left = 0, top = 100, right = 200, bottom = 200, clickable = true)),
            width,
            height
        )
        val prompt = ScreenAgent.prompt("Spotify", "Play Liked Songs on shuffle", 2, 8, elements, "tapped an element")
        assertTrue(prompt.contains("Spotify"))
        assertTrue(prompt.contains("Play Liked Songs on shuffle"))
        assertTrue(prompt.contains("0: Shuffle [tap]"))
        assertTrue(prompt.contains("JSON"))
    }

    @Test
    fun screenTextJoinsUniqueVisibleWords() {
        val text = ScreenText.from(
            listOf(
                node("Inbox"),
                node("HELLO"),
                node("hello"),
                node(""),
                node("", desc = "Open menu"),
            )
        )
        assertEquals("Inbox\nHELLO\nOpen menu", text)
    }
}
