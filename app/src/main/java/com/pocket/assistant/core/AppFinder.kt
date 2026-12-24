package com.pocket.assistant.core

import android.content.Context
import android.content.Intent

/** Finds an installed app by a name that the user or the model said. */
object AppFinder {
    data class App(val label: String, val packageName: String)

    /** The first package in [packages] that is on this phone. */
    fun installedPackage(context: Context, packages: List<String>): String? =
        packages.firstOrNull { pkg ->
            runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
        }

    /** Launchable apps visible to Android's package-visibility rules. */
    fun installedApps(context: Context): List<App> {
        val pm = context.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = try {
            pm.queryIntentActivities(main, 0)
        } catch (error: Exception) {
            emptyList()
        }
        return activities.mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            val label = info.loadLabel(pm).toString()
            App(label, pkg)
        }.distinctBy { it.packageName }
    }

    fun find(context: Context, name: String): App? {
        val wanted = name.lowercase().trim()
        if (wanted.isEmpty()) return null
        val apps = installedApps(context)
        val aliases = when {
            wanted.contains("whatsapp") -> listOf("whatsapp", "com.whatsapp", "com.whatsapp.w4b")
            wanted.contains("spotify") -> listOf("spotify", "com.spotify.music")
            wanted.contains("youtube music") || wanted.contains("yt music") ->
                listOf("youtube music", "com.google.android.apps.youtube.music")
            wanted.contains("youtube") -> listOf("youtube", "com.google.android.youtube")
            else -> listOf(wanted)
        }
        return apps.firstOrNull { app ->
            aliases.any { it == app.label.lowercase() || it == app.packageName.lowercase() }
        } ?: apps.firstOrNull { app ->
            aliases.any {
                it.length >= 3 && (app.label.lowercase().contains(it) || app.packageName.lowercase().contains(it))
            }
        } ?: AppNameMatcher.uniqueMatch(wanted, apps.map { it.label })?.let { label -> apps.firstOrNull { it.label == label } }
    }
}
