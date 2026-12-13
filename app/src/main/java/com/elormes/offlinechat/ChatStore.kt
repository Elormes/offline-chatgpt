package com.elormes.offlinechat

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Settings the user can change. They stay in SharedPreferences. */
data class Settings(
    val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    val temperature: Float = 0.7f,
    val maxTokens: Int = 512,
    val contextSize: Int = 2048,
    val gmailUser: String = "",
    val gmailPassword: String = "",
    val mailCount: Int = 6,
    val musicApp: String = "spotify",
) {
    companion object {
        const val DEFAULT_SYSTEM_PROMPT =
            "You are a warm, direct assistant on this phone. Answer in short, clear sentences. " +
                "The user can ask you to read, mark, delete, send and reply to email, " +
                "and to play music. When you get a list of emails, use only that list. " +
                "If you are not sure, say so."
    }
}

/** Saves the chat and the settings on the phone. */
object ChatStore {

    private const val PREFS = "offlinechat"
    private const val KEY_HISTORY = "history"
    private const val KEY_SYSTEM = "system_prompt"
    private const val KEY_TEMPERATURE = "temperature"
    private const val KEY_MAX_TOKENS = "max_tokens"
    private const val KEY_CONTEXT = "context_size"
    private const val KEY_GMAIL_USER = "gmail_user"
    private const val KEY_GMAIL_PASSWORD = "gmail_password"
    private const val KEY_MAIL_COUNT = "mail_count"
    private const val KEY_MUSIC_APP = "music_app"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun loadMessages(context: Context): MutableList<Message> {
        val raw = prefs(context).getString(KEY_HISTORY, null) ?: return mutableListOf()
        return try {
            val array = JSONArray(raw)
            MutableList(array.length()) { index ->
                val item = array.getJSONObject(index)
                Message(item.getString("role"), item.getString("content"))
            }
        } catch (error: Exception) {
            mutableListOf()
        }
    }

    fun saveMessages(context: Context, messages: List<Message>) {
        val array = JSONArray()
        for (message in messages) {
            array.put(JSONObject().put("role", message.role).put("content", message.content))
        }
        prefs(context).edit().putString(KEY_HISTORY, array.toString()).apply()
    }

    fun clearMessages(context: Context) {
        prefs(context).edit().remove(KEY_HISTORY).apply()
    }

    fun loadSettings(context: Context): Settings {
        val store = prefs(context)
        val defaults = Settings()
        return Settings(
            systemPrompt = store.getString(KEY_SYSTEM, defaults.systemPrompt)!!,
            temperature = store.getFloat(KEY_TEMPERATURE, defaults.temperature),
            maxTokens = store.getInt(KEY_MAX_TOKENS, defaults.maxTokens),
            contextSize = store.getInt(KEY_CONTEXT, defaults.contextSize),
            gmailUser = store.getString(KEY_GMAIL_USER, "") ?: "",
            gmailPassword = store.getString(KEY_GMAIL_PASSWORD, "") ?: "",
            mailCount = store.getInt(KEY_MAIL_COUNT, defaults.mailCount),
            musicApp = store.getString(KEY_MUSIC_APP, defaults.musicApp) ?: defaults.musicApp,
        )
    }

    fun saveSettings(context: Context, settings: Settings) {
        prefs(context).edit()
            .putString(KEY_SYSTEM, settings.systemPrompt)
            .putFloat(KEY_TEMPERATURE, settings.temperature)
            .putInt(KEY_MAX_TOKENS, settings.maxTokens)
            .putInt(KEY_CONTEXT, settings.contextSize)
            .putString(KEY_GMAIL_USER, settings.gmailUser)
            .putString(KEY_GMAIL_PASSWORD, settings.gmailPassword)
            .putInt(KEY_MAIL_COUNT, settings.mailCount)
            .putString(KEY_MUSIC_APP, settings.musicApp)
            .apply()
    }
}
