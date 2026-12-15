package com.pocket.assistant.hidden

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max

/** One node from the hidden screen's accessibility tree. */
data class UiNode(
    val text: String,
    val desc: String,
    val className: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val clickable: Boolean,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/**
 * Finds the first song rows in a music app search result on the hidden screen.
 * The tree comes from [HiddenScreenHelper] as a flat JSON list.
 *
 * Spotify shows a "Songs" section with one row per song. This picks the rows
 * under that heading and skips buttons, filter chips, the search field and the
 * bottom navigation bar. When the heading is missing, it falls back to wide
 * clickable rows in the lower part of the screen.
 */
object SongRowPicker {
    data class Row(val left: Int, val top: Int, val right: Int, val bottom: Int, val label: String) {
        val centerX: Int get() = (left + right) / 2
        val centerY: Int get() = (top + bottom) / 2
    }

    private val smallWords = setOf(
        "play", "pause", "shuffle", "download", "downloaded", "more", "more options", "share",
        "follow", "following", "search", "clear", "cancel", "filter", "filters", "sort", "close",
        "back", "next", "previous", "see all", "show all", "upgrade", "premium", "log in",
        "sign up", "up", "home", "browse", "search", "songs", "artists", "albums", "playlists",
        "podcasts", "top result", "recent searches", "liked songs", "your library",
    )

    fun parse(array: JSONArray?): List<UiNode> {
        if (array == null) return emptyList()
        val nodes = ArrayList<UiNode>(array.length())
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val bounds = item.optJSONArray("b") ?: continue
            if (bounds.length() < 4) continue
            nodes += UiNode(
                text = item.optString("t"),
                desc = item.optString("d"),
                className = item.optString("c"),
                left = bounds.optInt(0),
                top = bounds.optInt(1),
                right = bounds.optInt(2),
                bottom = bounds.optInt(3),
                clickable = item.optBoolean("k"),
            )
        }
        return nodes
    }

    fun pick(nodes: List<UiNode>, width: Int, height: Int): List<Row> {
        if (nodes.isEmpty() || width <= 0 || height <= 0) return emptyList()
        val screen = nodes.filter {
            it.right > it.left && it.bottom > it.top &&
                it.left >= -8 && it.top >= -8 &&
                it.right <= width + 8 && it.bottom <= height + 8
        }
        if (screen.isEmpty()) return emptyList()

        // The section heading is a text node (not a clickable chip) named "Songs".
        val headingBottom = screen
            .filter {
                !it.clickable &&
                    (it.text.trim().equals("Songs", ignoreCase = true) ||
                        it.desc.trim().equals("Songs", ignoreCase = true))
            }
            .map { it.bottom }
            .maxOrNull()

        val minRowHeight = max(60, (height * 0.028).toInt())
        val maxRowHeight = (height * 0.14).toInt()
        val minRowWidth = (width * 0.60).toInt()
        val firstRowTop = headingBottom?.let { it - 4 } ?: (height * 0.28).toInt()
        val lastRowBottom = (height * 0.96).toInt()

        val candidates = screen.filter { node ->
            node.clickable &&
                node.left <= (width * 0.12).toInt() &&
                node.right >= (width * 0.60).toInt() &&
                node.width >= minRowWidth &&
                node.height in minRowHeight..maxRowHeight &&
                node.top >= firstRowTop &&
                node.bottom <= lastRowBottom
        }

        val rows = ArrayList<Row>()
        for (node in candidates.sortedWith(compareBy({ it.top }, { -it.width.toLong() * it.height }))) {
            val inside = screen.filter {
                it !== node &&
                    it.left >= node.left - 4 && it.right <= node.right + 4 &&
                    it.top >= node.top - 4 && it.bottom <= node.bottom + 4
            }
            val own = listOf(node.desc, node.text)
                .map { it.trim() }
                .filter { it.isNotEmpty() && !isSmallWord(it) }
            val labels = (own + inside.map { it.text.trim() } + inside.map { it.desc.trim() })
                .filter { it.isNotEmpty() && !isSmallWord(it) }
                .distinct()
            if (labels.isEmpty()) continue
            // A row that is only a small label is a button, not a song.
            if (own.isNotEmpty() && own.size == labels.size && own.all { isSmallWord(it) }) continue
            if (rows.any { overlaps(it, node) }) continue
            val label = labels.take(3).joinToString(" - ").take(120)
            rows += Row(node.left, node.top, node.right, node.bottom, label)
            if (rows.size >= 4) break
        }
        return rows
    }

    private fun isSmallWord(text: String): Boolean =
        text.lowercase().replace(Regex("\\s+"), " ").trim() in smallWords

    private fun overlaps(row: Row, node: UiNode): Boolean {
        val center = (node.top + node.bottom) / 2
        val otherCenter = (row.top + row.bottom) / 2
        return center in row.top..row.bottom || otherCenter in node.top..node.bottom
    }
}
