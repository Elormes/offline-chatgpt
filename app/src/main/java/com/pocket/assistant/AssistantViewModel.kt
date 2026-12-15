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
     * The keyword table runs first and costs nothing. If nothing matches and
     * a model is loaded, Gemma picks a command from the same table. If Gemma
     * finds no command, the sentence is answered as a question.
     */
    fun submit(text: String) {
        if (text.isBlank()) return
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
                // A sentence with a question mark is a question, not a command.
                if (!text.trim().endsWith("?")) {
                    val command = routeWithGemma(text)
                    if (command != null) {
                        handleCommand(command)
                        return@launch
                    }
                }
                val hits = notes.search(text, 3)
                val contextText = hits.joinToString("\n\n") { "[${it.file}]\n${it.text}" }
                val system = "You are my private phone assistant. " +
                    "Answer in one to three short sentences. Use simple English. " +
                    "If the notes do not contain the answer, say that you do not know."
                val prompt = if (contextText.isBlank()) {
                    text
                } else {
                    "My notes:\n$contextText\n\nQuestion: $text"
                }
                _answer.value = llm.answer(prompt, system)
                addLog("Answered.")
            } catch (e: Exception) {
                _answer.value = "Error: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    /** Asks Gemma to pick one command from the table and fill its fields. */
    private suspend fun routeWithGemma(text: String): Command? {
        val prompt = buildString {
            appendLine("Commands:")
            for (spec in CommandSpecs.all) {
                if (spec.id == ASK_ID) continue
                val fields = if (spec.fields.isEmpty()) "" else " Fields: ${spec.fields.joinToString(", ")}."
                appendLine(
                    "- ${spec.id}: ${spec.detail}$fields " +
                        "Example: ${spec.examples.firstOrNull().orEmpty()}"
                )
            }
            appendLine("If no command fits, use {\"id\":\"none\"}.")
            appendLine("Sentence: \"$text\"")
            append("JSON:")
        }
        val raw = llm.answer(prompt, ROUTER_SYSTEM, temperature = 0.1)
        val fields = RouterReply.parse(raw) ?: return null
        val id = fields["id"]?.lowercase() ?: return null
        if (id == "none") return null
        return CommandSpecs.byId(id)?.fromArgs(fields)
    }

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
        const val ASK_ID = "ask"
        const val ROUTER_SYSTEM =
            "You turn one phone command into JSON. Use only the ids from the list. " +
                "Answer with JSON only. No other words."
    }
}
