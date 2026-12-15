package com.pocket.assistant

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocket.assistant.core.AppSettings
import com.pocket.assistant.core.Command
import com.pocket.assistant.core.CommandParser
import com.pocket.assistant.core.CommandRunner
import com.pocket.assistant.core.CommandSpecs
import com.pocket.assistant.core.GmailClient
import com.pocket.assistant.core.Llm
import com.pocket.assistant.core.ModelState
import com.pocket.assistant.core.MusicLauncher
import com.pocket.assistant.core.NoteFile
import com.pocket.assistant.core.NoteStore
import com.pocket.assistant.core.RouterReply
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Pending(val command: Command, val description: String)

class AssistantViewModel(app: Application) : AndroidViewModel(app) {

    private val notes = NoteStore(app)
    private val runner = CommandRunner(app, notes)
    val llm = Llm(app)

    private val _pending = MutableStateFlow<Pending?>(null)
    val pending: StateFlow<Pending?> = _pending.asStateFlow()

    private val _answer = MutableStateFlow("")
    val answer: StateFlow<String> = _answer.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    private val _noteList = MutableStateFlow<List<NoteFile>>(emptyList())
    val noteList: StateFlow<List<NoteFile>> = _noteList.asStateFlow()

    private val _settings = MutableStateFlow(AppSettings.load(app))
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    val modelState: StateFlow<ModelState> = llm.state

    init {
        refreshNotes()
        autoLoadLastModel()
    }

    /** Loads the model that was loaded last time, so the user can ask at once. */
    private fun autoLoadLastModel() {
        val id = _settings.value.lastModelId
        if (id.isBlank()) return
        if (llm.state.value !is ModelState.Idle) return
        val option = Llm.OPTIONS.firstOrNull { it.id == id } ?: return
        if (isDownloaded(option)) llm.load(option)
    }

    fun isDownloaded(option: Llm.Option) = llm.isDownloaded(option)

    fun partMb(option: Llm.Option) = llm.partMb(option)

    /**
     * With a model loaded, the model reads the meaning of every sentence,
     * even a short one, and picks the command from the table. When the model
     * is sure, the command runs (risky ones ask for one tap first). When the
     * model is not sure, the app asks the user to confirm or say it again.
     *
     * With no model loaded, the keyword table still works for simple words.
     */
    fun submit(text: String) {
        if (text.isBlank()) return
        if (llm.state.value is ModelState.Ready) {
            handleQuestion(text)
            return
        }
        val direct = CommandParser.parse(text)
        if (direct !is Command.Ask) {
            handleCommand(direct)
            return
        }
        handleQuestion(text)
    }

    /** Runs simple commands at once. Others wait for the user to confirm. */
    private fun handleCommand(command: Command) {
        when {
            command is Command.Note -> {
                notes.add(command.text)
                refreshNotes()
                addLog("Note saved.")
            }
            isImmediate(command) -> runNow(command)
            else -> _pending.value = Pending(command, runner.describe(command))
        }
    }

    private fun isImmediate(command: Command): Boolean = when (command) {
        Command.Battery,
        Command.MusicPause,
        Command.MusicResume,
        Command.MusicNext,
        Command.MusicPrevious,
        Command.MusicStop,
        is Command.Mail -> true
        else -> false
    }

    private fun runNow(command: Command) {
        viewModelScope.launch {
            val line = withContext(Dispatchers.IO) { runner.run(command) }
            addLog(line)
        }
    }

    fun confirm() {
        val item = _pending.value ?: return
        _pending.value = null
        runNow(item.command)
    }

    fun cancel() {
        _pending.value = null
    }

    fun ask(question: String) {
        handleQuestion(question)
    }

    private fun handleQuestion(text: String) {
        if (text.isBlank()) return
        if (llm.state.value !is ModelState.Ready) {
            _answer.value = "Load a model first. Open the Model tab."
            return
        }
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            _answer.value = ""
            try {
                when (val routed = routeWithGemma(text)) {
                    is Routed.Pick -> handleRouted(routed.command, routed.confidence)
                    is Routed.Unclear -> fallbackToKeywords(text)
                    Routed.Broken -> fallbackToKeywords(text)
                }
            } catch (e: Exception) {
                _answer.value = "Error: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    /** What the model picked, and how sure it is about it. */
    private sealed interface Routed {
        data class Pick(val command: Command, val confidence: Double) : Routed
        data class Unclear(val confidence: Double) : Routed
        data object Broken : Routed
    }

    /**
     * A low score means a guess. Then the app does not act at once: it shows
     * the guess and waits for a tap on "Do it", or for the user to say it
     * again with other words. Questions with a low score get a short "say it
     * again" note instead of an answer.
     */
    private suspend fun handleRouted(command: Command, confidence: Double) {
        if (confidence <= LOW_CONFIDENCE) {
            if (command is Command.Ask) {
                _answer.value = "I am not sure what you want. Please say it again with more words."
            } else {
                _pending.value = Pending(
                    command,
                    "I am not sure what you want (${percent(confidence)}% chance). " +
                        "Do you mean: ${runner.describe(command)}"
                )
            }
            return
        }
        if (command is Command.Ask) {
            answerQuestion(command.question)
            return
        }
        val ready = if (command is Command.Play) pickSong(command) else command
        handleCommand(ready)
    }

    /** The model gave no usable command. Simple key words still work. */
    private suspend fun fallbackToKeywords(text: String) {
        val direct = CommandParser.parse(text)
        if (direct !is Command.Ask) {
            val ready = if (direct is Command.Play) pickSong(direct) else direct
            handleCommand(ready)
            return
        }
        answerQuestion(text)
    }

    /**
     * Asks Gemma for one real song that fits the music request, so "play
     * Halloween music" searches the music app for a Halloween song instead
     * of just the words. Returns the same command when Gemma cannot name one.
     */
    private suspend fun pickSong(play: Command.Play): Command.Play {
        if (play.title.isNotBlank()) return play
        val prompt = buildString {
            appendLine("The user asked their phone to play: \"${play.query}\"")
            appendLine("Pick one real, famous song that fits the request.")
            appendLine("If the request names a mood, a season, or an event (for example Halloween, Christmas, a workout), pick a famous song that fits it.")
            appendLine("If the user names a song, keep that song.")
            appendLine("Answer with one JSON object only, like {\"title\":\"Thriller\",\"artist\":\"Michael Jackson\"}.")
            appendLine("If you do not know a fitting song, use {\"search\":\"short search words\"}.")
            append("JSON:")
        }
        val raw = try {
            llm.answer(prompt, MUSIC_SYSTEM, temperature = 0.3)
        } catch (e: Exception) {
            return play
        }
        val fields = RouterReply.parse(raw) ?: return play
        val title = fields["title"]?.trim().orEmpty()
        val artist = fields["artist"]?.trim().orEmpty()
        val search = fields["search"]?.trim().orEmpty()
        return when {
            title.isNotEmpty() -> play.copy(title = title.take(80), artist = artist.take(80))
            search.isNotEmpty() -> play.copy(title = search.take(80))
            else -> play
        }
    }

    /** Answers a question with Gemma, with the best notes as context. */
    private suspend fun answerQuestion(question: String) {
        if (question.isBlank()) {
            _answer.value = "I am not sure what you want. Please say it again with more words."
            return
        }
        val hits = notes.search(question, 3)
        val contextText = hits.joinToString("\n\n") { "[${it.file}]\n${it.text}" }
        val system = "You are my private phone assistant. " +
            "Answer in one to three short sentences. Use simple English. " +
            "If the notes do not contain the answer, say that you do not know."
        val prompt = if (contextText.isBlank()) {
            question
        } else {
            "My notes:\n$contextText\n\nQuestion: $question"
        }
        _answer.value = llm.answer(prompt, system)
        addLog("Answered.")
    }

    /** Asks Gemma what the user wants, which fields fit, and how sure it is. */
    private suspend fun routeWithGemma(text: String): Routed {
        val prompt = buildString {
            appendLine("You pick one phone command for the user's sentence. The user may use any words.")
            appendLine("Think about what the user wants to do, not the exact words.")
            appendLine("Commands:")
            for (spec in CommandSpecs.all) {
                val fields = if (spec.fields.isEmpty()) "" else " Fields: ${spec.fields.joinToString(", ")}."
                appendLine(
                    "- ${spec.id}: ${spec.detail}$fields " +
                        "Example: ${spec.examples.firstOrNull().orEmpty()}"
                )
            }
            appendLine("Rules:")
            appendLine("- Answer with one JSON object only. No other words.")
            appendLine("- Use only the ids from the list.")
            appendLine("- confidence is a number from 0 to 1: how sure you are that this is the right command.")
            appendLine("- Use 0.9 when the meaning is clear. Use 0.2 or less when you guess.")
            appendLine("- If no command fits, use {\"id\":\"none\",\"confidence\":0}.")
            appendLine("- Example: {\"id\":\"alarm\",\"hour\":6,\"minute\":30,\"confidence\":0.95}")
            appendLine("Sentence: \"$text\"")
            append("JSON:")
        }
        val raw = llm.answer(prompt, ROUTER_SYSTEM, temperature = 0.1)
        val fields = RouterReply.parse(raw) ?: return Routed.Broken
        val id = fields["id"]?.trim()?.lowercase().orEmpty()
        val confidence = RouterReply.confidence(fields)
        if (id.isEmpty() || id == "none") return Routed.Unclear(confidence)
        val spec = CommandSpecs.byId(id) ?: return Routed.Unclear(confidence)
        val command = spec.fromArgs(fields) ?: return Routed.Unclear(confidence)
        return Routed.Pick(command, confidence)
    }

    private fun percent(value: Double): Int = (value * 100).toInt().coerceIn(0, 100)

    fun clearAnswer() {
        _answer.value = ""
    }

    fun refreshNotes() {
        _noteList.value = notes.list()
    }

    fun addNote(text: String) {
        if (text.isBlank()) return
        notes.add(text)
        refreshNotes()
        addLog("Note saved.")
    }

    fun deleteNote(name: String) {
        notes.delete(name)
        refreshNotes()
    }

    fun importNote(uri: Uri) {
        val name = notes.import(uri)
        refreshNotes()
        addLog(if (name != null) "Imported $name." else "Import failed.")
    }

    fun downloadModel(option: Llm.Option) = llm.download(option)

    fun loadModel(option: Llm.Option) {
        if (_settings.value.lastModelId != option.id) {
            updateSettings(_settings.value.copy(lastModelId = option.id))
        }
        llm.load(option)
    }

    fun deleteModel(option: Llm.Option) {
        if (_settings.value.lastModelId == option.id) {
            updateSettings(_settings.value.copy(lastModelId = ""))
        }
        llm.delete(option)
    }

    // ---------- settings ----------

    private fun updateSettings(next: AppSettings) {
        AppSettings.save(getApplication(), next)
        _settings.value = next
        runner.settings = next
    }

    fun saveGmail(user: String, password: String) {
        val next = _settings.value.copy(
            gmailUser = user.trim(),
            gmailPassword = password.replace(" ", "").trim()
        )
        updateSettings(next)
        addLog(if (next.gmailReady) "Gmail saved for ${next.gmailUser}." else "Gmail is not set.")
    }

    fun clearGmail() {
        updateSettings(_settings.value.copy(gmailUser = "", gmailPassword = ""))
        addLog("Gmail removed.")
    }

    fun testGmail() {
        val current = _settings.value
        if (!current.gmailReady) {
            addLog("Type the Gmail address and app password first.")
            return
        }
        viewModelScope.launch {
            val line = withContext(Dispatchers.IO) {
                try {
                    val mails = GmailClient(current.gmailUser, current.gmailPassword).fetchRecent(1)
                    if (mails.isEmpty()) "Gmail works. The inbox has no email."
                    else "Gmail works. Newest: ${mails.first().subject}"
                } catch (e: Exception) {
                    e.message ?: "Gmail did not answer."
                }
            }
            addLog(line)
        }
    }

    fun setMusicApp(key: String) {
        updateSettings(_settings.value.copy(musicApp = key))
        val label = if (key == "auto") "Auto" else MusicLauncher.byKey(key).label
        addLog("Music app: $label.")
    }

    private fun addLog(line: String) {
        _log.value = (listOf(line) + _log.value).take(30)
    }

    override fun onCleared() {
        llm.close()
    }

    private companion object {
        /** At or below this, the model is guessing. The app asks first. */
        const val LOW_CONFIDENCE = 0.2

        const val ROUTER_SYSTEM =
            "You are the intent router of a phone assistant. " +
                "Read the sentence, find what the user wants, and answer with one JSON object only. " +
                "No other words."

        const val MUSIC_SYSTEM =
            "You pick one song for a music app. Answer with one JSON object only. No other words."
    }
}
