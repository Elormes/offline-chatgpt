package com.pocket.assistant.core

/** A snapshot of what this installation can actually use right now. */
data class CapabilityReport(
    val modelLoaded: Boolean,
    val adbSupported: Boolean,
    val adbConnected: Boolean,
    val notificationAccess: Boolean,
    val installedApps: List<String>,
    val memoryEntries: Int
) {
    fun render(): String = buildString {
        appendLine("Live AI-HUB capability report:")
        appendLine("Text model: ${if (modelLoaded) "READY" else "UNAVAILABLE: load a model in Models"}")
        appendLine("Built-in ADB: ${when { !adbSupported -> "UNSUPPORTED on this Android version/device"; adbConnected -> "CONNECTED"; else -> "SUPPORTED, NOT CONNECTED: pair and connect in Settings" }}")
        appendLine("Hidden-screen automation: ${if (adbConnected) "AVAILABLE; individual app screens still need runtime verification" else "UNAVAILABLE until built-in ADB connects"}")
        appendLine("Hidden helper process: NOT YET VERIFIED; it is probed when a hidden-screen task starts")
        appendLine("Notification reading and quick replies: ${if (notificationAccess) "AVAILABLE" else "UNAVAILABLE: enable Notification access in Settings"}")
        appendLine("Installed launchable apps (${installedApps.size}): ${installedApps.sorted().take(12).joinToString(", ")}")
        appendLine("Shared on-device conversation memory: AVAILABLE (${memoryEntries.coerceAtLeast(0)} saved exchanges)")
        appendLine("An installed app does not guarantee every screen or action is automatable. Report success only after the device confirms it.")
    }
}
