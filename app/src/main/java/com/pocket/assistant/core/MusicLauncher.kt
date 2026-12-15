package com.pocket.assistant.core

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.KeyEvent

/**
 * Hands the music to a music app on the phone, for example Spotify.
 *
 * The app opens that app with a search, and it uses the phone media buttons
 * for play, pause, next and previous. Sound comes from the music app, so the
 * assistant does not keep the songs in memory.
 *
 * Android 11 and newer hide other apps. The check therefore tries to open the
 * app first, and it does not trust the package list alone.
 */
object MusicLauncher {

    data class MusicApp(val key: String, val label: String, val packages: List<String>)

    val APPS = listOf(
        MusicApp("spotify", "Spotify", listOf("com.spotify.music")),
        MusicApp("ytmusic", "YouTube Music", listOf("com.google.android.apps.youtube.music")),
        MusicApp(
            "device", "Phone music app",
            listOf(
                "com.google.android.music",
                "com.sec.android.app.music",
                "com.miui.player",
                "com.oppo.music",
                "com.coloros.music",
                "com.asus.music",
                "com.huawei.music",
                "com.vivo.music",
                "com.android.music",
            ),
        ),
        MusicApp("this", "This app (built-in player)", emptyList()),
    )

    fun byKey(key: String): MusicApp = APPS.firstOrNull { it.key == key } ?: APPS[0]

    /**
     * The app that plays the music. "auto" takes the first music app on the
     * phone, and the built-in player comes last.
     */
    fun resolve(context: Context, key: String): MusicApp {
        if (key != "auto" && key.isNotBlank()) {
            val chosen = APPS.firstOrNull { it.key == key }
            if (chosen != null && isInstalled(context, chosen)) return chosen
        }
        return APPS.firstOrNull { it.key != "this" && isInstalled(context, it) } ?: byKey("this")
    }

    /** True when the phone can open this music app. */
    fun isInstalled(context: Context, app: MusicApp): Boolean {
        if (app.key == "this") return true
        if (app.packages.any { packageInstalled(context, it) }) return true
        return canOpen(context, searchIntent(app, "music"))
    }

    private fun packageInstalled(context: Context, name: String): Boolean =
        try {
            context.packageManager.getPackageInfo(name, 0)
            true
        } catch (error: Exception) {
            false
        }

    private fun canOpen(context: Context, intent: Intent?): Boolean {
        if (intent == null) return false
        return try {
            context.packageManager.resolveActivity(intent, 0) != null
        } catch (error: Exception) {
            false
        }
    }

    /**
     * The app's own search link. Spotify takes "spotify:search:", YouTube
     * Music takes a normal web link that opens in the app.
     */
    private fun searchIntent(app: MusicApp, query: String): Intent? {
        val text = Uri.encode(query)
        return when (app.key) {
            "spotify" -> Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:$text"))
            "ytmusic" -> Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://music.youtube.com/search?q=$text"),
            )
            else -> null
        }
    }

    /**
     * The standard Android way to ask any music app to play a song. The app
     * starts the first result at once, the same way a voice search does.
     */
    private fun playFromSearch(query: String, title: String, artist: String): Intent {
        val intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
        intent.putExtra(SearchManager.QUERY, query)
        if (title.isNotBlank()) intent.putExtra(MediaStore.EXTRA_MEDIA_TITLE, title)
        if (artist.isNotBlank()) intent.putExtra(MediaStore.EXTRA_MEDIA_ARTIST, artist)
        return intent
    }

    private fun start(context: Context, intent: Intent): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (error: Exception) {
            false
        }
    }

    /**
     * Plays [title] by [artist] in the music app. A blank title plays music
     * the phone already knows.
     * Returns false when the app is not on the phone.
     */
    fun play(context: Context, app: MusicApp, title: String, artist: String): Boolean {
        if (app.key == "this") return false
        val query = listOf(title, artist)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .ifBlank { "music" }
        val packageName = app.packages.firstOrNull { packageInstalled(context, it) }

        // 1. The app plays the song itself, the way a voice search does.
        if (packageName != null) {
            val play = playFromSearch(query, title, artist)
            play.setPackage(packageName)
            if (start(context, play)) return true
        }

        // 2. The app's own search link, for example Spotify.
        val search = searchIntent(app, query)
        if (search != null) {
            if (packageName != null) search.setPackage(packageName)
            if (start(context, search)) return true
        }

        // 3. The system search, which any music app may answer.
        if (start(context, playFromSearch(query, title, artist))) return true

        // 4. The app itself. Then press play, in case it kept the last song.
        val launch = packageName?.let { context.packageManager.getLaunchIntentForPackage(it) }
        if (launch != null && start(context, launch)) {
            Handler(Looper.getMainLooper())
                .postDelayed({ sendKey(context, KeyEvent.KEYCODE_MEDIA_PLAY) }, 1600)
            return true
        }
        return false
    }

    /** Presses one media button on the phone, for any music app. */
    fun sendKey(context: Context, keyCode: Int) {
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        manager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        manager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }
}
