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
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var messagesBox: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var sendButton: Button
    private lateinit var stopButton: Button

    private val engine = LlamaEngine()
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private var settings = Settings()
    private val history = mutableListOf<Message>()

    private var modelReady = false
    private var busy = false
    private var streamingView: TextView? = null
    private var repaintQueued = false
    private val answerText = StringBuilder()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = ChatStore.loadSettings(this)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.status)
        messagesBox = findViewById(R.id.messages)
        scroll = findViewById(R.id.scroll)
        input = findViewById(R.id.input)
        sendButton = findViewById(R.id.send)
        stopButton = findViewById(R.id.stop)

        input.setRawInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        sendButton.setOnClickListener { send() }
        stopButton.setOnClickListener { engine.stop() }
        findViewById<Button>(R.id.menu).setOnClickListener { showMenu(it) }

        for (message in ChatStore.loadMessages(this)) {
            history.add(message)
            addBubble(message.role, message.content)
        }
        setBusy(false)
        prepareModel()
    }

    override fun onDestroy() {
        engine.close()
        worker.shutdownNow()
        super.onDestroy()
    }

    // ---------- model ----------

    private fun prepareModel() {
        setStatus("Preparing the model...", R.color.muted)
        worker.execute {
            try {
                val file = if (ModelInstaller.isReady(this)) {
                    ModelInstaller.modelFile(this)
                } else {
                    ModelInstaller.install(this) { copied, total ->
                        val percent = if (total > 0) (copied * 100 / total).toInt() else 0
                        if (copied == total || percent % 10 == 0) {
                            main.post { setStatus("Copying the model: $percent%", R.color.muted) }
                        }
                    }
                }

                main.post { setStatus("Loading the model...", R.color.muted) }
                val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
                val loaded = engine.load(file.absolutePath, settings.contextSize, threads)

                main.post {
                    modelReady = loaded
                    if (loaded) {
                        setStatus("Ready \u00b7 ${settings.contextSize} tokens \u00b7 offline", R.color.ok)
                    } else {
                        setStatus("The model file cannot be loaded.", R.color.bad)
                    }
                }
            } catch (error: Throwable) {
                main.post { setStatus(error.message ?: "Model setup failed.", R.color.bad) }
            }
        }
    }

    // ---------- chat ----------

    private fun send() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        if (!modelReady) {
            Toast.makeText(this, "The model is still loading.", Toast.LENGTH_SHORT).show()
            return
        }
        if (busy) return

        input.setText("")
        history.add(Message("user", text))
        ChatStore.saveMessages(this, history)
        addBubble("user", text)

        val view = addBubble("assistant", "")
        streamingView = view
        answerText.setLength(0)
        setBusy(true)

        val request = ArrayList<Message>()
        if (settings.systemPrompt.isNotBlank()) {
            request.add(Message("system", settings.systemPrompt.trim()))
        }
        request.addAll(recentHistory())

        worker.execute {
            val code = engine.chat(
                messages = request,
                maxTokens = settings.maxTokens,
                temperature = settings.temperature,
                topP = 0.95f,
            ) { piece ->
                answerText.append(piece)
                if (!repaintQueued) {
                    repaintQueued = true
                    main.post {
                        repaintQueued = false
                        streamingView?.text = answerText.toString()
                        if (isNearBottom()) scrollDown()
                    }
                }
            }

            main.post {
                val answer = answerText.toString().trim()
                val view2 = streamingView
                streamingView = null
                setBusy(false)

                when {
                    answer.isNotEmpty() -> {
                        view2?.text = answer
                        history.add(Message("assistant", answer))
                        ChatStore.saveMessages(this, history)
                    }
                    code == -1 -> view2?.text = "The model stopped with an error. Try a shorter reply."
                    code == 1 -> view2?.text = "(stopped)"
                    else -> view2?.text = "(no answer)"
                }
                scrollDown()
            }
        }
    }

    /** Keeps the oldest messages out when the context would be full. */
    private fun recentHistory(): List<Message> {
        val budget = settings.contextSize * 3
        val kept = ArrayDeque<Message>()
        var used = 0
        for (message in history.asReversed()) {
            used += message.content.length
            if (used > budget && kept.isNotEmpty()) break
            kept.addFirst(message)
        }
        return kept.toList()
    }

    // ---------- views ----------

    private fun addBubble(role: String, text: String): TextView {
        val bubble = TextView(this)
        bubble.text = text
        bubble.textSize = 15.5f
        bubble.setTextColor(getColor(R.color.text))
        bubble.setPadding(dp(13), dp(10), dp(13), dp(10))
        bubble.setTextIsSelectable(true)
        bubble.maxWidth = (resources.displayMetrics.widthPixels * 0.86).toInt()
        bubble.setBackgroundResource(
            if (role == "user") R.drawable.bubble_user else R.drawable.bubble_model
        )

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(dp(12), dp(4), dp(12), dp(4))
        row.gravity = if (role == "user") Gravity.END else Gravity.START
        row.addView(bubble, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        messagesBox.addView(row)
        scrollDown()
        return bubble
    }

    private fun setBusy(value: Boolean) {
        busy = value
        sendButton.visibility = if (value) View.GONE else View.VISIBLE
        stopButton.visibility = if (value) View.VISIBLE else View.GONE
        input.isEnabled = !value
    }

    private fun setStatus(text: String, colorRes: Int) {
        statusText.text = text
        statusText.setTextColor(getColor(colorRes))
    }

    private fun isNearBottom(): Boolean {
        val bottom = scroll.scrollY + scroll.height
        return scroll.height == 0 || bottom >= messagesBox.height - dp(160)
    }

    private fun scrollDown() {
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    // ---------- menu and settings ----------

    private fun showMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, "New chat")
        popup.menu.add(0, 2, 1, "Settings")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> newChat()
                2 -> showSettings()
            }
            true
        }
        popup.show()
    }

    private fun newChat() {
        if (busy) engine.stop()
        history.clear()
        ChatStore.clearMessages(this)
        messagesBox.removeAllViews()
        setStatus("New chat \u00b7 offline", R.color.ok)
    }

    private fun showSettings() {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)

        box.addView(label("System prompt"))
        val promptEdit = EditText(this)
        promptEdit.setText(settings.systemPrompt)
        promptEdit.minLines = 3
        promptEdit.gravity = Gravity.TOP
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
        box.addView(longContext)

        AlertDialog.Builder(this)
            .setTitle("Settings")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val updated = settings.copy(
                    systemPrompt = promptEdit.text.toString(),
                    temperature = (temperatureBar.progress / 10f).coerceIn(0f, 1.5f),
                    maxTokens = (tokensBar.progress * 128).coerceAtLeast(128),
                    contextSize = if (longContext.isChecked) 4096 else 2048,
                )
                ChatStore.saveSettings(this, updated)
                val needsRestart = updated.contextSize != settings.contextSize
                settings = updated
                if (needsRestart) {
                    setStatus("Restart the app to change the memory size.", R.color.warn)
                }
            }
            .setNeutralButton("Reset") { _, _ ->
                settings = Settings()
                ChatStore.saveSettings(this, settings)
                setStatus("Settings reset. Restart the app.", R.color.warn)
            }
            .show()
    }

    private fun label(text: String): TextView {
        val view = TextView(this)
        view.text = text
        view.textSize = 13f
        view.setTextColor(getColor(R.color.muted))
        view.setPadding(0, dp(12), 0, dp(4))
        return view
    }
}
