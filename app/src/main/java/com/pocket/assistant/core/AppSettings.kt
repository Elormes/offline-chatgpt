package com.pocket.assistant.core

import android.content.Context

/**
 * Small settings that stay on the phone: Gmail login, music app, and the
 * model that loaded last.
 */
data class AppSettings(
    val gmailUser: String = "",
    val gmailPassword: String = "",
    val mailCount: Int = 6,
    val musicApp: String = "auto",
    val lastModelId: String = "",
    val hiddenScreen: Boolean = false,
    val accentColor: String = "white"
) {
    val gmailReady: Boolean
        get() = gmailUser.isNotBlank() && gmailPassword.isNotBlank()

    companion object {
        private const val PREFS = "pocket_settings"
        private const val KEY_USER = "gmail_user"
        private const val KEY_PASS = "gmail_password"
        private const val KEY_COUNT = "mail_count"
        private const val KEY_MUSIC = "music_app"
        private const val KEY_MODEL = "last_model_id"
        private const val KEY_HIDDEN = "hidden_screen"
        private const val KEY_ACCENT = "accent_color"

        fun load(context: Context): AppSettings {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return AppSettings(
                gmailUser = p.getString(KEY_USER, "") ?: "",
                gmailPassword = p.getString(KEY_PASS, "") ?: "",
                mailCount = p.getInt(KEY_COUNT, 6),
                musicApp = p.getString(KEY_MUSIC, "auto") ?: "auto",
                lastModelId = p.getString(KEY_MODEL, "") ?: "",
                hiddenScreen = p.getBoolean(KEY_HIDDEN, false),
                accentColor = p.getString(KEY_ACCENT, "white") ?: "white"
            )
        }

        fun save(context: Context, settings: AppSettings) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_USER, settings.gmailUser)
                .putString(KEY_PASS, settings.gmailPassword)
                .putInt(KEY_COUNT, settings.mailCount)
                .putString(KEY_MUSIC, settings.musicApp)
                .putString(KEY_MODEL, settings.lastModelId)
                .putBoolean(KEY_HIDDEN, settings.hiddenScreen)
                .putString(KEY_ACCENT, settings.accentColor)
                .apply()
        }
    }
}
