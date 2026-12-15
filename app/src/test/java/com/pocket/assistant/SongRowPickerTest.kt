package com.pocket.assistant

import com.pocket.assistant.hidden.SongRowPicker
import com.pocket.assistant.hidden.UiNode
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongRowPickerTest {
    private val width = 1080
    private val height = 2340

    private fun node(
        text: String = "",
        desc: String = "",
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        clickable: Boolean = false
    ) = UiNode(text, desc, "android.widget.TextView", left, top, right, bottom, clickable)

    private fun spotifyTree(header: Boolean = true): List<UiNode> = buildList {
        // Search field at the top.
        add(node("thriller", left = 60, top = 170, right = 1020, bottom = 320, clickable = true))
        // Filter chips. The "Songs" chip is clickable, so it is not the section heading.
        add(node("Songs", left = 40, top = 360, right = 210, bottom = 450, clickable = true))
        add(node("Artists", left = 230, top = 360, right = 420, bottom = 450, clickable = true))
        // Top result card.
        add(node("Top result", left = 60, top = 520, right = 1020, bottom = 900, clickable = true))
        add(node("Thriller", left = 90, top = 640, right = 500, bottom = 700))
        if (header) add(node("Songs", left = 60, top = 960, right = 240, bottom = 1010))
        // First song row.
        add(node(left = 0, top = 1040, right = 1080, bottom = 1200, clickable = true))
        add(node("Thriller", left = 60, top = 1056, right = 520, bottom = 1110))
        add(node("Michael Jackson", left = 60, top = 1116, right = 420, bottom = 1160))
        add(node("Play", desc = "Play", left = 940, top = 1060, right = 1030, bottom = 1180, clickable = true))
        // Second song row.
        add(node(left = 0, top = 1210, right = 1080, bottom = 1370, clickable = true))
        add(node("Billie Jean", left = 60, top = 1226, right = 480, bottom = 1280))
        add(node("Michael Jackson", left = 60, top = 1286, right = 420, bottom = 1330))
        // Bottom navigation bar.
        add(node("Home", left = 40, top = 2200, right = 140, bottom = 2300, clickable = true))
        add(node("Search", left = 250, top = 2200, right = 380, bottom = 2300, clickable = true))
    }

    @Test
    fun picksFirstSongRowUnderSongsHeading() {
        val rows = SongRowPicker.pick(spotifyTree(), width, height)
        assertTrue(rows.isNotEmpty())
        assertTrue(rows[0].label.contains("Thriller"))
        assertTrue(rows[0].label.contains("Michael Jackson"))
        assertFalse(rows[0].label.contains("Play"))
        assertEquals(540, rows[0].centerX)
        assertEquals(1120, rows[0].centerY)
        assertTrue(rows.size >= 2)
        assertTrue(rows[1].label.contains("Billie Jean"))
    }

    @Test
    fun skipsHeadingSearchFieldChipsAndNav() {
        val rows = SongRowPicker.pick(spotifyTree(), width, height)
        assertTrue(rows.none { it.top < 1000 })
        assertTrue(rows.none { it.centerY > 2200 })
        assertTrue(rows.none { it.label.equals("Songs", ignoreCase = true) })
    }

    @Test
    fun worksWithoutSongsHeading() {
        val rows = SongRowPicker.pick(spotifyTree(header = false), width, height)
        assertTrue(rows.isNotEmpty())
        assertTrue(rows.any { it.label.contains("Thriller") || it.label.contains("Billie Jean") })
    }

    @Test
    fun readsTheHelperJson() {
        val array = JSONArray()
        array.put(JSONObject().put("t", "Songs").put("b", JSONArray().put(60).put(960).put(240).put(1010)))
        array.put(
            JSONObject().put("b", JSONArray().put(0).put(1040).put(1080).put(1200)).put("k", true)
        )
        array.put(JSONObject().put("t", "Thriller").put("b", JSONArray().put(60).put(1056).put(520).put(1110)))
        array.put(JSONObject().put("t", "Michael Jackson").put("b", JSONArray().put(60).put(1116).put(420).put(1160)))
        val nodes = SongRowPicker.parse(array)
        assertEquals(4, nodes.size)
        val rows = SongRowPicker.pick(nodes, width, height)
        assertEquals(1, rows.size)
        assertTrue(rows[0].label.contains("Thriller"))
    }
}
