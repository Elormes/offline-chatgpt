package com.trinadhthatakula.wadb

import androidx.annotation.RequiresApi
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** An interactive device shell with one PTY. Its output includes the prompt and echoed input. */
@RequiresApi(Wadb.MIN_WIRELESS_DEBUGGING_SDK)
class WadbTerminal internal constructor(
    private val session: WadbSession,
    private val wire: AdbWire,
    private val stream: AdbWire.Stream,
) : Closeable {
    private val closed = AtomicBoolean(false)
    private val writePermit = Semaphore(1)

    /** Read continuously on one worker thread. EOF indicates that the shell exited. */
    val output: InputStream = object : InputStream() {
        private var buffer = byteArrayOf()
        private var offset = 0
        private var eof = false

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one) == -1) -1 else one[0].toInt() and 0xff
        }

        override fun read(bytes: ByteArray, off: Int, len: Int): Int {
            if (off < 0 || len < 0 || off > bytes.size - len) throw IndexOutOfBoundsException()
            if (len == 0) return 0
            while (offset == buffer.size) {
                if (eof) return -1
                val next = wire.readStream(stream) { writePermit.release() }
                if (next == null) {
                    eof = true
                    this@WadbTerminal.close()
                    return -1
                }
                buffer = next
                offset = 0
            }
            val count = minOf(len, buffer.size - offset)
            buffer.copyInto(bytes, off, offset, offset + count)
            offset += count
            return count
        }

        override fun close() = this@WadbTerminal.close()
    }

    @Throws(IOException::class)
    fun sendLine(command: String) {
        val line = (command + "\n").toByteArray()
        require(line.size <= 4001 && command.none { it == '\u0000' || it == '\r' || it == '\n' }) {
            "Enter a single line of at most 4000 UTF-8 bytes."
        }
        write(line)
    }

    /** Sends the PTY interrupt character (Ctrl+C) to the foreground command. */
    @Throws(IOException::class)
    fun interrupt() = write(byteArrayOf(3))

    private fun write(bytes: ByteArray) {
        if (closed.get()) throw IOException("Terminal is closed.")
        try {
            if (!writePermit.tryAcquire(5, TimeUnit.SECONDS)) throw IOException("Terminal input was not acknowledged.")
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Terminal input interrupted.", error)
        }
        if (closed.get()) throw IOException("Terminal is closed.")
        wire.writeStream(stream, bytes)
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            writePermit.release()
            session.close()
        }
    }
}
