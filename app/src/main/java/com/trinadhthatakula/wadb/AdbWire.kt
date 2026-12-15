package com.trinadhthatakula.wadb

import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class AdbWire(input: InputStream, private val output: OutputStream) {
    private val reader = DataInputStream(input)
    private var nextStream = 1
    private var peerMax = MAX_DATA

    fun requestTls() {
        send(CNXN, VERSION, MAX_DATA, "host::features=shell_v2\u0000".toByteArray())
        val reply = receive()
        if (reply.type != STLS || reply.first != STLS_VERSION || reply.data.isNotEmpty())
            throw IOException("The endpoint did not offer secure wireless debugging.")
        send(STLS, STLS_VERSION, 0)
    }

    fun acceptConnection() {
        val reply = receive()
        val banner = reply.data.decodeToString().trimEnd('\u0000')
        val features = banner.substringAfter("::", "").split(';')
            .firstOrNull { it.startsWith("features=") }?.removePrefix("features=")?.split(',')
        if (reply.type != CNXN || reply.first < VERSION || reply.second < 4096 ||
            !banner.startsWith("device::") || features == null || "shell_v2" !in features
        ) throw IOException("The device did not accept a shell-v2 connection.")
        peerMax = minOf(MAX_DATA, reply.second)
    }

    /** Exactly one stream is open at a time. Every WRTE is acknowledged after consumption. */
    fun readService(
        service: String,
        closeStdin: Boolean = false,
        onOpen: () -> Unit = {},
        onData: (ByteArray) -> Unit,
    ) {
        val stream = openStream(service)
        onOpen()
        // Shell v2 CLOSE_STDIN frame. Non-interactive commands such as cat see EOF.
        if (closeStdin) writeStream(stream, byteArrayOf(4, 0, 0, 0, 0))
        while (true) onData(readStream(stream) ?: return)
    }

    data class Stream(val local: Int, val remote: Int)

    fun openStream(service: String): Stream {
        val destination = (service + '\u0000').toByteArray()
        require(destination.size <= peerMax) { "ADB service request is too long." }
        val local = nextStream++
        send(OPEN, local, 0, destination)
        val open = receiveFor(local)
        if (open.type != OKAY || open.first == 0) throw IOException("The device refused the ADB service.")
        return Stream(local, open.first)
    }

    fun writeStream(stream: Stream, data: ByteArray) {
        require(data.size <= peerMax)
        send(WRTE, stream.local, stream.remote, data)
    }

    /** The sole reader dispatches write acknowledgements while waiting for output. */
    fun readStream(stream: Stream, onWriteAcknowledged: () -> Unit = {}): ByteArray? {
        while (true) {
            val packet = receiveFor(stream.local)
            if (packet.first != stream.remote && !(packet.type == CLSE && packet.first == 0))
                throw IOException("Unexpected ADB stream ID.")
            when (packet.type) {
                WRTE -> {
                    send(OKAY, stream.local, stream.remote)
                    return packet.data
                }
                OKAY -> onWriteAcknowledged()
                CLSE -> {
                    send(CLSE, stream.local, stream.remote)
                    return null
                }
                else -> throw IOException("Unexpected ADB stream packet.")
            }
        }
    }

    private data class Packet(val type: Int, val first: Int, val second: Int, val data: ByteArray)

    private fun receiveFor(local: Int): Packet {
        while (true) {
            val packet = receive()
            if (packet.second == local) return packet
            // adbd can answer the final WRTE acknowledgement after it has closed the stream.
            if (packet.second !in 1 until local || packet.type != CLSE && packet.type != OKAY)
                throw IOException("Unexpected ADB stream ID.")
        }
    }

    private fun receive(): Packet {
        val bytes = ByteArray(24).also(reader::readFully)
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val type = header.int
        val first = header.int
        val second = header.int
        val length = header.int
        val checksum = header.int
        if (header.int != type.inv() || length !in 0..MAX_DATA) throw IOException("Invalid ADB packet header.")
        val data = ByteArray(length).also(reader::readFully)
        if (checksum != 0 && checksum != checksum(data)) throw IOException("Invalid ADB checksum.")
        return Packet(type, first, second, data)
    }

    @Synchronized
    private fun send(type: Int, first: Int, second: Int, data: ByteArray = byteArrayOf()) {
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(type).putInt(first).putInt(second).putInt(data.size).putInt(checksum(data)).putInt(type.inv())
        output.write(header.array())
        output.write(data)
        output.flush()
    }

    private fun checksum(bytes: ByteArray) = bytes.sumOf { it.toInt() and 0xff }

    private companion object {
        const val VERSION = 0x01000001
        const val STLS_VERSION = 0x01000000
        const val MAX_DATA = 256 * 1024
        const val CNXN = 0x4e584e43
        const val STLS = 0x534c5453
        const val OPEN = 0x4e45504f
        const val OKAY = 0x59414b4f
        const val WRTE = 0x45545257
        const val CLSE = 0x45534c43
    }
}
