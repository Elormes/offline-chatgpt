package com.pocket.assistant.hidden

import android.content.Context
import android.net.Uri
import android.os.Build
import android.view.KeyEvent
import com.pocket.assistant.core.MusicLauncher
import com.trinadhthatakula.wadb.Wadb
import com.trinadhthatakula.wadb.WadbSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** What happened when the app tried to play a song on the hidden screen. */
sealed interface HiddenPlayResult {
    /** The first song row was tapped and Spotify is playing. */
    data object Played : HiddenPlayResult

    /** The ADB bridge is not connected. */
    data object NotConnected : HiddenPlayResult

    /** Spotify is open on the main screen. It was not moved. */
    data object SpotifyOnMain : HiddenPlayResult

    /** The helper could not open the screen, read it, or tap a song row. */
    data object Failed : HiddenPlayResult
}

/**
 * The app's built-in ADB bridge and hidden screen.
 *
 * [pair] and [connect] use the phone's Wireless debugging service through the
 * small WADB library. [playSpotify] starts a shell helper from our own APK,
 * asks it to open Spotify on a hidden second screen, reads the result list,
 * taps the first song, and checks that playback started.
 */
object HiddenScreenBridge {
    const val IDENTITY = "pocket-assistant"
    const val DISPLAY_NAME = "Pocket Assistant"

    private const val HELPER_PORT = 47613
    private const val HELPER_CLASS = "com.pocket.assistant.hidden.HiddenScreenHelper"
    private const val HELPER_LOG = "/data/local/tmp/pocket_hidden.log"
    private const val SPOTIFY = "com.spotify.music"

    private const val PREFS = "hidden_screen_adb"
    private const val KEY_PORT = "connect_port"
    private const val KEY_TOKEN = "helper_token"
    private const val KEY_PAIRING_PORT = "pairing_port"

    @Volatile
    private var session: WadbSession? = null

    @Volatile
    private var sessionPort = 0

    /** Android 12 or newer is needed for Wireless debugging pairing. */
    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && Wadb.isSupported()

    fun hasIdentity(): Boolean = isSupported() && runCatching { Wadb.hasIdentity(IDENTITY) }.getOrDefault(false)

    fun connected(): Boolean = session != null

    /** The ADB port of the open session, or 0. */
    fun currentPort(): Int = if (session != null) sessionPort else 0

    fun savedPort(context: Context): Int = prefs(context).getInt(KEY_PORT, 0)

    fun savedPairingPort(context: Context): Int = prefs(context).getInt(KEY_PAIRING_PORT, 0)

    fun savePairingPort(context: Context, port: Int) {
        prefs(context).edit().putInt(KEY_PAIRING_PORT, port).apply()
    }

    /** Pairs with the six-digit code shown in Android's pairing dialog. Blocking; may throw. */
    fun pair(code: String, port: Int) {
        Wadb.pair(port, code, IDENTITY, DISPLAY_NAME, timeoutMillis = 10_000)
    }

    /** Opens a TLS shell session on loopback and checks that it is the shell user. Blocking. */
    @Synchronized
    fun connect(context: Context, port: Int) {
        val next = Wadb.connect(port, IDENTITY, timeoutMillis = 10_000)
        try {
            val result = next.shell("id -u", timeoutMillis = 8_000)
            val user = result.stdout.trim()
            if (result.exitCode != 0 || (user != "2000" && user != "0")) {
                throw IOException("ADB shell user is ${user.ifBlank { "unknown" }}")
            }
        } catch (error: Exception) {
            runCatching { next.close() }
            throw error
        }
        val old = session
        session = next
        sessionPort = port
        runCatching { old?.close() }
        prefs(context).edit().putInt(KEY_PORT, port).apply()
    }

    /** Drops the shell connection. The phone keeps the pairing. */
    @Synchronized
    fun disconnect() {
        val old = session
        session = null
        sessionPort = 0
        runCatching { old?.close() }
    }

    /** Drops the shell connection, removes our ADB key, and clears the saved ports. */
    fun forget(context: Context) {
        disconnect()
        runCatching { Wadb.forgetIdentity(IDENTITY) }
        prefs(context).edit().remove(KEY_PORT).remove(KEY_PAIRING_PORT).apply()
    }

    /**
     * Watches for the local connection port that Wireless debugging advertises.
     * Must be called on the main thread. Returns the first port found, or null.
     */
    suspend fun findConnectionPort(context: Context, timeoutMs: Long): Int? =
        withContext(Dispatchers.Main) {
            var discovery: Closeable? = null
            try {
                withTimeoutOrNull(timeoutMs) {
                    suspendCancellableCoroutine { continuation ->
                        discovery = Wadb.discoverConnectionPort(
                            context,
                            onPortChanged = { port ->
                                if (port != null && continuation.isActive) continuation.resume(port)
                            },
                            onError = { error ->
                                if (continuation.isActive) continuation.resumeWithException(error)
                            },
                        )
                    }
                }
            } catch (error: Exception) {
                null
            } finally {
                runCatching { discovery?.close() }
            }
        }

    /**
     * Plays Spotify on the hidden screen. Blocking; call it on a background thread.
     * Uses the current ADB session; it does not open a new one.
     */
    fun playSpotify(context: Context, title: String, artist: String): HiddenPlayResult {
        if (session == null) return HiddenPlayResult.NotConnected
        val query = listOf(title, artist)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .ifBlank { "music" }
        return try {
            if (!ensureHelper(context)) return HiddenPlayResult.Failed
            val open = rpc(context, JSONObject().put("c", "open"))
            if (!open.optBoolean("ok")) return HiddenPlayResult.Failed
            val displayId = open.optInt("displayId", -1)
            val width = open.optInt("width", 0)
            val height = open.optInt("height", 0)
            if (displayId <= 0 || width <= 0 || height <= 0) return HiddenPlayResult.Failed

            // Stop any song that is already playing, so the check after the tap is real.
            val wasPlaying = runCatching {
                rpc(context, JSONObject().put("c", "playing").put("package", SPOTIFY)).optBoolean("playing")
            }.getOrDefault(false)
            if (wasPlaying) {
                runCatching { MusicLauncher.sendKey(context, KeyEvent.KEYCODE_MEDIA_PAUSE) }
                Thread.sleep(700)
            }

            val uri = "spotify:search:" + Uri.encode(query)
            for (attempt in 0 until 2) {
                val launch = rpc(
                    context,
                    JSONObject()
                        .put("c", "launch")
                        .put("displayId", displayId)
                        .put("package", SPOTIFY)
                        .put("uri", uri)
                        .put("action", "android.intent.action.VIEW")
                )
                if (!launch.optBoolean("ok")) {
                    return if (launch.optString("code") == "in_use") HiddenPlayResult.SpotifyOnMain
                    else HiddenPlayResult.Failed
                }
                val rows = waitForRows(context, displayId, width, height)
                if (rows.isEmpty()) return HiddenPlayResult.Failed
                val row = rows.getOrNull(attempt) ?: break
                val tap = rpc(
                    context,
                    JSONObject()
                        .put("c", "tap")
                        .put("displayId", displayId)
                        .put("x", row.centerX)
                        .put("y", row.centerY)
                )
                if (!tap.optBoolean("ok")) continue
                if (waitForPlayback(context)) return HiddenPlayResult.Played
            }
            HiddenPlayResult.Failed
        } catch (error: Exception) {
            HiddenPlayResult.Failed
        }
    }

    /** Releases the hidden screen and stops the helper. Blocking. */
    fun closeHiddenScreen(context: Context): Boolean {
        if (session == null) return false
        return try {
            val answer = rpc(context, JSONObject().put("c", "close"), timeoutMs = 6_000)
            answer.optBoolean("ok")
        } catch (error: Exception) {
            false
        }
    }

    private fun waitForRows(
        context: Context,
        displayId: Int,
        width: Int,
        height: Int
    ): List<SongRowPicker.Row> {
        val deadline = System.currentTimeMillis() + 11_000
        while (System.currentTimeMillis() < deadline) {
            val answer = try {
                rpc(context, JSONObject().put("c", "dump").put("displayId", displayId), timeoutMs = 20_000)
            } catch (error: Exception) {
                null
            }
            if (answer != null && answer.optBoolean("ok")) {
                val nodes = SongRowPicker.parse(answer.optJSONArray("nodes"))
                val rows = SongRowPicker.pick(
                    nodes,
                    answer.optInt("width", width),
                    answer.optInt("height", height)
                )
                if (rows.isNotEmpty()) return rows
            }
            Thread.sleep(650)
        }
        return emptyList()
    }

    private fun waitForPlayback(context: Context): Boolean {
        repeat(10) {
            val playing = runCatching {
                val answer = rpc(
                    context,
                    JSONObject().put("c", "playing").put("package", SPOTIFY),
                    timeoutMs = 8_000
                )
                answer.optBoolean("ok") && answer.optBoolean("playing")
            }.getOrDefault(false)
            if (playing) return true
            Thread.sleep(500)
        }
        return false
    }

    @Synchronized
    private fun ensureHelper(context: Context): Boolean {
        if (pingHelper(context)) return true
        val token = token(context)
        // Start the helper from our own APK with the shell user's rights.
        val command = "APK=\$(/system/bin/pm path " + context.packageName + " | cut -d: -f2); " +
            "CLASSPATH=\$APK nohup /system/bin/app_process /system/bin " + HELPER_CLASS +
            " --port=" + HELPER_PORT + " --token=" + token +
            " > " + HELPER_LOG + " 2>&1 < /dev/null &"
        try {
            shell(command, timeoutMs = 10_000)
        } catch (error: Exception) {
            return false
        }
        for (index in 0 until 20) {
            Thread.sleep(350)
            if (pingHelper(context)) return true
        }
        return false
    }

    private fun pingHelper(context: Context): Boolean {
        return try {
            rpc(context, JSONObject().put("c", "ping"), timeoutMs = 1_500).optBoolean("ok")
        } catch (error: Exception) {
            false
        }
    }

    @Synchronized
    private fun shell(command: String, timeoutMs: Int = 15_000): String {
        val current = session ?: throw IOException("not connected")
        return try {
            current.shell(command, timeoutMs).stdout
        } catch (error: Exception) {
            disconnect()
            throw error
        }
    }

    private fun rpc(context: Context, request: JSONObject, timeoutMs: Int = 15_000): JSONObject {
        request.put("token", token(context))
        Socket().use { socket ->
            socket.connect(
                InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), HELPER_PORT),
                1_500
            )
            socket.soTimeout = timeoutMs
            val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            writer.write(request.toString())
            writer.newLine()
            writer.flush()
            val line = reader.readLine() ?: throw IOException("no answer from the helper")
            return JSONObject(line)
        }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun token(context: Context): String {
        val store = prefs(context)
        val saved = store.getString(KEY_TOKEN, null)
        if (!saved.isNullOrBlank() && saved.length >= 16) return saved
        val fresh = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "")
        store.edit().putString(KEY_TOKEN, fresh).apply()
        return fresh
    }
}
