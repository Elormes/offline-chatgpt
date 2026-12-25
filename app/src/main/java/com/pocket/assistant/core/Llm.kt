package com.pocket.assistant.core

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * [Downloading] and [Loading] carry the model id, so one card can show a
 * progress bar while the other card stays still.
 */
sealed interface ModelState {
    data object Idle : ModelState
    data class Downloading(
        val id: String,
        val progress: Float,
        val doneMb: Int,
        val totalMb: Int
    ) : ModelState
    data class Loading(val id: String) : ModelState
    data class Ready(val modelId: String, val backend: String) : ModelState
    data class Error(val id: String?, val message: String) : ModelState
}

/**
 * Downloads one .litertlm model and keeps the LiteRT-LM engine loaded.
 *
 * The engine is created once and reused. Each question uses a fresh
 * conversation, so old chat text does not grow the memory use.
 *
 * Some phones let the GPU backend initialize but then fail on the first
 * message (no OpenCL library). In that case the engine is rebuilt on the
 * CPU once, and the same message runs again.
 *
 * A big download can stop on a weak Wi-Fi link. The bytes already on the
 * phone go to a .part file. The next download asks the server for the
 * missing bytes only. A finished file gets a small .ok note with its size,
 * so a short file is never taken for a full one.
 */
class Llm(private val context: Context) {

    data class Option(val id: String, val label: String, val url: String, val sizeMb: Int)

    companion object {
        val GEMMA = Option(
            id = "gemma-4-e2b",
            label = "Gemma 4 E2B (2.5 GB, best)",
            url = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
            sizeMb = 2481
        )
        val QWEN = Option(
            id = "qwen3-0.6b",
            label = "Qwen3 0.6B (0.6 GB, fastest)",
            url = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm",
            sizeMb = 613
        )
        val OPTIONS = listOf(GEMMA, QWEN)

        private const val OK = ".ok"
        private const val TRIES = 3
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var engine: Engine? = null
    private var backendName: String = "CPU"
    private var loadedOption: Option? = null

    private val _state = MutableStateFlow<ModelState>(ModelState.Idle)
    val state: StateFlow<ModelState> = _state.asStateFlow()

    fun file(option: Option): File = File(context.filesDir, "model-${option.id}.litertlm")

    private fun partFile(option: Option): File = File(file(option).path + ".part")

    private fun okFile(option: Option): File = File(file(option).path + OK)

    /** True only when the file is here and its size was checked after the download. */
    fun isDownloaded(option: Option): Boolean {
        val f = file(option)
        if (!f.exists() || f.length() < option.sizeMb * 900_000L) return false
        val ok = okFile(option)
        if (!ok.exists()) return false
        return ok.readText().trim() == f.length().toString()
    }

    /** Size of a stopped download in MB. Zero when there is none. */
    fun partMb(option: Option): Int {
        val part = partFile(option)
        return if (part.exists()) (part.length() / 1_000_000).toInt() else 0
    }

    fun download(option: Option) {
        if (_state.value is ModelState.Downloading) return
        scope.launch {
            val target = file(option)
            val part = partFile(option)
            val wake = keepAwake()
            try {
                // A file from an older build has no .ok note. Keep its bytes
                // and finish the download, so the whole file comes again only
                // when the server says so.
                if (!part.exists() && target.exists() && !isDownloaded(option)) {
                    target.renameTo(part)
                }
                fetch(option, part)
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
                okFile(option).writeText(target.length().toString())
                _state.value = ModelState.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = ModelState.Error(option.id, downloadError(option, e))
            } finally {
                runCatching { wake?.release() }
            }
        }
    }

    /** Three tries. Each try continues from the bytes that are already here. */
    private suspend fun fetch(option: Option, part: File): Long = withContext(Dispatchers.IO) {
        var last: Exception? = null
        var attempt = 0
        while (attempt < TRIES) {
            attempt++
            try {
                return@withContext fetchOnce(option, part)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
                if (attempt < TRIES) delay(2_000L)
            }
        }
        throw last ?: IOException("Download failed.")
    }

    private fun fetchOnce(option: Option, part: File): Long {
        var have = if (part.exists()) part.length() else 0L
        val conn = (URL(option.url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 30_000
            readTimeout = 60_000
            setRequestProperty("User-Agent", "PocketAssistant")
            setRequestProperty("Accept-Encoding", "identity")
            if (have > 0) setRequestProperty("Range", "bytes=$have-")
        }
        conn.connect()
        try {
            val code = conn.responseCode
            if (code == 416) {
                // All the bytes are here already, for example from an older build.
                val total = conn.getHeaderField("Content-Range")
                    ?.substringAfterLast('/')?.trim()?.toLongOrNull() ?: -1L
                if (total > 0 && have == total) return total
                part.delete()
                throw IOException("The server cannot continue this file. Tap Download again.")
            }
            if (code !in 200..299) throw IOException("HTTP $code from the server.")
            val resume = have > 0 && code == HttpURLConnection.HTTP_PARTIAL
            val length = conn.contentLengthLong
            if (!resume) {
                have = 0L
                part.delete()
            }
            val total = if (resume) have + length else length
            if (total <= 0) throw IOException("The server did not send a file size.")
            showProgress(option, have, total)
            var lastShown = have
            conn.inputStream.use { input ->
                FileOutputStream(part, resume).use { out ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        if (n == 0) continue
                        out.write(buffer, 0, n)
                        have += n
                        if (have - lastShown >= 32L * 1024 * 1024) {
                            lastShown = have
                            showProgress(option, have, total)
                        }
                    }
                }
            }
            val size = part.length()
            if (size < total) {
                throw IOException("Only $size of $total bytes arrived.")
            }
            showProgress(option, size, total)
            return size
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun showProgress(option: Option, done: Long, total: Long) {
        _state.value = ModelState.Downloading(
            id = option.id,
            progress = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f,
            doneMb = (done / 1_000_000).toInt(),
            totalMb = (total / 1_000_000).toInt()
        )
    }

    private fun downloadError(option: Option, error: Throwable): String {
        val name = option.label.substringBefore(" (")
        return "$name did not download. ${reason(error)} " +
            "Check Wi-Fi, then tap Continue. The download goes on from where it stopped."
    }

    fun load(option: Option) {
        if (_state.value is ModelState.Loading || _state.value is ModelState.Downloading) return
        scope.launch {
            if (!isDownloaded(option)) {
                _state.value = ModelState.Error(
                    option.id,
                    "The model file is not complete. Tap Download and let it finish."
                )
                return@launch
            }
            _state.value = ModelState.Loading(option.id)
            val freeMb = freeRamMb()
            // Let go of any old model first. Gemma 4 E2B needs about 3 GB.
            lock.withLock { closeEngine() }
            val result = runCatching { start(option, gpu = true) }
                .recoverCatching { start(option, gpu = false) }
            result.onSuccess { (newEngine, backend) ->
                lock.withLock {
                    closeEngine()
                    engine = newEngine
                    backendName = backend
                    loadedOption = option
                }
                _state.value = ModelState.Ready(option.id, backend)
            }.onFailure { error ->
                _state.value = ModelState.Error(option.id, loadError(option, error, freeMb))
            }
        }
    }

    private fun start(option: Option, gpu: Boolean): Pair<Engine, String> {
        val config = EngineConfig(
            modelPath = file(option).absolutePath,
            backend = if (gpu) Backend.GPU() else Backend.CPU(),
            cacheDir = context.cacheDir.path
        )
        val newEngine = Engine(config)
        try {
            newEngine.initialize()
        } catch (t: Throwable) {
            runCatching { newEngine.close() }
            throw t
        }
        return newEngine to (if (gpu) "GPU" else "CPU")
    }

    private fun loadError(option: Option, error: Throwable, freeMb: Int): String {
        val name = option.label.substringBefore(" (")
        return buildString {
            append(name).append(" did not load. ")
            append(reason(error))
            if (freeMb > 0) append(" Free memory was ").append(freeMb).append(" MB.")
            append(" Close other apps and tap Load again. If it fails again, tap Delete and download it again.")
        }
    }

    /** The message of the error and of its causes, in one line. */
    private fun reason(error: Throwable): String {
        val lines = mutableListOf<String>()
        val seen = mutableSetOf<Throwable>()
        var e: Throwable? = error
        while (e != null && seen.add(e) && lines.size < 3) {
            val text = e.message?.trim().orEmpty()
            lines.add(if (text.isEmpty()) e.javaClass.simpleName else text)
            e = e.cause
        }
        return lines.joinToString(" / ")
    }

    private fun freeRamMb(): Int {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 0
        val info = ActivityManager.MemoryInfo()
        return runCatching {
            am.getMemoryInfo(info)
            (info.availMem / 1_000_000).toInt()
        }.getOrDefault(0)
    }

    /** A 2.5 GB download must not stop when the screen goes off. */
    private fun keepAwake(): PowerManager.WakeLock? {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return null
        return runCatching {
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketAssistant:download").apply {
                setReferenceCounted(false)
                acquire(45L * 60L * 1000L)
            }
        }.getOrNull()
    }

    suspend fun answerStream(prompt: String, system: String, temperature: Double = 0.7, onText: suspend (String) -> Unit): String =
        withContext(Dispatchers.IO) {
            lock.withLock {
                var emitted = false
                suspend fun stream(e: Engine): String {
                    val bounded = PromptBudget.fit(prompt, system)
                    val conversation = e.createConversation(ConversationConfig(
                        systemInstruction = Contents.of(bounded.system),
                        samplerConfig = SamplerConfig(topK = 10, topP = 0.95, temperature = temperature)))
                    val text = StringBuilder()
                    try {
                        conversation.sendMessageAsync(bounded.prompt).collect { chunk ->
                            text.append(chunk.toString()); emitted = true; onText(text.toString())
                        }
                        return text.toString().trim()
                    } finally { runCatching { conversation.close() } }
                }
                try { stream(engine ?: error("The model is not loaded.")) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (emitted || backendName != "GPU") throw e
                    val option = loadedOption ?: throw e
                    closeEngine()
                    val (cpu, backend) = start(option, false)
                    engine = cpu; backendName = backend; loadedOption = option
                    _state.value = ModelState.Ready(option.id, backend)
                    stream(cpu)
                }
            }
        }

    /** One question, one answer. Blocks until the answer is complete. */
    suspend fun answer(prompt: String, system: String, temperature: Double = 0.7): String =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val current = engine ?: error("The model is not loaded.")
                try {
                    talk(current, prompt, system, temperature)
                } catch (e: Exception) {
                    // A GPU engine can load and still fail to run on some phones.
                    // Rebuild on the CPU once and try the same message again.
                    if (backendName != "GPU") throw e
                    val option = loadedOption ?: throw e
                    closeEngine()
                    val (cpuEngine, backend) = start(option, gpu = false)
                    engine = cpuEngine
                    backendName = backend
                    loadedOption = option
                    _state.value = ModelState.Ready(option.id, backend)
                    talk(cpuEngine, prompt, system, temperature)
                }
            }
        }

    private fun talk(current: Engine, prompt: String, system: String, temperature: Double): String {
        // LiteRT-LM does not expose a tokenizer here, so use a conservative
        // character budget and preserve the latest part of long prompts.
        val bounded = PromptBudget.fit(prompt, system)
        val conversation = current.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(bounded.system),
                samplerConfig = SamplerConfig(topK = 10, topP = 0.95, temperature = temperature)
            )
        )
        return try {
            conversation.sendMessage(bounded.prompt).toString().trim()
        } finally {
            runCatching { conversation.close() }
        }
    }

    fun unload() {
        scope.launch {
            lock.withLock { closeEngine() }
            _state.value = ModelState.Idle
        }
    }

    fun delete(option: Option) {
        scope.launch {
            lock.withLock {
                closeEngine()
                _state.value = ModelState.Idle
            }
            file(option).delete()
            partFile(option).delete()
            okFile(option).delete()
        }
    }

    fun close() {
        runCatching { engine?.close() }
        engine = null
        scope.cancel()
    }

    private fun closeEngine() {
        engine?.let { runCatching { it.close() } }
        engine = null
        backendName = "CPU"
        loadedOption = null
    }
}
