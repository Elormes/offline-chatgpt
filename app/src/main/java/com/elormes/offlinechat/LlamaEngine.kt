package com.elormes.offlinechat

/** One line of the chat. Role is "system", "user" or "assistant". */
data class Message(val role: String, val content: String)

/** The token callback. The native code calls onToken for every piece of text. */
fun interface TokenSink {
    fun onToken(piece: String)
}

/**
 * Holds the model and runs the answers. All calls run on one thread, one at a
 * time. Use [stop] to end a long answer.
 */
class LlamaEngine {

    private var handle = 0L

    val isLoaded: Boolean get() = handle != 0L

    /**
     * Loads a GGUF file. Returns false when the file cannot be used.
     * [threads] makes the answer, [batchThreads] reads the question.
     */
    fun load(modelPath: String, contextSize: Int, threads: Int, batchThreads: Int): Boolean {
        if (handle != 0L) return true
        handle = nativeLoad(modelPath, contextSize, threads, batchThreads)
        return handle != 0L
    }

    fun close() {
        if (handle != 0L) {
            nativeFree(handle)
            handle = 0L
        }
    }

    /** Asks the current answer to stop after the next token. */
    fun stop() {
        if (handle != 0L) nativeStop(handle)
    }

    /**
     * Writes one answer. Blocks until the answer ends.
     * Returns 0 for a complete answer, 1 when stopped, 2 when not loaded,
     * and -1 on an error.
     */
    fun chat(
        messages: List<Message>,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        sink: TokenSink,
    ): Int {
        if (handle == 0L) return 2
        val roles = Array(messages.size) { messages[it].role }
        val texts = Array(messages.size) { messages[it].content }
        return nativeChat(handle, roles, texts, maxTokens, temperature, topP, sink)
    }

    private external fun nativeLoad(
        path: String,
        nCtx: Int,
        threads: Int,
        batchThreads: Int,
    ): Long

    private external fun nativeFree(handle: Long)

    private external fun nativeStop(handle: Long)

    private external fun nativeChat(
        handle: Long,
        roles: Array<String>,
        texts: Array<String>,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        sink: TokenSink,
    ): Int

    companion object {
        init {
            System.loadLibrary("offlinechat")
        }
    }
}
