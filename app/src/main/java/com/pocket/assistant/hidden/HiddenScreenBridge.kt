package com.pocket.assistant.hidden

import android.content.Context
import android.net.Uri
import android.os.Build
import android.view.KeyEvent
import com.pocket.assistant.core.MusicLauncher
import com.pocket.assistant.core.PhoneKey
import com.pocket.assistant.core.ToggleKind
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

/** What happened when the app tried to play a song or open a result on the hidden screen. */
sealed interface HiddenPlayResult {
    /** The first result was tapped and the app is playing. */
    data object Played : HiddenPlayResult

    /** The ADB bridge is not connected. */
    data object NotConnected : HiddenPlayResult

    /** The app is open on the main screen. It was not moved. */
    data object AppOnMain : HiddenPlayResult

    /** The helper could not open the screen, read it, or tap a result. */
    data object Failed : HiddenPlayResult
}

/** One notification read by the shell helper. */
data class DeviceNotification(
    val app: String,
    val pkg: String,
    val title: String,
    val text: String,
    val time: Long
)

/** The hidden screen that the helper opened. */
data class HiddenDisplay(val id: Int, val width: Int, val height: Int)

/** A hidden-screen open attempt with a diagnostic that can be shown to the user. */
data class HiddenOpenResult(val display: HiddenDisplay?, val error: String?)

/** What happened when the helper tried to open an app on the hidden screen. */
enum class LaunchOutcome { OK, IN_USE, FAILED }

data class HiddenLaunchResult(val outcome: LaunchOutcome, val detail: String? = null)

/**
 * The app's built-in ADB bridge and hidden screen.
 *
 * [pair] and [connect] use the phone's Wireless debugging service through the
 * small WADB library. The helper runs as the shell user and listens on the
 * loopback only. It opens a hidden second screen, reads and taps apps there,
 * types text, and runs other shell actions like switches, keys, screenshots
 * and reading the main screen.
 */
object HiddenScreenBridge {
    const val IDENTITY = "pocket-assistant"
    const val DISPLAY_NAME = "Pocket Assistant"

    private const val HELPER_PORT = 47613
    private const val HELPER_CLASS = "com.pocket.assistant.hidden.HiddenScreenHelper"
    private const val HELPER_LOG = "/data/local/tmp/pocket_hidden.log"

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

    // ---------- hidden screen: apps, rows, typing ----------

    /** Backwards-compatible nullable API for existing hidden-screen features. */
    fun openHidden(context: Context): HiddenDisplay? = openHiddenDetailed(context).display

    /** Opens the hidden screen and preserves the reason when Android/helper startup fails. */
    fun openHiddenDetailed(context: Context): HiddenOpenResult {
        if (session == null) {
            return HiddenOpenResult(null, "The built-in ADB bridge is disconnected. Pair and connect it in AI-HUB Settings.")
        }
        return try {
            if (!ensureHelper(context)) {
                val log = runCatching { shell("tail -n 12 $HELPER_LOG", timeoutMs = 4_000) }
                    .getOrDefault("")
                    .trim()
                    .takeLast(900)
                val detail = helperStartError.ifBlank { if (log.isBlank()) "No helper startup log was available." else log }
                return HiddenOpenResult(null, "The hidden-screen helper could not start. $detail")
            }
            val answer = rpc(context, JSONObject().put("c", "open"))
            if (!answer.optBoolean("ok")) {
                val code = answer.optString("code", "unknown")
                val detail = answer.optString("detail").takeIf { it.isNotBlank() }
                return HiddenOpenResult(null, "Android could not create the hidden display ($code). ${detail ?: "Check device support and available display resources."}")
            }
            val id = answer.optInt("displayId", -1)
            val width = answer.optInt("width", 0)
            val height = answer.optInt("height", 0)
            if (id <= 0 || width <= 0 || height <= 0) {
                HiddenOpenResult(null, "The helper returned an invalid hidden-display configuration (id=$id, ${width}x$height).")
            } else {
                HiddenOpenResult(HiddenDisplay(id, width, height), null)
            }
        } catch (error: Exception) {
            HiddenOpenResult(null, "Hidden-screen bridge error: ${error.javaClass.simpleName}: ${error.message ?: "no details"}")
        }
    }

    /** Opens an app or link on the hidden screen. Blocking. */
    fun launchHidden(
        context: Context,
        display: HiddenDisplay,
        packageName: String,
        action: String,
        uri: String = "",
        extras: Map<String, String> = emptyMap()
    ): LaunchOutcome = launchHiddenDetailed(context, display, packageName, action, uri, extras).outcome

    /** Detailed launch result used by interactive tasks so Android's rejection is visible. */
    fun launchHiddenDetailed(
        context: Context,
        display: HiddenDisplay,
        packageName: String,
        action: String,
        uri: String = "",
        extras: Map<String, String> = emptyMap()
    ): HiddenLaunchResult {
        if (session == null) return HiddenLaunchResult(LaunchOutcome.FAILED, "The built-in ADB bridge is disconnected.")
        val request = JSONObject()
            .put("c", "launch")
            .put("displayId", display.id)
            .put("package", packageName)
            .put("uri", uri)
            .put("action", action)
        if (extras.isNotEmpty()) {
            val extraJson = JSONObject()
            for ((key, value) in extras) extraJson.put(key, value)
            request.put("extras", extraJson)
        }
        val answer = try {
            rpc(context, request)
        } catch (error: Exception) {
            return HiddenLaunchResult(LaunchOutcome.FAILED, "Hidden-screen launch request failed: ${error.javaClass.simpleName}: ${error.message ?: "no details"}")
        }
        return when {
            answer.optBoolean("ok") -> HiddenLaunchResult(LaunchOutcome.OK)
            answer.optString("code") == "in_use" -> HiddenLaunchResult(LaunchOutcome.IN_USE)
            else -> HiddenLaunchResult(
                LaunchOutcome.FAILED,
                answer.optString("detail").takeIf { it.isNotBlank() }
                    ?: "Android rejected the app launch (${answer.optString("code", "unknown")})."
            )
        }
    }

    /** Reads the view tree of the hidden screen. Blocking. */
    fun dumpHidden(context: Context, display: HiddenDisplay): List<UiNode>? {
        if (session == null) return null
        return try {
            val answer = rpc(
                context,
                JSONObject().put("c", "dump").put("displayId", display.id),
                timeoutMs = 20_000
            )
            if (!answer.optBoolean("ok")) null else SongRowPicker.parse(answer.optJSONArray("nodes"))
        } catch (error: Exception) {
            null
        }
    }

    /** Taps a point on the hidden screen. Blocking. */
    fun tapHidden(context: Context, display: HiddenDisplay, x: Int, y: Int): Boolean {
        if (session == null) return false
        return try {
            rpc(
                context,
                JSONObject().put("c", "tap").put("displayId", display.id).put("x", x).put("y", y)
            ).optBoolean("ok")
        } catch (error: Exception) {
            false
        }
    }

    /** Types text in the focused field of the hidden screen. Blocking. */
    fun typeHidden(context: Context, display: HiddenDisplay, text: String): Boolean {
        if (session == null) return false
        return try {
            rpc(
                context,
                JSONObject().put("c", "type").put("displayId", display.id).put("text", text),
                timeoutMs = 18_000
            ).optBoolean("ok")
        } catch (error: Exception) {
            false
        }
    }

    /** Presses a key on the hidden screen. Blocking. */
    fun keyHidden(context: Context, display: HiddenDisplay, name: String): Boolean {
        if (session == null) return false
        return try {
            rpc(
                context,
                JSONObject().put("c", "key").put("displayId", display.id).put("name", name)
            ).optBoolean("ok")
        } catch (error: Exception) {
            false
        }
    }

    /** True when [packageName] reports an active playback on the phone. Blocking. */
    fun isPlaying(context: Context, packageName: String): Boolean {
        if (session == null) return false
        return try {
            val answer = rpc(
                context,
                JSONObject().put("c", "playing").put("package", packageName),
                timeoutMs = 8_000
            )
            answer.optBoolean("ok") && answer.optBoolean("playing")
        } catch (error: Exception) {
            false
        }
    }

    /**
     * Plays a song in a music app on the hidden screen: opens the app's search,
     * taps the first result, and checks that playback started. Blocking.
     */
    fun playMusicHidden(
        context: Context,
        app: MusicLauncher.MusicApp,
        packageName: String,
        title: String,
        artist: String
    ): HiddenPlayResult {
        if (session == null) return HiddenPlayResult.NotConnected
        val query = listOf(title, artist)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .ifBlank { "music" }
        val parts = when (app.key) {
            "spotify" -> Triple(
                "android.intent.action.VIEW", "spotify:search:" + Uri.encode(query), emptyMap()
            )
            "ytmusic" -> Triple(
                "android.intent.action.VIEW",
                "https://music.youtube.com/search?q=" + Uri.encode(query), emptyMap()
            )
            "youtube" -> Triple(
                "android.intent.action.SEARCH", "", mapOf("query" to query)
            )
            else -> return HiddenPlayResult.Failed
        }
        return try {
            val display = openHidden(context) ?: return HiddenPlayResult.Failed
            // Stop any song that is already playing, so the check after the tap is real.
            if (isPlaying(context, packageName)) {
                runCatching { MusicLauncher.sendKey(context, KeyEvent.KEYCODE_MEDIA_PAUSE) }
                Thread.sleep(700)
            }
            for (attempt in 0 until 2) {
                val outcome = launchHidden(context, display, packageName, parts.first, parts.second, parts.third)
                if (outcome == LaunchOutcome.IN_USE) return HiddenPlayResult.AppOnMain
                if (outcome != LaunchOutcome.OK) return HiddenPlayResult.Failed
                val rows = waitForRows(context, display)
                if (rows.isEmpty()) return HiddenPlayResult.Failed
                val row = rows.getOrNull(attempt) ?: break
                if (!tapHidden(context, display, row.centerX, row.centerY)) continue
                if (waitForPlayback(context, packageName)) return HiddenPlayResult.Played
            }
            HiddenPlayResult.Failed
        } catch (error: Exception) {
            HiddenPlayResult.Failed
        }
    }

    /**
     * Opens an app's search on the hidden screen and taps the first result.
     * Returns the label of the tapped result, or null when it could not.
     */
    fun searchFirstHidden(
        context: Context,
        packageName: String,
        action: String,
        uri: String,
        extras: Map<String, String>
    ): String? {
        if (session == null) return null
        return try {
            val display = openHidden(context) ?: return null
            val outcome = launchHidden(context, display, packageName, action, uri, extras)
            if (outcome != LaunchOutcome.OK) return null
            val rows = waitForRows(context, display)
            if (rows.isEmpty()) return null
            val row = rows.first()
            if (!tapHidden(context, display, row.centerX, row.centerY)) return null
            row.label
        } catch (error: Exception) {
            null
        }
    }

    /** Sends a text message on the hidden screen. Blocking. */
    fun sendSmsHidden(context: Context, number: String, text: String): Boolean {
        if (session == null || text.isBlank()) return false
        return try {
            val display = openHidden(context) ?: return false
            val outcome = launchHidden(
                context,
                display,
                "",
                "android.intent.action.SENDTO",
                "smsto:" + Uri.encode(number),
                mapOf("sms_body" to text)
            )
            if (outcome != LaunchOutcome.OK) return false
            repeat(8) {
                Thread.sleep(650)
                val nodes = dumpHidden(context, display) ?: return@repeat
                val button = findSendButton(nodes) ?: return@repeat
                if (tapHidden(context, display, button.first, button.second)) {
                    Thread.sleep(700)
                    return true
                }
            }
            false
        } catch (error: Exception) {
            false
        }
    }

    private fun findSendButton(nodes: List<UiNode>): Pair<Int, Int>? {
        val send = Regex("""^(?:send|send message|send sms|send now|send it|sms send)$""", RegexOption.IGNORE_CASE)
        val ranked = nodes.filter { node ->
            val label = listOf(node.text, node.desc)
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() && (send.matches(it) || it.equals("Send", ignoreCase = true)) }
            label != null && node.right > node.left && node.bottom > node.top
        }.sortedByDescending { it.clickable }
        val node = ranked.firstOrNull() ?: return null
        return ((node.left + node.right) / 2) to ((node.top + node.bottom) / 2)
    }

    private fun waitForRows(context: Context, display: HiddenDisplay): List<SongRowPicker.Row> {
        val deadline = System.currentTimeMillis() + 11_000
        while (System.currentTimeMillis() < deadline) {
            val answer = try {
                rpc(
                    context,
                    JSONObject().put("c", "dump").put("displayId", display.id),
                    timeoutMs = 20_000
                )
            } catch (error: Exception) {
                null
            }
            if (answer != null && answer.optBoolean("ok")) {
                val nodes = SongRowPicker.parse(answer.optJSONArray("nodes"))
                val rows = SongRowPicker.pick(
                    nodes,
                    answer.optInt("width", display.width),
                    answer.optInt("height", display.height)
                )
                if (rows.isNotEmpty()) return rows
            }
            Thread.sleep(650)
        }
        return emptyList()
    }

    private fun waitForPlayback(context: Context, packageName: String): Boolean {
        repeat(10) {
            if (isPlaying(context, packageName)) return true
            Thread.sleep(500)
        }
        return false
    }

    // ---------- phone controls through the shell helper ----------

    /** Presses Back, Home, or Recent apps on the phone. Blocking. */
    fun phoneKey(context: Context, key: PhoneKey): Boolean {
        if (session == null) return false
        val name = when (key) {
            PhoneKey.BACK -> "back"
            PhoneKey.HOME -> "home"
            PhoneKey.RECENTS -> "recents"
            PhoneKey.SCREENSHOT -> return false
        }
        return try {
            if (!ensureHelper(context)) return false
            rpc(context, JSONObject().put("c", "key").put("name", name)).optBoolean("ok")
        } catch (error: Exception) {
            false
        }
    }

    /** Turns a phone switch on or off. Blocking. */
    fun toggle(context: Context, kind: ToggleKind, on: Boolean): Boolean {
        if (session == null) return false
        val name = when (kind) {
            ToggleKind.WIFI -> "wifi"
            ToggleKind.BLUETOOTH -> "bluetooth"
            ToggleKind.AIRPLANE -> "airplane"
            ToggleKind.DND -> "dnd"
            ToggleKind.ROTATION -> "rotation"
        }
        return try {
            if (!ensureHelper(context)) return false
            rpc(
                context,
                JSONObject().put("c", "toggle").put("name", name).put("on", on),
                timeoutMs = 20_000
            ).optBoolean("ok")
        } catch (error: Exception) {
            false
        }
    }

    /** Takes a screenshot and returns its path. Blocking. */
    fun screenshot(context: Context): String? {
        if (session == null) return null
        return try {
            if (!ensureHelper(context)) return null
            val answer = rpc(context, JSONObject().put("c", "screenshot"), timeoutMs = 25_000)
            if (!answer.optBoolean("ok")) null else answer.optString("path").takeIf { it.isNotBlank() }
        } catch (error: Exception) {
            null
        }
    }

    /** Reads the main screen text through the helper. Blocking. */
    fun mainScreenNodes(context: Context): List<UiNode>? {
        if (session == null) return null
        return try {
            if (!ensureHelper(context)) return null
            val answer = rpc(
                context,
                JSONObject().put("c", "screen").put("skipPackage", context.packageName),
                timeoutMs = 20_000
            )
            if (!answer.optBoolean("ok")) null else SongRowPicker.parse(answer.optJSONArray("nodes"))
        } catch (error: Exception) {
            null
        }
    }

    /** Reads the newest notifications through the helper. Blocking. */
    fun deviceNotifications(context: Context): List<DeviceNotification>? {
        if (session == null) return null
        return try {
            if (!ensureHelper(context)) return null
            val answer = rpc(context, JSONObject().put("c", "notifications"), timeoutMs = 22_000)
            val array = answer.optJSONArray("notifications") ?: return null
            val out = ArrayList<DeviceNotification>(array.length())
            for (index in 0 until minOf(array.length(), 20)) {
                val item = array.optJSONObject(index) ?: continue
                out += DeviceNotification(
                    app = item.optString("a"),
                    pkg = item.optString("p"),
                    title = item.optString("t"),
                    text = item.optString("x"),
                    time = item.optLong("time")
                )
            }
            out
        } catch (error: Exception) {
            null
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

    @Volatile
    private var helperStartError: String = ""

    @Synchronized
    private fun ensureHelper(context: Context): Boolean {
        helperStartError = ""
        val firstProbe = probeHelper(context)
        if (firstProbe?.optBoolean("ok") == true) return true

        // Identify our own helper before starting anything on the fixed port.
        val helperPids = helperProcessIds()
        val portListening = isHelperPortListening()
        if (firstProbe?.optString("code") == "auth" && helperPids.isNotEmpty()) {
            // Only terminate a process whose command line proves it is our helper
            // listening on the configured port. Never kill an unknown port owner.
            helperPids.forEach { pid -> runCatching { shell("kill -TERM $pid", timeoutMs = 2_000) } }
            repeat(12) {
                Thread.sleep(250)
                if (!isHelperPortListening()) return@repeat
            }
        } else if (helperPids.isNotEmpty()) {
            repeat(12) {
                Thread.sleep(250)
                if (probeHelper(context)?.optBoolean("ok") == true) return true
            }
            helperStartError = "The AI-HUB helper process already exists on port $HELPER_PORT but is not responding. Reconnect the built-in ADB bridge and retry."
            return false
        } else if (portListening) {
            helperStartError = "Port $HELPER_PORT is occupied by a process that is not the AI-HUB helper. No process was stopped."
            return false
        }

        if (isHelperPortListening()) {
            helperStartError = "Port $HELPER_PORT is still occupied. AI-HUB did not start a duplicate helper."
            return false
        }

        val token = token(context)
        val command = "APK=\$(/system/bin/pm path " + context.packageName + " | cut -d: -f2); " +
            "CLASSPATH=\$APK nohup /system/bin/app_process /system/bin " + HELPER_CLASS +
            " --port=" + HELPER_PORT + " --token=" + token +
            " > " + HELPER_LOG + " 2>&1 < /dev/null &"
        try {
            shell(command, timeoutMs = 10_000)
        } catch (error: Exception) {
            helperStartError = "Could not launch the hidden-screen helper: ${error.message ?: error.javaClass.simpleName}"
            return false
        }
        repeat(20) {
            Thread.sleep(350)
            if (probeHelper(context)?.optBoolean("ok") == true) return true
        }
        val log = runCatching { shell("tail -n 8 $HELPER_LOG", timeoutMs = 3_000) }.getOrDefault("").trim().takeLast(500)
        helperStartError = "The hidden-screen helper did not become ready on port $HELPER_PORT." + if (log.isBlank()) "" else " $log"
        return false
    }

    private fun probeHelper(context: Context): JSONObject? = try {
        rpc(context, JSONObject().put("c", "ping"), timeoutMs = 1_500)
    } catch (error: Exception) {
        null
    }

    private fun helperProcessIds(): List<Int> {
        val output = runCatching { shell("ps -A -o PID,ARGS", timeoutMs = 3_000) }.getOrDefault("")
        return output.lineSequence().mapNotNull { line ->
            if (!line.contains(HELPER_CLASS) || !line.contains("--port=$HELPER_PORT")) return@mapNotNull null
            line.trim().split(Regex("\\s+")).firstOrNull()?.toIntOrNull()
        }.distinct().toList()
    }

    private fun isHelperPortListening(): Boolean {
        val output = runCatching { shell("grep -i \\:B9FD /proc/net/tcp /proc/net/tcp6", timeoutMs = 3_000) }.getOrDefault("")
        return output.lineSequence().any { it.contains(" 0A ") }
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
