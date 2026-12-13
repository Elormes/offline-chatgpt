package com.elormes.offlinechat

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/** The settings screen: the apps you can connect, and the assistant itself. */
class SettingsActivity : Activity() {

    private lateinit var content: LinearLayout
    private var settings = Settings()
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        content = findViewById(R.id.content)
        findViewById<ImageButton>(R.id.back).setOnClickListener { finish() }
        settings = ChatStore.loadSettings(this)
        build()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    // ---------- screen ----------

    private fun build() {
        content.removeAllViews()

        content.addView(sectionTitle("APPS YOU CAN CONNECT"))

        val connected = settings.gmailUser.isNotBlank()
        content.addView(
            appCard(
                iconRes = R.drawable.ic_app_gmail,
                tintRes = R.color.gmail_red,
                title = "Gmail",
                subtitle = if (connected) settings.gmailUser
                else "Read, mark, delete, send and reply",
                state = if (connected) "Connected" else "Not connected",
                stateColorRes = if (connected) R.color.ok else R.color.muted,
                action = if (connected) "Manage" else "Connect",
            ) { showGmailDialog() }
        )

        val music = MusicLauncher.byKey(settings.musicApp)
        val installed = MusicLauncher.isInstalled(this, music)
        content.addView(
            appCard(
                iconRes = R.drawable.ic_app_spotify,
                tintRes = R.color.spotify_green,
                title = "Music app",
                subtitle = if (installed) "${music.label} plays the music"
                else "${music.label} is not on this phone",
                state = if (installed) "Ready" else "Choose another",
                stateColorRes = if (installed) R.color.ok else R.color.warn,
                action = "Choose",
            ) { showMusicDialog() }
        )

        content.addView(sectionTitle("THE ASSISTANT"))

        val box = card()
        box.addView(label("System prompt"))
        val promptEdit = EditText(this)
        promptEdit.setText(settings.systemPrompt)
        promptEdit.minLines = 3
        promptEdit.gravity = Gravity.TOP
        promptEdit.setTextColor(getColor(R.color.text))
        promptEdit.setTextSize(14f)
        promptEdit.setHintTextColor(getColor(R.color.muted))
        box.addView(promptEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        box.addView(label("Temperature: ${"%.1f".format(settings.temperature)}"))
        val temperatureBar = SeekBar(this)
        temperatureBar.max = 15
        temperatureBar.progress = (settings.temperature * 10).toInt()
        box.addView(temperatureBar)

        box.addView(label("Longest answer: ${settings.maxTokens} tokens"))
        val tokensBar = SeekBar(this)
        tokensBar.max = 15
        tokensBar.progress = (settings.maxTokens / 128).coerceIn(1, 15)
        box.addView(tokensBar)

        val longContext = CheckBox(this)
        longContext.text = "Longer memory (4096 tokens, restart the app)"
        longContext.isChecked = settings.contextSize >= 4096
        longContext.setTextColor(getColor(R.color.text))
        box.addView(longContext)

        val save = TextView(this)
        save.text = "Save changes"
        save.textSize = 14f
        save.setTextColor(getColor(R.color.on_accent))
        save.setBackgroundResource(R.drawable.button_send)
        save.gravity = Gravity.CENTER
        save.setPadding(dp(18), dp(10), dp(18), dp(10))
        val saveParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
        saveParams.topMargin = dp(14)
        box.addView(save, saveParams)
        save.setOnClickListener {
            settings = settings.copy(
                systemPrompt = promptEdit.text.toString(),
                temperature = (temperatureBar.progress / 10f).coerceIn(0f, 1.5f),
                maxTokens = (tokensBar.progress * 128).coerceAtLeast(128),
                contextSize = if (longContext.isChecked) 4096 else 2048,
            )
            ChatStore.saveSettings(this, settings)
            Toast.makeText(this, "Saved.", Toast.LENGTH_SHORT).show()
        }
        content.addView(box)

        content.addView(sectionTitle("ABOUT"))
        val about = card()
        about.addView(label("Model"))
        about.addView(value("Qwen3.5-4B, about 2 GB, inside this app"))
        about.addView(label("Where it runs"))
        about.addView(value("On this phone. The chat never leaves the device."))
        about.addView(label("Network"))
        about.addView(value("Only Gmail uses it. Nothing else goes online."))
        content.addView(about)
    }

    // ---------- Gmail ----------

    private fun showGmailDialog() {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)

        box.addView(label("Gmail address"))
        val userEdit = EditText(this)
        userEdit.setText(settings.gmailUser)
        userEdit.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        userEdit.setSingleLine(true)
        box.addView(userEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        box.addView(label("App password (16 letters)"))
        val passwordEdit = EditText(this)
        passwordEdit.setText(settings.gmailPassword)
        passwordEdit.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        passwordEdit.setSingleLine(true)
        box.addView(passwordEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        box.addView(label("How many emails to read: ${settings.mailCount}"))
        val countBar = SeekBar(this)
        countBar.max = 9
        countBar.progress = (settings.mailCount - 3).coerceIn(0, 9)
        box.addView(countBar)

        val note = TextView(this)
        note.text = "Google Account -> Security -> 2-Step Verification -> App passwords. " +
            "The password stays on this phone."
        note.textSize = 12f
        note.setTextColor(getColor(R.color.muted))
        note.setPadding(0, dp(10), 0, 0)
        box.addView(note)

        AlertDialog.Builder(this)
            .setTitle("Gmail")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                settings = settings.copy(
                    gmailUser = userEdit.text.toString().trim(),
                    gmailPassword = passwordEdit.text.toString().replace(" ", "").trim(),
                    mailCount = countBar.progress + 3,
                )
                ChatStore.saveSettings(this, settings)
                Toast.makeText(this, "Gmail saved.", Toast.LENGTH_SHORT).show()
                build()
            }
            .setNeutralButton("Test") { _, _ ->
                testGmail(
                    userEdit.text.toString().trim(),
                    passwordEdit.text.toString().replace(" ", "").trim(),
                )
            }
            .setNegativeButton("Clear") { _, _ ->
                settings = settings.copy(gmailUser = "", gmailPassword = "")
                ChatStore.saveSettings(this, settings)
                Toast.makeText(this, "Gmail removed.", Toast.LENGTH_SHORT).show()
                build()
            }
            .show()
    }

    private fun testGmail(user: String, password: String) {
        if (user.isBlank() || password.isBlank()) {
            Toast.makeText(this, "Type the address and the app password first.", Toast.LENGTH_LONG)
                .show()
            return
        }
        Toast.makeText(this, "Testing...", Toast.LENGTH_SHORT).show()
        worker.execute {
            val message = try {
                val mails = GmailClient(user, password).fetchRecent(1)
                if (mails.isEmpty()) "The login works. The inbox has no email."
                else "The login works. Newest: ${mails.first().subject}"
            } catch (error: Exception) {
                error.message ?: "Gmail did not answer."
            }
            main.post { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
        }
    }

    // ---------- music app ----------

    private fun showMusicDialog() {
        val apps = MusicLauncher.APPS
        val labels = apps.map { app ->
            val installed = MusicLauncher.isInstalled(this, app)
            when {
                app.key == "this" -> app.label
                installed -> app.label
                else -> "${app.label} (not on this phone)"
            }
        }.toTypedArray()
        val checked = apps.indexOfFirst { it.key == settings.musicApp }.coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle("Where should the music play?")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                settings = settings.copy(musicApp = apps[which].key)
                ChatStore.saveSettings(this, settings)
                dialog.dismiss()
                build()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------- small view helpers ----------

    private fun sectionTitle(text: String): TextView {
        val view = TextView(this)
        view.text = text
        view.textSize = 11f
        view.letterSpacing = 0.16f
        view.setTextColor(getColor(R.color.muted))
        view.setPadding(dp(4), dp(22), 0, dp(10))
        return view
    }

    private fun card(): LinearLayout {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setBackgroundResource(R.drawable.card_bg)
        box.setPadding(dp(16), dp(14), dp(16), dp(16))
        return box
    }

    private fun label(text: String): TextView {
        val view = TextView(this)
        view.text = text
        view.textSize = 12f
        view.setTextColor(getColor(R.color.muted))
        view.setPadding(0, dp(12), 0, dp(4))
        return view
    }

    private fun value(text: String): TextView {
        val view = TextView(this)
        view.text = text
        view.textSize = 14f
        view.setTextColor(getColor(R.color.text))
        return view
    }

    private fun appCard(
        iconRes: Int,
        tintRes: Int,
        title: String,
        subtitle: String,
        state: String,
        stateColorRes: Int,
        action: String,
        onClick: () -> Unit,
    ): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setBackgroundResource(R.drawable.card_bg)
        row.setPadding(dp(14), dp(14), dp(14), dp(14))
        val rowParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        rowParams.bottomMargin = dp(10)
        row.layoutParams = rowParams

        val iconBox = LinearLayout(this)
        iconBox.background = getDrawable(R.drawable.icon_bg)
        iconBox.gravity = Gravity.CENTER
        val icon = ImageView(this)
        icon.setImageResource(iconRes)
        icon.setColorFilter(getColor(tintRes))
        iconBox.addView(icon, LinearLayout.LayoutParams(dp(24), dp(24)))
        row.addView(iconBox, LinearLayout.LayoutParams(dp(46), dp(46)))

        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        val name = TextView(this)
        name.text = title
        name.textSize = 16f
        name.setTextColor(getColor(R.color.text))
        texts.addView(name)
        val sub = TextView(this)
        sub.text = subtitle
        sub.textSize = 12f
        sub.setTextColor(getColor(R.color.muted))
        texts.addView(sub)
        val stateView = TextView(this)
        stateView.text = state
        stateView.textSize = 11f
        stateView.setTextColor(getColor(stateColorRes))
        stateView.setPadding(0, dp(4), 0, 0)
        texts.addView(stateView)
        val textParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        textParams.leftMargin = dp(12)
        row.addView(texts, textParams)

        val button = TextView(this)
        button.text = action
        button.textSize = 13f
        button.setTextColor(getColor(R.color.accent))
        button.setPadding(dp(10), dp(8), dp(4), dp(8))
        row.addView(button)

        row.setOnClickListener { onClick() }
        return row
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
