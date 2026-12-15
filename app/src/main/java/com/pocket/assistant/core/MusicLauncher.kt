package com.pocket.assistant.core

import android.app.SearchManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.KeyEvent
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.session.MediaControllerCompat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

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
        MusicApp("youtube", "YouTube", listOf("com.google.android.youtube")),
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
     * Finds the music app that the user names, like "YouTube Music" or
     * "Spotify". Returns null when the words name no app in [APPS].
     */
    fun byName(name: String): MusicApp? {
        val text = name.lowercase().trim()
        if (text.isEmpty()) return null
        return when {
            text.contains("youtube music") || text.contains("you tube music") ||
                text.contains("yt music") || text.contains("ytmusic") -> byKey("ytmusic")
            text.contains("youtube") || text.contains("you tube") || text == "yt" -> byKey("youtube")
            text.contains("spotify") -> byKey("spotify")
            text.contains("samsung music") || text.contains("phone music") ||
                text.contains("device") -> byKey("device")
            text.contains("this app") || text.contains("built-in") || text.contains("built in") ||
                text.contains("pocket") || text.contains("local player") -> byKey("this")
            else -> null
        }
    }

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
     * Music takes a normal web link that opens in the app. YouTube takes
     * the Android search action, which opens its search results.
     */
    private fun searchIntent(app: MusicApp, query: String): Intent? {
        val text = Uri.encode(query)
        return when (app.key) {
            "spotify" -> Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:$text"))
            "ytmusic" -> Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://music.youtube.com/search?q=$text"),
            )
            "youtube" -> Intent(Intent.ACTION_SEARCH)
                .putExtra(SearchManager.QUERY, query)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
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

    /** What happened when the app asked a music app to play a song. */
    enum class PlayResult { PLAYED, SEARCHED, FAILED }

    /**
     * Plays [title] by [artist] in the music app. A blank title plays music
     * the phone already knows.
     *
     * [PlayResult.PLAYED] means the app started the song. [PlayResult.SEARCHED]
     * means the app only opened the search results. Spotify does that: it
     * does not let other apps start a song.
     */
    fun play(context: Context, app: MusicApp, title: String, artist: String): PlayResult {
        if (app.key == "this") return PlayResult.FAILED
        val query = listOf(title, artist)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .ifBlank { "music" }
        val packageName = app.packages.firstOrNull { packageInstalled(context, it) }

        // 1. Ask the app's media service to search and start the first song.
        //    YouTube Music plays the song this way. Spotify blocks the service.
        if (packageName != null && app.key != "spotify" && app.key != "device" && app.key != "youtube") {
            if (playWithBrowser(context, packageName, query)) return PlayResult.PLAYED
        }

        // 2. The standard Android search. Some music apps play from it.
        if (packageName != null) {
            val play = playFromSearch(query, title, artist)
            play.setPackage(packageName)
            if (start(context, play)) {
                return if (app.key == "device") PlayResult.PLAYED else PlayResult.SEARCHED
            }
        }

        // 3. The app's own search link, for example Spotify.
        val search = searchIntent(app, query)
        if (search != null) {
            if (packageName != null) search.setPackage(packageName)
            if (start(context, search)) return PlayResult.SEARCHED
        }

        // 4. The system search, which any music app may answer.
        if (start(context, playFromSearch(query, title, artist))) return PlayResult.SEARCHED

        // 5. The app itself. Then press play, in case it kept the last song.
        val launch = packageName?.let { context.packageManager.getLaunchIntentForPackage(it) }
        if (launch != null && start(context, launch)) {
            Handler(Looper.getMainLooper())
                .postDelayed({ sendKey(context, KeyEvent.KEYCODE_MEDIA_PLAY) }, 1600)
            return PlayResult.SEARCHED
        }
        return PlayResult.FAILED
    }

    /**
     * Connects to the app's media browser service, searches for [query], and
     * starts the first playable result. This is the path Android Auto uses.
     * Returns true only when the service took the search and play request.
     */
    private fun playWithBrowser(context: Context, packageName: String, query: String): Boolean {
        if (Build.VERSION.SDK_INT < 26) return false
        val services = try {
            context.packageManager.queryIntentServices(
                Intent("android.media.browse.MediaBrowserService").setPackage(packageName),
                0
            )
        } catch (error: Exception) {
            return false
        }
        for (service in services) {
            val name = service.serviceInfo?.name ?: continue
            if (tryBrowser(context, packageName, name, query)) return true
        }
        return false
    }

    private fun tryBrowser(
        context: Context,
        packageName: String,
        serviceName: String,
        query: String
    ): Boolean {
        val done = CountDownLatch(1)
        val played = AtomicBoolean(false)
        val main = Handler(Looper.getMainLooper())
        var browser: MediaBrowserCompat? = null
        main.post {
            try {
                lateinit var created: MediaBrowserCompat
                created = MediaBrowserCompat(
                    context,
                    ComponentName(packageName, serviceName),
                    object : MediaBrowserCompat.ConnectionCallback() {
                        override fun onConnected() {
                            try {
                                created.search(
                                    query,
                                    null,
                                    object : MediaBrowserCompat.SearchCallback() {
                                        override fun onSearchResult(
                                            searchQuery: String,
                                            extras: Bundle?,
                                            items: List<MediaBrowserCompat.MediaItem>
                                        ) {
                                            val item = items.firstOrNull {
                                                it.isPlayable && !it.mediaId.isNullOrBlank()
                                            } ?: items.firstOrNull { !it.mediaId.isNullOrBlank() }
                                            if (item != null) {
                                                val controller = MediaControllerCompat(context, created.sessionToken)
                                                controller.transportControls.playFromMediaId(item.mediaId, null)
                                                played.set(true)
                                            }
                                            done.countDown()
                                        }
                                    }
                                )
                            } catch (error: Exception) {
                                done.countDown()
                            }
                        }

                        override fun onConnectionFailed() {
                            done.countDown()
                        }

                        override fun onConnectionSuspended() {
                            done.countDown()
                        }
                    },
                    null
                )
                browser = created
                created.connect()
            } catch (error: Exception) {
                done.countDown()
            }
        }
        done.await(5, TimeUnit.SECONDS)
        main.postDelayed({ runCatching { browser?.disconnect() } }, 600)
        return played.get()
    }

    /** Presses one media button on the phone, for any music app. */
    fun sendKey(context: Context, keyCode: Int) {
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        manager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        manager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }
}
