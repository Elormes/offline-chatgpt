package com.pocket.assistant.core

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

sealed interface ModelState {
    data object Idle : ModelState
    data class Downloading(val progress: Float, val doneMb: Int, val totalMb: Int) : ModelState
    data object Loading : ModelState
    data class Ready(val modelId: String, val backend: String) : ModelState
    data class Error(val message: String) : ModelState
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
 */
class Llm(private val context: Context) {

    data class Option(val id: String, val label: String, val url: String, val sizeMb: Int)

    companion object {
        val GEMMA = Option(
            id = "gemma-4-e2b",
            label = "Gemma 4 E2B (2.6 GB, best)",
            url = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
            sizeMb = 2588
        )
        val QWEN = Option(
            id = "qwen3-0.6b",
            label = "Qwen3 0.6B (0.6 GB, fastest)",
            url = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm",
            sizeMb = 600
        )
        val OPTIONS = listOf(GEMMA, QWEN)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var engine: Engine? = null
    private var backendName: String = "CPU"
    private var loadedOption: Option? = null

    private val _state = MutableStateFlow<ModelState>(ModelState.Idle)
    val state: StateFlow<ModelState> = _state.asStateFlow()

    fun file(option: Option): File = File(context.filesDir, "model-${option.id}.litertlm")

    fun isDownloaded(option: Option): Boolean {
        val f = file(option)
        return f.exists() && f.length() > option.sizeMb * 1_000_000L * 0.9
    }

    fun download(option: Option) {
        if (_state.value is ModelState.Downloading) return
        scope.launch {
            val target = file(option)
            val part = File(target.path + ".part")
            try {
                val conn = (URL(option.url).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 30_000
                    readTimeout = 60_000
                    setRequestProperty("User-Agent", "PocketAssistant")
                }
                conn.connect()
                if (conn.responseCode !in 200..299) {
                    _state.value = ModelState.Error("Download failed: HTTP ${conn.responseCode}")
                    return@launch
                }
                val total = conn.contentLengthLong.takeIf { it > 0 } ?: (option.sizeMb * 1_000_000L)
                var done = 0L
                var lastShown = 0L
                _state.value = ModelState.Downloading(0f, 0, (total / 1_000_000).toInt())
                conn.inputStream.use { input ->
                    part.outputStream().use { out ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            done += n
                            if (done - lastShown > 32L * 1024 * 1024) {
                                lastShown = done
                                _state.value = ModelState.Downloading(
                                    progress = (done.toFloat() / total).coerceIn(0f, 1f),
                                    doneMb = (done / 1_000_000).toInt(),
                                    totalMb = (total / 1_000_000).toInt()
                                )
                            }
                        }
                    }
                }
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
                _state.value = ModelState.Idle
            } catch (e: Exception) {
                _state.value = ModelState.Error("Download failed: ${e.message}")
            }
        }
    }

    fun load(option: Option) {
        if (_state.value is ModelState.Loading) return
        scope.launch {
            _state.value = ModelState.Loading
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
                _state.value = ModelState.Error("Cannot load the model: ${error.message}")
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
        val conversation = current.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(system),
                samplerConfig = SamplerConfig(topK = 10, topP = 0.95, temperature = temperature)
            )
        )
        return try {
            conversation.sendMessage(prompt).toString().trim()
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
            File(file(option).path + ".part").delete()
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
