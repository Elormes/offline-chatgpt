@file:Suppress("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi", "DEPRECATION")

package com.pocket.assistant.hidden

import android.accessibilityservice.AccessibilityServiceInfo
import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.Application
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.AttributionSource
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.SparseArray
import android.view.Display
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.pocket.assistant.core.NotificationDump
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Runs as the shell user (uid 2000), started by our app through its built-in ADB
 * bridge:
 *
 *   CLASSPATH=<base.apk> app_process /system/bin com.pocket.assistant.hidden.HiddenScreenHelper
 *       --port=<port> --token=<token>
 *
 * It makes a hidden second screen, opens Spotify there, reads the screen through
 * UiAutomation, taps the first song, and checks that playback started. The main
 * screen is not used. The helper listens on the loopback only and needs the
 * token for every call. It exits when it gets "close", or after it is idle.
 */
object HiddenScreenHelper {
    private const val TAG = "PocketHidden"

    @JvmStatic
    fun main(args: Array<String>) {
        val uid = Process.myUid()
        if (uid != Process.SHELL_UID && uid != 0) {
            System.err.println("$TAG: needs the shell user, uid=$uid")
            exitProcess(2)
        }
        var port = 0
        var token = ""
        for (arg in args) {
            when {
                arg.startsWith("--port=") -> port = arg.removePrefix("--port=").toIntOrNull() ?: 0
                arg.startsWith("--token=") -> token = arg.removePrefix("--token=")
            }
        }
        if (port !in 1..65535 || token.length < 16) {
            System.err.println("$TAG: bad arguments")
            exitProcess(2)
        }
        if (Looper.myLooper() == null) {
            runCatching { Looper.prepareMainLooper() }
        }
        val controller = Controller(token)
        // The system context makes handlers, so build it here, on the main looper.
        runCatching { controller.warmUp() }.onFailure {
            System.err.println("$TAG: warm up failed: ${it.javaClass.simpleName}: ${it.message}")
        }
        val server = try {
            ServerSocket(port, 4, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        } catch (e: Exception) {
            System.err.println("$TAG: cannot listen on $port: ${e.javaClass.simpleName}")
            exitProcess(3)
        }
        Thread({ serve(server, controller) }, "pocket-hidden-server").apply { isDaemon = true }.start()
        println("$TAG: ready uid=$uid port=$port")
        System.out.flush()
        // The main looper stays alive for system callbacks.
        Looper.loop()
    }

    private fun serve(server: ServerSocket, controller: Controller) {
        while (true) {
            val client = try {
                server.accept()
            } catch (e: Exception) {
                break
            }
            try {
                client.tcpNoDelay = true
                client.soTimeout = 25_000
                val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
                val writer = BufferedWriter(OutputStreamWriter(client.getOutputStream(), Charsets.UTF_8))
                while (true) {
                    val line = reader.readLine() ?: break
                    val request = try {
                        JSONObject(line)
                    } catch (e: Exception) {
                        JSONObject()
                    }
                    var exitAfter = false
                    val given = request.optString("token").toByteArray(Charsets.UTF_8)
                    val response = if (!MessageDigest.isEqual(controller.token.toByteArray(Charsets.UTF_8), given)) {
                        JSONObject().put("ok", false).put("code", "auth")
                    } else {
                        try {
                            val handled = controller.handle(request)
                            exitAfter = handled.second
                            handled.first
                        } catch (e: Throwable) {
                            System.err.println("$TAG: ${e.javaClass.simpleName}: ${e.message}")
                            JSONObject().put("ok", false).put("code", "error")
                        }
                    }
                    writer.write(response.toString())
                    writer.newLine()
                    writer.flush()
                    if (exitAfter) {
                        System.out.flush()
                        exitProcess(0)
                    }
                }
            } catch (e: Exception) {
                // The client went away. Wait for the next one.
            } finally {
                runCatching { client.close() }
            }
        }
    }
}

private class Controller(val token: String) {
    private val context: Context by lazy { HiddenShellContext.create() }
    private val displayManager: DisplayManager by lazy { makeDisplayManager() }
    private val ui by lazy { UiReader(context) }

    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var displayId = -1
    private var width = 0
    private var height = 0
    private var dpi = 0

    @Volatile
    private var lastUse = System.currentTimeMillis()

    init {
        startIdleWatch()
    }

    /** Call on the main looper before the server thread uses the context. */
    fun warmUp() {
        context
        displayManager
    }

    @Synchronized
    fun handle(request: JSONObject): Pair<JSONObject, Boolean> {
        lastUse = System.currentTimeMillis()
        return when (request.optString("c")) {
            "ping" -> ok(JSONObject().put("uid", Process.myUid())) to false
            "open" -> openDisplay()
            "launch" -> launchOnDisplay(request)
            "dump" -> dump(request)
            "tap" -> tap(request)
            "type" -> typeText(request)
            "key" -> keyPress(request)
            "screen" -> screen(request)
            "toggle" -> toggle(request)
            "screenshot" -> screenshot()
            "notifications" -> notifications()
            "playing" -> playing(request)
            "close" -> {
                release()
                ok(JSONObject()) to true
            }
            else -> error("unknown") to false
        }
    }

    private fun ok(payload: JSONObject): JSONObject = payload.put("ok", true)
    private fun error(code: String, detail: String? = null): JSONObject =
        JSONObject().put("ok", false).put("code", code).apply {
            if (!detail.isNullOrBlank()) put("detail", detail.take(700))
        }

    private fun makeDisplayManager(): DisplayManager {
        return try {
            val ctor = DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
            ctor.isAccessible = true
            ctor.newInstance(context)
        } catch (e: Throwable) {
            context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        }
    }

    private fun openDisplay(): Pair<JSONObject, Boolean> {
        if (virtualDisplay != null && displayId > 0) {
            return ok(JSONObject().put("displayId", displayId).put("width", width).put("height", height)) to false
        }
        val (w, h, d) = screenSize()
        var lastError: Throwable? = null
        for (flags in displayFlagCandidates()) {
            val reader = try {
                ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
            } catch (e: Throwable) {
                lastError = e
                continue
            }
            try {
                val display = displayManager.createVirtualDisplay(
                    "Pocket Assistant hidden screen", w, h, d, reader.surface, flags
                ) ?: throw IllegalStateException("no display")
                val id = display.display.displayId
                if (id <= 0) throw IllegalStateException("bad display id")
                virtualDisplay = display
                imageReader = reader
                displayId = id
                width = w
                height = h
                dpi = d
                configureDisplay(id)
                println("PocketHidden: display $id ${w}x${h}@$d flags=$flags")
                return ok(JSONObject().put("displayId", id).put("width", w).put("height", h)) to false
            } catch (e: Throwable) {
                lastError = e
                runCatching { reader.close() }
            }
        }
        System.err.println("PocketHidden: display failed: ${describeError(lastError)}")
        lastError?.printStackTrace()
        return error("display", describeError(lastError)) to false
    }

    private fun describeError(error: Throwable?): String {
        if (error == null) return "unknown"
        val parts = ArrayList<String>()
        var cause: Throwable? = error
        var depth = 0
        while (cause != null && depth < 5) {
            parts += cause.javaClass.simpleName + (cause.message?.let { ": $it" } ?: "")
            cause = cause.cause
            depth++
        }
        return parts.joinToString(" <- ")
    }

    private fun displayFlagCandidates(): List<Int> {
        fun flag(name: String, fallback: Int): Int =
            runCatching { DisplayManager::class.java.getField(name).getInt(null) }.getOrDefault(fallback)

        val public = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
        val ownContent = DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
        val presentation = flag("VIRTUAL_DISPLAY_FLAG_PRESENTATION", 1 shl 1)
        val touch = flag("VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH", 1 shl 6)
        val rotates = flag("VIRTUAL_DISPLAY_FLAG_ROTATES_WITH_CONTENT", 1 shl 7)
        val destroyOnRemove = flag("VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL", 1 shl 8)
        val trusted = flag("VIRTUAL_DISPLAY_FLAG_TRUSTED", 1 shl 10)
        val ownGroup = flag("VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP", 1 shl 11)
        val unlocked = flag("VIRTUAL_DISPLAY_FLAG_ALWAYS_UNLOCKED", 1 shl 12)
        val noTouchFeedback = flag("VIRTUAL_DISPLAY_FLAG_TOUCH_FEEDBACK_DISABLED", 1 shl 13)
        val ownFocus = flag("VIRTUAL_DISPLAY_FLAG_OWN_FOCUS", 1 shl 14)
        val noFocusSteal = flag("VIRTUAL_DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED", 1 shl 16)
        val base = public or ownContent or touch or rotates or destroyOnRemove or noTouchFeedback
        return listOf(
            base or trusted or ownGroup or unlocked or ownFocus or noFocusSteal,
            base or trusted or ownGroup or ownFocus or noFocusSteal,
            base or trusted or ownFocus,
            public or presentation or ownContent or touch or ownFocus or trusted,
            public or ownContent or touch,
        ).distinct()
    }

    private fun screenSize(): Triple<Int, Int, Int> {
        var w = 1080
        var h = 2340
        var d = 420
        runCatching {
            val metrics = context.resources.displayMetrics
            if (metrics.densityDpi in 120..640) d = metrics.densityDpi
        }
        runCatching {
            val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
            val mode = display?.mode
            val pw = mode?.physicalWidth ?: 0
            val ph = mode?.physicalHeight ?: 0
            if (pw >= 480 && ph >= 480) {
                w = minOf(pw, ph)
                h = maxOf(pw, ph)
            }
        }
        return Triple(w, h, d)
    }

    private fun configureDisplay(id: Int) {
        runCatching {
            val wm = Class.forName("android.view.WindowManagerGlobal")
                .getMethod("getWindowManagerService").invoke(null)!!
            wm.javaClass.getMethod("setWindowingMode", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(wm, id, 1)
        }.onFailure {
            runCatching { run(listOf("/system/bin/wm", "set-display-windowing-mode", "-d", id.toString(), "1")) }
        }
        runCatching {
            val wm = Class.forName("android.view.WindowManagerGlobal")
                .getMethod("getWindowManagerService").invoke(null)!!
            // 2 = DISPLAY_IME_POLICY_HIDE: no keyboard may appear on the main screen.
            wm.javaClass.getMethod("setDisplayImePolicy", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(wm, id, 2)
        }
    }

    private fun launchOnDisplay(request: JSONObject): Pair<JSONObject, Boolean> {
        val id = request.optInt("displayId", displayId)
        if (virtualDisplay == null || id != displayId) return error("no_display") to false
        val pkg = request.optString("package")
        val uri = request.optString("uri")
        val action = request.optString("action").ifBlank { Intent.ACTION_VIEW }
        if (pkg.isBlank() && uri.isBlank()) return error("bad") to false
        if (pkg.isNotBlank() && visibleOnMain(pkg)) return error("in_use") to false
        val extras = LinkedHashMap<String, String>()
        val extraJson = request.optJSONObject("extras")
        if (extraJson != null) {
            for (key in extraJson.keys()) {
                extras[key] = extraJson.optString(key)
            }
        }
        val launchError = startActivity(id, action, uri, pkg, extras)
        return if (launchError == null) {
            ok(JSONObject().put("displayId", id)) to false
        } else {
            error("start_failed", launchError) to false
        }
    }

    private fun activityTaskManager(): Any? = runCatching {
        Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)
    }.getOrNull()

    /** True when the app has a visible task on the phone's own screen. */
    private fun visibleOnMain(pkg: String): Boolean {
        return try {
            val atm = activityTaskManager() ?: return false
            val methods = atm.javaClass.methods.filter { it.name == "getTasks" }
            val withDisplay = methods.firstOrNull { it.parameterTypes.size == 4 }
            val raw = if (withDisplay != null) {
                withDisplay.invoke(atm, 100, false, false, Display.INVALID_DISPLAY)
            } else {
                methods.first { it.parameterTypes.size == 3 }.invoke(atm, 100, false, false)
            } as? List<*> ?: return false
            val tasks = raw.filterNotNull()
            for ((index, task) in tasks.withIndex()) {
                val cls = task.javaClass
                val taskDisplay = fieldValue(cls, task, "displayId") as? Int ?: continue
                if (taskDisplay != Display.DEFAULT_DISPLAY) continue
                val visible = fieldValue(cls, task, "isVisible") as? Boolean ?: (index == 0)
                if (!visible) continue
                for (name in listOf("topActivity", "baseActivity", "realActivity")) {
                    val component = fieldValue(cls, task, name) as? ComponentName ?: continue
                    if (component.packageName == pkg) return true
                }
            }
            false
        } catch (e: Throwable) {
            System.err.println("PocketHidden: task check failed: ${e.javaClass.simpleName}")
            false
        }
    }

    private fun fieldValue(cls: Class<*>, obj: Any, name: String): Any? {
        var c: Class<*>? = cls
        while (c != null) {
            try {
                val field = c.getDeclaredField(name)
                field.isAccessible = true
                return field.get(obj)
            } catch (_: Throwable) {
                // Move up the class tree.
            }
            c = c.superclass
        }
        return null
    }

    private fun startActivity(
        id: Int,
        action: String,
        uri: String,
        pkg: String,
        extras: Map<String, String> = emptyMap()
    ): String? {
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (pkg.isNotBlank()) intent.setPackage(pkg)
        if (action == Intent.ACTION_MAIN) intent.addCategory(Intent.CATEGORY_LAUNCHER)
        if (uri.isNotBlank()) intent.data = Uri.parse(uri)
        for ((key, value) in extras) intent.putExtra(key, value)
        try {
            val atm = activityTaskManager()
            if (atm != null) {
                val options = ActivityOptions.makeBasic()
                options.setLaunchDisplayId(id)
                val method = atm.javaClass.methods.firstOrNull {
                    it.name == "startActivityAsUser" && it.parameterTypes.size == 12
                }
                if (method != null) {
                    val result = method.invoke(
                        atm, null, "com.android.shell", null, intent, null, null, null,
                        0, 0, null, options.toBundle(), -2
                    ) as? Int
                    if (result != null && result >= 0) return null
                }
            }
        } catch (e: Throwable) {
            System.err.println("PocketHidden: startActivityAsUser failed: ${e.javaClass.simpleName}: ${e.message}")
        }
        val args = mutableListOf("/system/bin/am", "start", "--display", id.toString(), "-a", action)
        if (uri.isNotBlank()) {
            args += "-d"
            args += uri
        }
        if (action == Intent.ACTION_MAIN) {
            args += "-c"
            args += Intent.CATEGORY_LAUNCHER
        }
        if (pkg.isNotBlank()) {
            args += "-p"
            args += pkg
        }
        for ((key, value) in extras) {
            args += "--es"
            args += key
            args += value
        }
        args += listOf("-f", "0x10000000")
        val (code, output) = run(args, 12_000)
        if (code != 0 || output.contains("Error") || output.contains("Exception")) {
            val detail = "am start failed ($code): ${output.trim().take(500)}"
            System.err.println("PocketHidden: $detail")
            return detail
        }
        return null
    }

    private fun dump(request: JSONObject): Pair<JSONObject, Boolean> {
        val id = request.optInt("displayId", displayId)
        if (virtualDisplay == null || id != displayId) return error("no_display") to false
        val nodes = ui.dump(id) ?: return error("ui_unavailable") to false
        return ok(
            JSONObject().put("displayId", id).put("width", width).put("height", height).put("nodes", nodes)
        ) to false
    }

    private fun typeText(request: JSONObject): Pair<JSONObject, Boolean> {
        val id = request.optInt("displayId", displayId)
        if (virtualDisplay == null || id != displayId) return error("no_display") to false
        val text = request.optString("text").replace("\n", " ")
        if (text.isEmpty()) return error("bad") to false
        if (ui.setText(id, text)) return ok(JSONObject()) to false
        val encoded = text.replace(" ", "%s")
        val (code, _) = run(
            listOf("/system/bin/input", "-d", id.toString(), "text", encoded),
            10_000
        )
        return if (code == 0) ok(JSONObject()) to false else error("type_failed") to false
    }

    private fun keyPress(request: JSONObject): Pair<JSONObject, Boolean> {
        val name = request.optString("name").lowercase()
        val keyCode = when (name) {
            "back" -> "KEYCODE_BACK"
            "home" -> "KEYCODE_HOME"
            "recents" -> "KEYCODE_APP_SWITCH"
            "enter" -> "KEYCODE_ENTER"
            "delete" -> "KEYCODE_DEL"
            "search" -> "KEYCODE_SEARCH"
            "tab" -> "KEYCODE_TAB"
            else -> return error("bad") to false
        }
        val target = request.optInt("displayId", -1)
        val args = if (target > 0) {
            if (virtualDisplay == null || target != displayId) return error("no_display") to false
            listOf("/system/bin/input", "-d", target.toString(), "keyevent", keyCode)
        } else {
            listOf("/system/bin/input", "keyevent", keyCode)
        }
        val (code, _) = run(args, 8000)
        return if (code == 0) ok(JSONObject()) to false else error("key_failed") to false
    }

    private fun screen(request: JSONObject): Pair<JSONObject, Boolean> {
        val skip = request.optString("skipPackage")
        val nodes = ui.dump(Display.DEFAULT_DISPLAY, skip.ifBlank { null })
            ?: return error("ui_unavailable") to false
        val (w, h, _) = screenSize()
        return ok(JSONObject().put("width", w).put("height", h).put("nodes", nodes)) to false
    }

    private fun toggle(request: JSONObject): Pair<JSONObject, Boolean> {
        val name = request.optString("name").lowercase()
        val on = request.optBoolean("on")
        val enabled = if (on) "enable" else "disable"
        return when (name) {
            "wifi" -> {
                val result = run(listOf("/system/bin/svc", "wifi", enabled), 10_000)
                if (result.first == 0) ok(JSONObject()) to false else error("toggle_failed") to false
            }
            "bluetooth" -> {
                val first = run(listOf("/system/bin/cmd", "bluetooth_manager", enabled), 10_000)
                val bad = first.first != 0 || first.second.contains("Unknown command", true) ||
                    first.second.contains("Error", true) || first.second.contains("Exception", true)
                if (!bad) return ok(JSONObject()) to false
                val second = run(listOf("/system/bin/svc", "bluetooth", enabled), 10_000)
                if (second.first == 0) ok(JSONObject()) to false else error("toggle_failed") to false
            }
            "airplane" -> {
                val first = run(listOf("/system/bin/cmd", "connectivity", "airplane-mode", enabled), 8_000)
                val bad = first.first != 0 || first.second.contains("Unknown", true) ||
                    first.second.contains("Error", true) || first.second.contains("Exception", true)
                if (!bad) return ok(JSONObject()) to false
                run(listOf("/system/bin/settings", "put", "global", "airplane_mode_on", if (on) "1" else "0"), 5_000)
                run(
                    listOf(
                        "/system/bin/am", "broadcast", "-a", "android.intent.action.AIRPLANE_MODE",
                        "--ez", "state", if (on) "true" else "false"
                    ),
                    5_000
                )
                ok(JSONObject()) to false
            }
            "dnd" -> {
                val first = run(listOf("/system/bin/cmd", "notification", "set_dnd", if (on) "on" else "off"), 8_000)
                val bad = first.first != 0 || first.second.contains("Unknown", true) ||
                    first.second.contains("Error", true) || first.second.contains("Exception", true)
                if (!bad) return ok(JSONObject()) to false
                val second = run(
                    listOf("/system/bin/settings", "put", "global", "zen_mode", if (on) "1" else "0"),
                    5_000
                )
                if (second.first == 0) ok(JSONObject()) to false else error("toggle_failed") to false
            }
            "rotation" -> {
                val result = run(
                    listOf("/system/bin/settings", "put", "system", "accelerometer_rotation", if (on) "1" else "0"),
                    5_000
                )
                if (result.first == 0) ok(JSONObject()) to false else error("toggle_failed") to false
            }
            else -> error("bad") to false
        }
    }

    private fun screenshot(): Pair<JSONObject, Boolean> {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val dir = "/sdcard/Pictures/Screenshots"
        run(listOf("/system/bin/mkdir", "-p", dir), 5_000)
        var path = "$dir/Screenshot_$stamp.png"
        var result = run(listOf("/system/bin/screencap", "-p", path), 15_000)
        if (result.first != 0) {
            path = "/data/local/tmp/pocket_screenshot_$stamp.png"
            result = run(listOf("/system/bin/screencap", "-p", path), 15_000)
        }
        if (result.first != 0) return error("screenshot_failed") to false
        if (path.startsWith("/sdcard/")) {
            run(
                listOf(
                    "/system/bin/am", "broadcast", "-a",
                    "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", "file://$path"
                ),
                5_000
            )
        }
        return ok(JSONObject().put("path", path)) to false
    }

    private fun notifications(): Pair<JSONObject, Boolean> {
        val (_, output) = run(listOf("/system/bin/dumpsys", "notification", "--noredact"), 15_000)
        val notes = NotificationDump.parse(output)
        val pm = context.packageManager
        val array = JSONArray()
        for (note in notes) {
            val label = runCatching {
                pm.getApplicationLabel(pm.getApplicationInfo(note.pkg, 0)).toString()
            }.getOrDefault(note.pkg)
            array.put(
                JSONObject()
                    .put("a", label)
                    .put("p", note.pkg)
                    .put("t", note.title)
                    .put("x", note.text)
                    .put("time", note.time)
            )
        }
        return ok(JSONObject().put("notifications", array)) to false
    }

    private fun tap(request: JSONObject): Pair<JSONObject, Boolean> {
        val id = request.optInt("displayId", displayId)
        if (virtualDisplay == null || id != displayId) return error("no_display") to false
        val x = request.optInt("x", -1)
        val y = request.optInt("y", -1)
        if (x < 0 || y < 0 || x > width || y > height) return error("bad") to false
        return (if (tapDisplay(id, x, y)) ok(JSONObject()) else error("tap_failed")) to false
    }

    private fun tapDisplay(id: Int, x: Int, y: Int): Boolean {
        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x.toFloat(), y.toFloat(), 0)
        val up = MotionEvent.obtain(now, now + 80, MotionEvent.ACTION_UP, x.toFloat(), y.toFloat(), 0)
        try {
            down.source = InputDevice.SOURCE_TOUCHSCREEN
            up.source = InputDevice.SOURCE_TOUCHSCREEN
            val setDisplayId = InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
            setDisplayId.invoke(down, id)
            setDisplayId.invoke(up, id)
            val manager = inputManager()
            if (manager != null) {
                val inject = manager.javaClass.getMethod(
                    "injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType
                )
                val first = inject.invoke(manager, down, 2) as? Boolean ?: true
                val second = inject.invoke(manager, up, 2) as? Boolean ?: true
                if (first && second) return true
            }
        } catch (e: Throwable) {
            System.err.println("PocketHidden: tap inject failed: ${e.javaClass.simpleName}")
        } finally {
            runCatching { down.recycle() }
            runCatching { up.recycle() }
        }
        val (code, _) = run(listOf("/system/bin/input", "-d", id.toString(), "tap", x.toString(), y.toString()), 8000)
        return code == 0
    }

    private fun inputManager(): Any? =
        runCatching {
            Class.forName("android.hardware.input.InputManagerGlobal").getMethod("getInstance").invoke(null)
        }.getOrNull()
            ?: runCatching {
                Class.forName("android.hardware.input.InputManager").getMethod("getInstance").invoke(null)
            }.getOrNull()
            ?: runCatching { context.getSystemService(Context.INPUT_SERVICE) }.getOrNull()

    private fun playing(request: JSONObject): Pair<JSONObject, Boolean> {
        val pkg = request.optString("package").ifBlank { "com.spotify.music" }
        val (_, output) = run(listOf("/system/bin/dumpsys", "media_session"), 10_000)
        return ok(JSONObject().put("playing", isPlaying(output, pkg))) to false
    }

    private fun isPlaying(dump: String, pkg: String): Boolean {
        var from = dump.indexOf(pkg)
        while (from >= 0) {
            val block = dump.substring(from, minOf(dump.length, from + 2500))
            val match = Regex("state=PlaybackState \\{state=(\\d+)").find(block)
            if (match != null && match.groupValues[1] == "3") return true
            from = dump.indexOf(pkg, from + 1)
        }
        return false
    }

    private fun startIdleWatch() {
        Thread({
            while (true) {
                try {
                    Thread.sleep(60_000)
                } catch (e: InterruptedException) {
                    break
                }
                if (virtualDisplay == null) continue
                if (System.currentTimeMillis() - lastUse < 20 * 60_000L) continue
                val (_, output) = run(listOf("/system/bin/dumpsys", "media_session"), 10_000)
                if (!isPlaying(output, "com.spotify.music")) {
                    println("PocketHidden: idle, closing display $displayId")
                    release()
                }
            }
        }, "pocket-hidden-idle").apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    private fun release() {
        runCatching { virtualDisplay?.release() }
        runCatching { imageReader?.close() }
        virtualDisplay = null
        imageReader = null
        displayId = -1
        width = 0
        height = 0
    }

    private fun run(args: List<String>, timeoutMs: Int = 10_000): Pair<Int, String> {
        val process = try {
            ProcessBuilder(args).redirectErrorStream(true).start()
        } catch (e: Throwable) {
            return -1 to ""
        }
        val output = StringBuilder()
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().use { input ->
                    val buffer = CharArray(2048)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (output.length < 200_000) output.append(buffer, 0, count)
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
        val finished = runCatching { process.waitFor(timeoutMs.toLong(), TimeUnit.MILLISECONDS) }
            .getOrDefault(false)
        if (!finished) runCatching { process.destroyForcibly() }
        runCatching { reader.join(500) }
        val code = if (finished) runCatching { process.exitValue() }.getOrDefault(-1) else -1
        return code to output.toString()
    }
}

/** Reads the hidden screen's view tree through UiAutomation. */
@SuppressLint("NewApi")
private class UiReader(private val context: Context) {
    private val thread by lazy { HandlerThread("pocket-hidden-ui").apply { start() } }
    private var automation: UiAutomation? = null

    @Synchronized
    private fun ensure(): UiAutomation {
        automation?.let { return it }
        val connectionClass = Class.forName("android.app.UiAutomationConnection")
        val connectionInterface = Class.forName("android.app.IUiAutomationConnection")
        val connection = connectionClass.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        val looper = thread.looper
        val created = try {
            UiAutomation::class.java.getConstructor(Looper::class.java, connectionInterface)
                .newInstance(looper, connection)
        } catch (e: NoSuchMethodException) {
            val wrapper = object : ContextWrapper(context) {
                override fun getMainLooper(): Looper = looper
            }
            UiAutomation::class.java.getConstructor(Context::class.java, connectionInterface)
                .newInstance(wrapper, connection)
        }
        try {
            UiAutomation::class.java.getMethod("connect", Int::class.javaPrimitiveType)
                .invoke(created, UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        } catch (e: Throwable) {
            reset()
            throw e
        }
        val info = created.serviceInfo
        info.flags = info.flags or
            AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
            AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
            AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        created.serviceInfo = info
        automation = created
        return created
    }

    @Synchronized
    private fun reset() {
        runCatching { automation?.let { UiAutomation::class.java.getMethod("disconnect").invoke(it) } }
        automation = null
    }

    fun dump(displayId: Int, skipPackage: String? = null): JSONArray? {
        var lastError: Throwable? = null
        repeat(2) {
            try {
                val ui = ensure()
                try {
                    ui.waitForIdle(400, 1200)
                } catch (_: Throwable) {
                }
                val windows = windowsFor(ui, displayId)
                val out = JSONArray()
                val budget = intArrayOf(1400)
                for (window in windows) {
                    val root = runCatching { window.root }.getOrNull() ?: continue
                    if (skipPackage != null && root.packageName?.toString() == skipPackage) continue
                    collect(root, out, budget, 0)
                }
                return out
            } catch (e: Throwable) {
                lastError = e
                reset()
            }
        }
        System.err.println("PocketHidden: UI read failed: ${lastError?.javaClass?.simpleName}: ${lastError?.message}")
        return null
    }

    /** Puts [text] in the focused text field of the hidden screen. */
    @Synchronized
    fun setText(displayId: Int, text: String): Boolean {
        return try {
            val ui = ensure()
            val windows = windowsFor(ui, displayId)
            for (window in windows) {
                val root = runCatching { window.root }.getOrNull() ?: continue
                val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: continue
                if (!focused.isEditable) continue
                val args = Bundle()
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                if (focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true
            }
            false
        } catch (e: Throwable) {
            System.err.println("PocketHidden: set text failed: ${e.javaClass.simpleName}: ${e.message}")
            false
        }
    }

    private fun windowsFor(ui: UiAutomation, displayId: Int): List<AccessibilityWindowInfo> {
        return try {
            val all: SparseArray<List<AccessibilityWindowInfo>> = ui.windowsOnAllDisplays ?: return emptyList()
            all.get(displayId) ?: emptyList()
        } catch (e: Throwable) {
            try {
                ui.windows.orEmpty().filter { windowDisplayId(it) == displayId }
            } catch (_: Throwable) {
                emptyList()
            }
        }
    }

    private fun windowDisplayId(window: AccessibilityWindowInfo): Int? = runCatching {
        window.javaClass.getMethod("getDisplayId").invoke(window) as Int
    }.getOrNull()

    private fun collect(
        node: AccessibilityNodeInfo,
        out: JSONArray,
        budget: IntArray,
        depth: Int
    ) {
        if (budget[0] <= 0 || depth > 40) return
        budget[0]--
        try {
            val item = JSONObject()
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (!node.isPassword) {
                val text = node.text?.toString()?.take(300)
                if (!text.isNullOrBlank()) item.put("t", text)
                val desc = node.contentDescription?.toString()?.take(300)
                if (!desc.isNullOrBlank()) item.put("d", desc)
            }
            val viewId = node.viewIdResourceName
            if (!viewId.isNullOrBlank()) item.put("r", viewId.take(200))
            val className = node.className?.toString()
            if (!className.isNullOrBlank()) item.put("c", className)
            item.put("b", JSONArray().put(rect.left).put(rect.top).put(rect.right).put(rect.bottom))
            if (node.isClickable) item.put("k", true)
            if (node.isEnabled) item.put("e", true)
            if (node.isVisibleToUser) item.put("v", true)
            out.put(item)
            val count = node.childCount
            for (index in 0 until count) {
                if (budget[0] <= 0) break
                val child = runCatching { node.getChild(index) }.getOrNull() ?: continue
                collect(child, out, budget, depth + 1)
            }
        } catch (_: Throwable) {
        }
    }
}

/**
 * A system context for the shell user. From scrcpy and Mika (Apache 2.0).
 * System services check that the package name belongs to the caller's uid, so
 * this context reports com.android.shell (uid 2000), not our app's name.
 */
@SuppressLint("NewApi")
private object HiddenShellContext {
    private const val SHELL_PACKAGE = "com.android.shell"

    fun create(): Context {
        val at = Class.forName("android.app.ActivityThread")
        val current = runCatching { at.getMethod("currentActivityThread").invoke(null) }.getOrNull()
        val thread = current ?: newActivityThread(at)
        val system = at.getDeclaredMethod("getSystemContext").invoke(thread) as Context
        val context = Wrapper(system)
        runCatching {
            val field = at.getDeclaredField("mInitialApplication").apply { isAccessible = true }
            if (field.get(thread) == null) {
                val app = Instrumentation.newApplication(Application::class.java, context)
                field.set(thread, app)
            }
        }
        return context
    }

    private fun newActivityThread(at: Class<*>): Any {
        val thread = at.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        at.getDeclaredField("sCurrentActivityThread").apply { isAccessible = true }.set(null, thread)
        at.getDeclaredField("mSystemThread").apply { isAccessible = true }.setBoolean(thread, true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val controllerClass = Class.forName("android.app.ConfigurationController")
                val internalClass = Class.forName("android.app.ActivityThreadInternal")
                val controller = controllerClass.getDeclaredConstructor(internalClass)
                    .apply { isAccessible = true }
                    .newInstance(thread)
                at.getDeclaredField("mConfigurationController").apply { isAccessible = true }
                    .set(thread, controller)
            }
        }
        runCatching {
            val bindClass = Class.forName("android.app.ActivityThread\$AppBindData")
            val data = bindClass.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
            bindClass.getDeclaredField("appInfo").apply { isAccessible = true }
                .set(data, ApplicationInfo().apply { packageName = SHELL_PACKAGE })
            at.getDeclaredField("mBoundApplication").apply { isAccessible = true }.set(thread, data)
        }
        return thread
    }

    private class Wrapper(base: Context) : ContextWrapper(base) {
        override fun getPackageName(): String = SHELL_PACKAGE
        override fun getOpPackageName(): String = SHELL_PACKAGE
        override fun getAttributionSource(): AttributionSource =
            AttributionSource.Builder(Process.SHELL_UID).setPackageName(SHELL_PACKAGE).build()

        override fun getApplicationContext(): Context = this
    }
}
