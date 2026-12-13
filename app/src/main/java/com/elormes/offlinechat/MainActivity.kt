package com.elormes.offlinechat

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var messagesBox: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var welcome: LinearLayout
    private lateinit var input: EditText
    private lateinit var sendButton: ImageButton
    private lateinit var stopButton: ImageButton
    private lateinit var tileMailState: TextView
    private lateinit var tileMusicState: TextView

    private val engine = LlamaEngine()
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private var settings = Settings()
    private val history = mutableListOf<Message>()
    private var lastMails: List<Mail> = emptyList()

    private var modelReady = false
    private var busy = false
    private var nowPause: ImageButton? = null
    private var nowIsPlaying = true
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
        welcome = findViewById(R.id.welcome)
        input = findViewById(R.id.input)
        sendButton = findViewById(R.id.send)
        stopButton = findViewById(R.id.stop)
        tileMailState = findViewById(R.id.tileMailState)
        tileMusicState = findViewById(R.id.tileMusicState)

        input.setRawInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        sendButton.setOnClickListener { send() }
        stopButton.setOnClickListener { engine.stop() }
        findViewById<ImageButton>(R.id.menu).setOnClickListener { showMenu(it) }

        for (chipId in listOf(R.id.chip1, R.id.chip2, R.id.chip3)) {
            val chip = findViewById<TextView>(chipId)
            chip.setOnClickListener {
                if (chipId == R.id.chip3) {
                    openSettings()
                } else {
                    sendText(chip.text.toString())
                }
            }
        }

        // The three apps on the home row.
        findViewById<View>(R.id.tileMail).setOnClickListener {
            sendText(getString(R.string.example_mail))
        }
        findViewById<View>(R.id.tileMusic).setOnClickListener { sendText("Play music") }
        findViewById<View>(R.id.tileSettings).setOnClickListener { openSettings() }
        refreshTiles()

        for (message in ChatStore.loadMessages(this)) {
            history.add(message)
            addBubble(message.role, message.content)
        }
        setBusy(false)
        prepareModel()
    }

    override fun onResume() {
        super.onResume()
        // Settings may have changed the music app or the Gmail account.
        settings = ChatStore.loadSettings(this)
        refreshTiles()
    }

    /** Shows who is connected on the mail and music tiles. */
    private fun refreshTiles() {
        tileMailState.text =
            if (settings.gmailUser.isBlank()) getString(R.string.not_connected)
            else settings.gmailUser
        val app = MusicLauncher.byKey(settings.musicApp)
        tileMusicState.text = if (app.key == "this") "Built-in player" else app.label
    }

    /** Puts a suggestion in the composer and sends it. */
    private fun sendText(text: String) {
        if (busy) return
        input.setText(text)
        input.setSelection(text.length)
        send()
    }

    override fun onDestroy() {
        engine.close()
        worker.shutdownNow()
        MusicPlayer.stop()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_MUSIC) return
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        Toast.makeText(
            this,
            if (granted) "Music access on. Send the message again."
            else "No music access. Allow it in the phone settings.",
            Toast.LENGTH_LONG,
        ).show()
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
                val threads = bestThreads()
                // Reading the question uses every core. The answer uses the
                // fast cores only, because the slow cores make it slower.
                val batchThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
                val loaded = engine.load(file.absolutePath, settings.contextSize, threads, batchThreads)

                main.post {
                    modelReady = loaded
                    if (loaded) {
                        setStatus(
                            "Ready \u00b7 ${settings.contextSize} tokens \u00b7 $threads/$batchThreads threads",
                            R.color.ok,
                        )
                    } else {
                        setStatus("The model file cannot be loaded.", R.color.bad)
                    }
                }
            } catch (error: Throwable) {
                main.post { setStatus(error.message ?: "Model setup failed.", R.color.bad) }
            }
        }
    }

    /**
     * Uses the fast cores only. A phone that adds the slow little cores to the
     * work gets fewer tokens per second, not more.
     */
    private fun bestThreads(): Int {
        val cores = Runtime.getRuntime().availableProcessors()
        val speeds = (0 until cores).map { core ->
            try {
                File("/sys/devices/system/cpu/cpu$core/cpufreq/cpuinfo_max_freq")
                    .readText().trim().toLong()
            } catch (error: Exception) {
                0L
            }
        }
        val fastest = speeds.maxOrNull() ?: 0L
        if (fastest <= 0L) return cores.coerceIn(2, 4)
        val fast = speeds.count { it >= fastest * 85 / 100 }
        return fast.coerceIn(2, 6).coerceAtMost(cores)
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

        val command = Assistant.parse(text)
        if (command is Assistant.Command.Play && settings.musicApp == "this" &&
            !MusicPlayer.hasPermission(this)
        ) {
            requestPermissions(MusicPlayer.permissions(), REQUEST_MUSIC)
            Toast.makeText(this, "Allow music access, then send the message again.", Toast.LENGTH_LONG)
                .show()
            return
        }

        input.setText("")
        history.add(Message("user", text))
        ChatStore.saveMessages(this, history)
        addBubble("user", text)

        streamingView = addBubble("assistant", "")
        answerText.setLength(0)
        setBusy(true)

        when (command) {
            is Assistant.Command.Play -> startPlay(command.query)
            Assistant.Command.Pause -> mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE, "Paused.")
            Assistant.Command.Resume -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY, "Playing.")
            Assistant.Command.Next -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT, "Next song.")
            Assistant.Command.Previous -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "Previous song.")
            Assistant.Command.Stop -> mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE, "Music stopped.")
            else -> worker.execute { runTurn(command) }
        }
    }

    /** Runs one chat turn on the worker thread. */
    private fun runTurn(command: Assistant.Command?) {
        when (command) {
            is Assistant.Command.Mail -> readMail(command.unreadOnly)
            is Assistant.Command.Mark -> markMail(command.read, command.target)
            is Assistant.Command.Delete -> deleteMail(command.target)
            is Assistant.Command.Send -> draftMail(command)
            else -> streamAnswer(null)
        }
    }

    // ---------- music ----------

    /**
     * Plays a named song, or a song of the named mood. A name the app does
     * not know goes to the music app as a search.
     */
    private fun startPlay(query: String) {
        val app = MusicLauncher.byKey(settings.musicApp)
        if (app.key == "this") {
            worker.execute { playLocal(query) }
            return
        }

        val pick = SongPicker.pick(query)
        val title = if (pick.song != null) pick.title
        else query.trim().replaceFirstChar { it.uppercase() }.ifBlank { "music" }
        val artist = pick.artist

        if (!MusicLauncher.play(this, app, title, artist)) {
            finish(
                "${app.label} did not open. Is it on this phone? " +
                    "You can pick another music app in Settings."
            )
            return
        }

        finish(
            when {
                pick.song != null && pick.mood != null ->
                    "Here is a ${pick.mood} song: $title by $artist."
                pick.song != null -> "Playing $title by $artist on ${app.label}."
                else -> "I searched ${app.label} for \"$title\". Pick the song there."
            }
        )
        showNowPlaying(title, artist, app.label)
    }

    /** The song card in the chat, with media buttons that work on any app. */
    private fun showNowPlaying(title: String, artist: String, appLabel: String) {
        val card = layoutInflater.inflate(R.layout.item_now_playing, messagesBox, false)
        card.findViewById<TextView>(R.id.npTitle).text = title
        val artistView = card.findViewById<TextView>(R.id.npArtist)
        if (artist.isBlank()) {
            artistView.visibility = View.GONE
        } else {
            artistView.text = artist
        }
        card.findViewById<TextView>(R.id.npApp).text = appLabel

        val pause = card.findViewById<ImageButton>(R.id.npPause)
        pause.tag = true
        pause.setOnClickListener {
            val playing = pause.tag as? Boolean ?: true
            musicControl(if (playing) KeyEvent.KEYCODE_MEDIA_PAUSE else KeyEvent.KEYCODE_MEDIA_PLAY)
        }
        card.findViewById<ImageButton>(R.id.npPrev).setOnClickListener {
            musicControl(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        }
        card.findViewById<ImageButton>(R.id.npNext).setOnClickListener {
            musicControl(KeyEvent.KEYCODE_MEDIA_NEXT)
        }

        messagesBox.addView(card)
        nowPause = pause
        nowIsPlaying = true
        scrollDown()
    }

    /** Sets the play/pause icon on the newest song card. */
    private fun setNowPlaying(playing: Boolean) {
        nowIsPlaying = playing
        nowPause?.tag = playing
        nowPause?.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
    }

    /** Sends one media button, to this app's player or to the music app. */
    private fun musicControl(keyCode: Int) {
        if (settings.musicApp == "this") {
            worker.execute { localKey(keyCode) }
            return
        }
        MusicLauncher.sendKey(this, keyCode)
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE) setNowPlaying(false)
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY) setNowPlaying(true)
    }

    private fun mediaKey(keyCode: Int, text: String) {
        if (settings.musicApp == "this") {
            worker.execute {
                localKey(keyCode)
                val name = MusicPlayer.current?.label
                finish(if (name.isNullOrBlank()) text else "$text ${name}.")
            }
            return
        }
        MusicLauncher.sendKey(this, keyCode)
        finish(text)
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE) setNowPlaying(false)
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY) setNowPlaying(true)
    }

    /** One media button on the built-in player. Runs on the worker thread. */
    private fun localKey(keyCode: Int) {
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PAUSE -> MusicPlayer.pause()
            KeyEvent.KEYCODE_MEDIA_PLAY -> MusicPlayer.resume()
            KeyEvent.KEYCODE_MEDIA_NEXT -> MusicPlayer.next(this)
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> MusicPlayer.previous(this)
        }
        val playing = keyCode != KeyEvent.KEYCODE_MEDIA_PAUSE
        main.post { setNowPlaying(playing) }
    }

    /** The built-in player, used when the user picks "This app". */
    private fun playLocal(query: String) {
        val all = MusicPlayer.tracks(this)
        if (all.isEmpty()) {
            finish("I found no music on this phone.")
            return
        }
        var songs = if (Assistant.isAnyMusic(query)) all else Assistant.match(all, query)
        if (songs.isEmpty()) {
            finish("I found no song for \"$query\".")
            return
        }
        if (!Assistant.isAnyMusic(query)) songs = songs.take(1)
        if (!MusicPlayer.play(this, songs, 0)) {
            finish("The phone cannot play that file.")
            return
        }
        val track = MusicPlayer.current
        finish("Playing ${track?.label}.")
        if (track != null) {
            main.post { showNowPlaying(track.title, track.artist, "On this phone") }
        }
    }

    // ---------- mail ----------

    private fun gmail(): GmailClient {
        if (settings.gmailUser.isBlank() || settings.gmailPassword.isBlank()) {
            throw IllegalStateException("Connect Gmail first. Open Settings, then Gmail.")
        }
        return GmailClient(settings.gmailUser, settings.gmailPassword)
    }

    private fun readMail(unreadOnly: Boolean) {
        setStatusOnMain("Reading Gmail...", R.color.muted)
        val mails = try {
            gmail().fetchRecent(settings.mailCount, unreadOnly)
        } catch (error: Exception) {
            finish(error.message ?: "Gmail did not answer.")
            return
        }
        lastMails = mails
        if (mails.isEmpty()) {
            finish(if (unreadOnly) "You have no unread email." else "Your inbox is empty.")
            return
        }
        streamAnswer(Assistant.mailDigest(mails, unreadOnly))
    }

    private fun markMail(read: Boolean, target: Assistant.Target) {
        if (lastMails.isEmpty()) {
            finish("Read your email first. Say \"show me my emails\".")
            return
        }
        val picked = Assistant.pick(lastMails, target)
        if (picked.isEmpty()) {
            finish("I found no email for that.")
            return
        }
        try {
            for (mail in picked) {
                if (read) gmail().markRead(mail.uid) else gmail().markUnread(mail.uid)
            }
        } catch (error: Exception) {
            finish("Gmail error: ${error.message ?: "unknown"}")
            return
        }
        val ids = picked.map { it.uid }.toSet()
        lastMails = lastMails.map { if (it.uid in ids) it.copy(unread = !read) else it }
        val word = if (read) "read" else "not read"
        finish(if (picked.size == 1) "Marked it as $word." else "Marked ${picked.size} emails as $word.")
    }

    private fun deleteMail(target: Assistant.Target) {
        if (lastMails.isEmpty()) {
            finish("Read your email first. Say \"show me my emails\".")
            return
        }
        val picked = Assistant.pick(lastMails, target)
        if (picked.isEmpty()) {
            finish("I found no email for that.")
            return
        }
        val names = picked.joinToString("\n") { "\u2022 ${it.subject}\n  ${it.from}" }
        main.post {
            AlertDialog.Builder(this)
                .setTitle(
                    if (picked.size == 1) "Move this email to Trash?"
                    else "Move ${picked.size} emails to Trash?"
                )
                .setMessage(names)
                .setPositiveButton("Move to Trash") { _, _ ->
                    worker.execute {
                        try {
                            for (mail in picked) gmail().trash(mail.uid)
                            lastMails = lastMails.filter { mail -> picked.none { it.uid == mail.uid } }
                            finish("Moved ${picked.size} email(s) to Trash.")
                        } catch (error: Exception) {
                            finish("Gmail error: ${error.message ?: "unknown"}")
                        }
                    }
                }
                .setNegativeButton("Keep") { _, _ -> finish("Nothing was deleted.") }
                .show()
        }
    }

    private fun draftMail(command: Assistant.Command.Send) {
        var to = command.to
        var subject = ""
        var inReplyTo: String? = null
        var original = ""
        var originalFrom = ""

        if (command.replyTo != null) {
            val picked = Assistant.pick(lastMails, command.replyTo).firstOrNull()
            if (picked == null) {
                finish("Read your email first. Say \"show me my emails\".")
                return
            }
            to = addressOf(picked.from)
            subject = "Re: ${picked.subject}"
            inReplyTo = picked.messageId
            original = picked.preview
            originalFrom = picked.from
        }

        if (to.isBlank()) {
            finish("Tell me the address. For example: send an email to anna@example.com about lunch.")
            return
        }

        setStatusOnMain("Writing the email...", R.color.muted)
        val task = StringBuilder()
        task.append("Write one email to ").append(to).append(". ")
        if (command.about.isBlank()) {
            task.append("The topic is a short friendly message.")
        } else {
            task.append("The topic is: ").append(command.about).append(". ")
        }
        if (original.isNotBlank()) {
            task.append("This email answers a message from ").append(originalFrom)
                .append(", which says: ").append(original)
        }

        val raw = ask(
            listOf(
                Message("system", DRAFT_PROMPT),
                Message("user", task.toString()),
            ),
            maxTokens = 384,
        )
        val (draftSubject, draftBody) = parseDraft(raw)
        val finalSubject = if (subject.isNotBlank()) subject else draftSubject
        val name = if (inReplyTo != null) "your reply" else "the email"

        main.post {
            AlertDialog.Builder(this)
                .setTitle("Send $name?")
                .setMessage(
                    "To: $to\nSubject: $finalSubject\n\n" +
                        if (draftBody.length > 600) draftBody.take(600) + "..." else draftBody
                )
                .setPositiveButton("Send") { _, _ ->
                    worker.execute {
                        try {
                            gmail().send(to, finalSubject, draftBody, inReplyTo)
                            finish("Email sent to $to.")
                        } catch (error: Exception) {
                            finish("Gmail error: ${error.message ?: "unknown"}")
                        }
                    }
                }
                .setNegativeButton("Cancel") { _, _ -> finish("The email was not sent.") }
                .show()
        }
    }

    private fun addressOf(from: String): String =
        Regex("<([^>]+)>").find(from)?.groupValues?.get(1) ?: from.trim()

    private fun parseDraft(raw: String): Pair<String, String> {
        val lines = raw.replace("\r\n", "\n").trim().split("\n")
        var subject = "A message from your assistant"
        var bodyStart = 0
        for ((index, line) in lines.withIndex()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("Subject:", ignoreCase = true)) {
                subject = trimmed.substringAfter(':').trim().ifBlank { subject }
                bodyStart = index + 1
                break
            }
        }
        var body = lines.drop(bodyStart).joinToString("\n").trim()
        if (body.isBlank()) body = raw.trim()
        return subject.take(120) to body
    }

    // ---------- model answers ----------

    /** One answer from the model. Blocks. Used for email drafts. */
    private fun ask(messages: List<Message>, maxTokens: Int): String {
        val text = StringBuilder()
        engine.chat(messages, maxTokens, settings.temperature, 0.95f) { text.append(it) }
        return text.toString().trim()
    }

    /** Streams an answer into the open entry. Runs on the worker thread. */
    private fun streamAnswer(extraContext: String?) {
        val request = ArrayList<Message>()
        if (settings.systemPrompt.isNotBlank()) {
            request.add(Message("system", settings.systemPrompt.trim()))
        }
        if (!extraContext.isNullOrBlank()) {
            request.add(Message("system", extraContext))
        }
        request.addAll(recentHistory())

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

        val answer = answerText.toString().trim()
        when {
            answer.isNotEmpty() -> finish(answer, extraContext)
            code == -1 -> finish("The model stopped with an error. Try a shorter reply.")
            code == 1 -> finish("(stopped)")
            else -> finish("(no answer)")
        }
    }

    /** Shows the final text in the last entry and saves the chat. */
    private fun finish(text: String, context: String? = null) {
        main.post {
            val view = streamingView
            streamingView = null
            view?.text = text

            if (!context.isNullOrBlank()) history.add(Message("system", context))
            if (text.isNotEmpty()) history.add(Message("assistant", text))
            ChatStore.saveMessages(this, history)

            setBusy(false)
            setStatus("Ready \u00b7 offline chat", R.color.ok)
            scrollDown()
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

    /** One entry on the page: a small label, the text, the time, a thin rule. */
    private fun addBubble(role: String, text: String): TextView {
        welcome.visibility = View.GONE

        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.setPadding(dp(20), dp(14), dp(20), dp(12))

        val label = TextView(this)
        label.text = if (role == "user") "YOU" else "ASSISTANT"
        label.textSize = 10f
        label.letterSpacing = 0.16f
        label.setTextColor(getColor(if (role == "user") R.color.muted else R.color.accent))
        column.addView(label)

        val body = TextView(this)
        body.text = text
        body.textSize = 16f
        body.setTextColor(getColor(R.color.text))
        body.setLineSpacing(dp(3).toFloat(), 1f)
        body.setTextIsSelectable(true)
        column.addView(
            body,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        val time = TextView(this)
        time.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        time.textSize = 10f
        time.setTextColor(getColor(R.color.muted))
        time.setPadding(0, dp(5), 0, 0)
        column.addView(time)

        messagesBox.addView(column)

        val rule = View(this)
        rule.setBackgroundColor(getColor(R.color.line))
        val params = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
        params.leftMargin = dp(20)
        params.rightMargin = dp(20)
        messagesBox.addView(rule, params)

        scrollDown()
        return body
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

    private fun setStatusOnMain(text: String, colorRes: Int) {
        main.post { setStatus(text, colorRes) }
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

    // ---------- menu ----------

    private fun showMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, "New chat")
        popup.menu.add(0, 2, 1, "Settings and apps")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> newChat()
                2 -> openSettings()
            }
            true
        }
        popup.show()
    }

    private fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
    }

    private fun newChat() {
        if (busy) engine.stop()
        history.clear()
        lastMails = emptyList()
        ChatStore.clearMessages(this)
        messagesBox.removeAllViews()
        welcome.visibility = View.VISIBLE
        setStatus("New chat \u00b7 offline", R.color.ok)
    }

    companion object {
        private const val REQUEST_MUSIC = 71
        private const val DRAFT_PROMPT =
            "You write one email for the user. Answer with the subject line first, " +
                "starting with \"Subject: \", then one empty line, then the message. " +
                "Write nothing else. Keep the message under 120 words, and end with a short sign-off."
    }
}
