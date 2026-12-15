package com.trinadhthatakula.wadb

import android.annotation.SuppressLint
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Process
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import androidx.annotation.RequiresApi
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** A TLS connection to this device's adbd. Commands run sequentially; close cancels active I/O. */
@RequiresApi(Wadb.MIN_WIRELESS_DEBUGGING_SDK)
class WadbSession private constructor(
    private val transport: Socket,
    private val tls: SSLSocket,
    private val wire: AdbWire,
) : Closeable {
    private var terminalOpened = false

    /**
     * Opens one interactive PTY. The terminal owns the session until either is closed.
     * Read its output on a worker thread while sending input from a separate worker.
     */
    @Synchronized
    @JvmOverloads
    @Throws(IOException::class)
    fun openTerminal(timeoutMillis: Int = 10_000): WadbTerminal {
        require(timeoutMillis > 0)
        check(!terminalOpened) { "The session already has an interactive terminal." }
        if (transport.isClosed) throw IOException("Shell connection is closed.")
        return try {
            withDeadline(transport, timeoutMillis) {
                val stream = wire.openStream("shell,pty,TERM=dumb:")
                terminalOpened = true
                WadbTerminal(this, wire, stream)
            }
        } catch (error: IOException) {
            runCatching { close() }
            throw error
        }
    }

    /** Each command starts a fresh non-interactive shell. Excess output is drained and marked truncated. */
    @Synchronized
    @JvmOverloads
    @Throws(IOException::class)
    fun shell(command: String, timeoutMillis: Int = 15_000): WadbShellResult {
        require(command.isNotBlank() && '\u0000' !in command && command.toByteArray().size <= 4000) {
            "Enter a command of at most 4000 UTF-8 bytes without NUL characters."
        }
        require(timeoutMillis > 0)
        check(!terminalOpened) { "Use the open terminal to send commands." }
        if (transport.isClosed) throw IOException("Shell connection is closed.")
        try {
            return withDeadline(transport, timeoutMillis) {
                val output = ShellOutput(1024 * 1024)
                wire.readService("shell,v2,raw:$command", closeStdin = true, onData = output::accept)
                output.result()
            }
        } catch (error: IOException) {
            runCatching { close() }
            throw error
        }
    }

    override fun close() {
        try {
            transport.close()
        } finally {
            tls.close()
        }
    }

    internal companion object {
        private val timer = ScheduledThreadPoolExecutor(1) { task ->
            Thread(task, "WADB I/O deadline").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }

        fun connect(port: Int, identityName: String, timeoutMillis: Int): WadbSession {
            val socket = Socket()
            var secureSocket: SSLSocket? = null
            try {
                val identity = AdbIdentity.load(identityName, create = false)
                return withDeadline(socket, timeoutMillis) {
                    val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
                    socket.connect(InetSocketAddress(loopback, port), timeoutMillis)
                    socket.tcpNoDelay = true
                    AdbWire(socket.getInputStream(), socket.getOutputStream()).requestTls()
                    val tls = identity.tls(LocalAdbCertificate).socketFactory
                        .createSocket(socket, loopback.hostAddress, port, true) as SSLSocket
                    secureSocket = tls
                    tls.enabledProtocols = arrayOf("TLSv1.3")
                    tls.startHandshake()
                    val wire = AdbWire(tls.inputStream, tls.outputStream)
                    wire.acceptConnection()
                    verifyLocalDaemon(wire, timeoutMillis)
                    WadbSession(socket, tls, wire)
                }
            } catch (error: Exception) {
                socket.close()
                secureSocket?.close()
                if (error is GeneralSecurityException) throw IOException("Could not use the paired identity.", error)
                throw error
            }
        }

        // adbd's TLS certificate is independent of the pairing server's. Before exposing shell,
        // ask adbd to open an app-owned Unix socket. The kernel supplies the connecting UID.
        // A random reply sent on that socket must arrive on this very ADB stream.
        private fun verifyLocalDaemon(wire: AdbWire, timeoutMillis: Int) {
            val name = "wadb-" + UUID.randomUUID()
            val challenge = ByteArray(32).also(SecureRandom()::nextBytes)
            val response = ByteArray(challenge.size)
            var received = 0
            LocalServerSocket(name).use { server ->
                wire.readService("localabstract:$name", onOpen = {
                    val poll = StructPollfd().apply {
                        fd = server.fileDescriptor
                        events = OsConstants.POLLIN.toShort()
                    }
                    try {
                        if (Os.poll(arrayOf(poll), minOf(2_000, timeoutMillis)) <= 0)
                            throw IOException("Could not verify the local debugging service.")
                    } catch (error: android.system.ErrnoException) {
                        throw IOException("Could not verify the local debugging service.", error)
                    }
                    server.accept().use { peer -> writeDaemonChallenge(peer, challenge) }
                }) { bytes ->
                    if (bytes.size > challenge.size - received) throw IOException("Invalid local daemon response.")
                    bytes.copyInto(response, destinationOffset = received)
                    received += bytes.size
                }
            }
            if (received != challenge.size) throw IOException("Incomplete local daemon response.")
            if (!MessageDigest.isEqual(challenge, response)) throw IOException("Invalid local daemon response.")
        }

        internal fun writeDaemonChallenge(peer: LocalSocket, challenge: ByteArray) {
            val uid = peer.peerCredentials.uid
            if (uid != Process.SHELL_UID && uid != 0) {
                throw IOException("The local endpoint is not the Android debugging daemon.")
            }
            peer.outputStream.write(challenge)
        }

        private fun <T> withDeadline(socket: Socket, millis: Int, operation: () -> T): T {
            val expired = AtomicBoolean()
            val task = timer.schedule({
                expired.set(true)
                runCatching { socket.close() }
            }, millis.toLong(), TimeUnit.MILLISECONDS)
            try {
                return operation()
            } catch (error: IOException) {
                if (expired.get()) throw SocketTimeoutException("ADB operation timed out.").apply { initCause(error) }
                throw error
            } finally {
                task.cancel(false)
            }
        }
    }

    // AOSP adbd presents a self-issued certificate. The on-device peer proof above authenticates
    // the endpoint. This manager is private to the IPv4 loopback transport.
    @SuppressLint("CustomX509TrustManager")
    private object LocalAdbCertificate : X509TrustManager {
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("WADB is a client.")
        }
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val leaf = chain?.firstOrNull() ?: throw CertificateException("No adbd certificate.")
            leaf.verify(leaf.publicKey)
        }
    }
}
