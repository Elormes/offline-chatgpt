package com.elormes.offlinechat

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent

/**
 * Hands the music to a music app on the phone, for example Spotify.
 *
 * The app opens that app with a search, and it uses the phone media buttons
 * for play, pause, next and previous. Sound comes from the music app, so the
 * assistant does not keep the songs in memory.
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

    fun isInstalled(context: Context, app: MusicApp): Boolean {
        if (app.key == "this") return true
        return app.packages.any { packageInstalled(context, it) }
    }

    private fun packageInstalled(context: Context, name: String): Boolean =
        try {
            context.packageManager.getPackageInfo(name, 0)
            true
        } catch (error: Exception) {
            false
        }

    /**
     * Opens the music app with a search for [query].
     * Returns false when the app is not on the phone.
     */
    fun play(context: Context, app: MusicApp, query: String): Boolean {
        if (app.key == "this") return false
        val packageName = app.packages.firstOrNull { packageInstalled(context, it) } ?: return false
        val text = Uri.encode(query)

        val intent = when (app.key) {
            "spotify" -> Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:$text"))
                .setPackage(packageName)
            "ytmusic" -> Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://music.youtube.com/search?q=$text"),
            ).setPackage(packageName)
            else -> context.packageManager.getLaunchIntentForPackage(packageName)
        } ?: return false

        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            // The plain player has no search. Give it a moment, then press play.
            if (app.key == "device") {
                Handler(Looper.getMainLooper())
                    .postDelayed({ sendKey(context, KeyEvent.KEYCODE_MEDIA_PLAY) }, 1600)
            }
            true
        } catch (error: Exception) {
            false
        }
    }

    /** Presses one media button on the phone, for any music app. */
    fun sendKey(context: Context, keyCode: Int) {
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        manager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        manager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }
}
