package com.pocket.assistant.core

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract

/** What is on the screen, in plain text for the model. Pure Kotlin. */
object ScreenText {
    /** Joins the visible words once each, in screen order, up to [limit] characters. */
    fun from(nodes: List<com.pocket.assistant.hidden.UiNode>, limit: Int = 3000): String {
        val out = StringBuilder()
        val seen = HashSet<String>()
        for (node in nodes) {
            for (raw in listOf(node.text, node.desc)) {
                val line = raw.replace(Regex("\\s+"), " ").trim()
                if (line.isEmpty()) continue
                val key = line.lowercase()
                if (!seen.add(key)) continue
                if (out.isNotEmpty()) out.append('\n')
                out.append(line)
                if (out.length >= limit) return out.toString().take(limit)
            }
        }
        return out.toString()
    }
}

/**
 * Finds apps for search and hidden-screen tasks, and builds each app's search
 * link. Works for Spotify, YouTube Music, YouTube, Maps, Play Store and
 * Contacts.
 */
object AppSearch {
    data class Target(val key: String, val label: String, val packages: List<String>)

    val TARGETS = listOf(
        Target("spotify", "Spotify", listOf("com.spotify.music")),
        Target(
            "ytmusic", "YouTube Music",
            listOf("com.google.android.apps.youtube.music")
        ),
        Target("youtube", "YouTube", listOf("com.google.android.youtube")),
        Target("maps", "Maps", listOf("com.google.android.apps.maps")),
        Target("playstore", "Play Store", listOf("com.android.vending")),
        Target(
            "contacts", "Contacts",
            listOf(
                "com.samsung.android.app.contacts", "com.google.android.contacts",
                "com.android.contacts"
            )
        ),
    )

    fun byName(name: String): Target? {
        val text = name.lowercase().trim()
        if (text.isEmpty()) return null
        return when {
            text.contains("youtube music") || text.contains("you tube music") ||
                text.contains("yt music") || text.contains("ytmusic") -> byKey("ytmusic")
            text.contains("youtube") || text.contains("you tube") || text == "yt" -> byKey("youtube")
            text.contains("spotify") -> byKey("spotify")
            text.contains("map") || text.contains("google maps") -> byKey("maps")
            text.contains("play store") || text.contains("playstore") ||
                text.contains("google play") || text == "play" -> byKey("playstore")
            text.contains("contact") -> byKey("contacts")
            else -> null
        }
    }

    fun byKey(key: String): Target = TARGETS.firstOrNull { it.key == key } ?: TARGETS[0]

    fun packageInstalled(context: Context, name: String): Boolean =
        try {
            context.packageManager.getPackageInfo(name, 0)
            true
        } catch (error: Exception) {
            false
        }

    fun installedPackage(context: Context, target: Target): String? =
        target.packages.firstOrNull { packageInstalled(context, it) }

    /** The intent parts that open the app's search for [query]. */
    fun intentParts(target: Target, query: String): Triple<String, String, Map<String, String>>? {
        val text = Uri.encode(query)
        return when (target.key) {
            "spotify" -> Triple(
                Intent.ACTION_VIEW, "spotify:search:$text", emptyMap()
            )
            "ytmusic" -> Triple(
                Intent.ACTION_VIEW, "https://music.youtube.com/search?q=$text", emptyMap()
            )
            "youtube" -> Triple(
                Intent.ACTION_SEARCH, "", mapOf(SearchManager.QUERY to query)
            )
            "maps" -> Triple(
                Intent.ACTION_VIEW, "geo:0,0?q=$text", emptyMap()
            )
            "playstore" -> Triple(
                Intent.ACTION_VIEW, "market://search?q=$text", emptyMap()
            )
            "contacts" -> Triple(
                Intent.ACTION_VIEW,
                ContactsContract.Contacts.CONTENT_FILTER_URI.buildUpon().appendPath(query).build().toString(),
                emptyMap()
            )
            else -> null
        }
    }

    /** Opens the app's search on the phone screen. */
    fun openVisible(context: Context, target: Target, packageName: String, query: String): Boolean {
        val (action, uri, extras) = intentParts(target, query) ?: return false
        val base = Intent(action)
        if (uri.isNotBlank()) base.data = Uri.parse(uri)
        for ((key, value) in extras) base.putExtra(key, value)
        base.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val withPackage = Intent(base).setPackage(packageName)
        return try {
            context.startActivity(withPackage)
            true
        } catch (error: Exception) {
            try {
                context.startActivity(base)
                true
            } catch (error2: Exception) {
                false
            }
        }
    }
}
