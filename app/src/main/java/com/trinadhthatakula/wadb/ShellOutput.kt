package com.trinadhthatakula.wadb

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** UTF-8 output of a completed, non-interactive shell command. */
data class WadbShellResult(val stdout: String, val stderr: String, val exitCode: Int, val truncated: Boolean)

/** Shell-v2 frames may split anywhere across ADB writes, including inside the five-byte header. */
internal class ShellOutput(private val limit: Int) {
    private val stdout = ByteArrayOutputStream()
    private val stderr = ByteArrayOutputStream()
    private val header = ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN)
    private var remaining = 0
    private var channel = 0
    private var exitCode: Int? = null
    private var truncated = false

    fun accept(bytes: ByteArray) {
        var offset = 0
        while (offset < bytes.size) {
            if (exitCode != null) throw IOException("Unexpected output after shell exit.")
            if (remaining == 0) {
                val count = minOf(header.remaining(), bytes.size - offset)
                header.put(bytes, offset, count)
                offset += count
                if (header.hasRemaining()) return
                header.flip()
                channel = header.get().toInt()
                remaining = header.int
                header.clear()
                if (channel !in 1..3 || remaining < 0 || channel == 3 && remaining != 1)
                    throw IOException("Invalid shell-v2 frame.")
            }
            val count = minOf(remaining, bytes.size - offset)
            if (count == 0) continue
            if (channel == 3) {
                exitCode = bytes[offset].toInt() and 0xff
            } else {
                val keep = minOf(count, limit - stdout.size() - stderr.size())
                (if (channel == 1) stdout else stderr).write(bytes, offset, keep)
                if (keep < count) truncated = true
            }
            offset += count
            remaining -= count
        }
    }

    fun result(): WadbShellResult {
        if (remaining != 0 || header.position() != 0) throw IOException("Incomplete shell-v2 frame.")
        return WadbShellResult(stdout.toString("UTF-8"), stderr.toString("UTF-8"),
            exitCode ?: throw IOException("Shell closed without an exit status."), truncated)
    }
}
