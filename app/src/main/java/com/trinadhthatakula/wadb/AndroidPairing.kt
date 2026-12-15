package com.trinadhthatakula.wadb

import android.annotation.SuppressLint
import android.net.ssl.SSLSockets
import androidx.annotation.RequiresApi
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.GeneralSecurityException
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

@RequiresApi(Wadb.MIN_WIRELESS_DEBUGGING_SDK)
internal object AndroidPairing {
    private const val LOOPBACK_ADDRESS = "127.0.0.1"
    private const val TLS_PROTOCOL = "TLSv1.3"
    private const val EXPORT_LABEL = "adb-label\u0000"
    private const val EXPORT_LENGTH = 64

    fun pair(
        port: Int,
        code: String,
        identityName: String,
        displayName: String,
        timeoutMillis: Int,
    ): WadbPairingResult {
        AdbPublicKey.validateDisplayName(displayName)
        try {
            val identity = AdbIdentity.load(identityName, create = true)
            val publicKey = identity.entry.certificate.publicKey as? RSAPublicKey
                ?: throw IOException("The WADB identity is not an RSA key.")
            val clientInfo = PairingProtocol.clientInfo(AdbPublicKey.encode(publicKey, displayName))
            val tls = identity.tls(PairingPeerTrust)

            val guid = exchangeOverLoopback(tls, port, code, clientInfo, timeoutMillis)
            return WadbPairingResult(guid)
        } catch (error: GeneralSecurityException) {
            throw IOException("Could not initialize WADB pairing.", error)
        }
    }

    private fun exchangeOverLoopback(
        tls: SSLContext,
        port: Int,
        code: String,
        clientInfo: ByteArray,
        timeoutMillis: Int,
    ): String = Socket().use { socket ->
        val deadlineReached = AtomicBoolean()
        val scheduler = Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "WADB pairing deadline").apply { isDaemon = true }
        }
        val deadline = scheduler.schedule({
            deadlineReached.set(true)
            runCatching { socket.close() }
        }, timeoutMillis.toLong(), TimeUnit.MILLISECONDS)

        try {
            val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
            socket.connect(InetSocketAddress(loopback, port), timeoutMillis)
            socket.soTimeout = timeoutMillis
            val secure = tls.socketFactory.createSocket(socket, LOOPBACK_ADDRESS, port, true)
                as SSLSocket
            secure.use {
                check(SSLSockets.isSupportedSocket(secure)) { "WADB requires Android's TLS provider." }
                secure.enabledProtocols = arrayOf(TLS_PROTOCOL)
                secure.startHandshake()
                val exporter = SSLSockets.exportKeyingMaterial(secure, EXPORT_LABEL, null, EXPORT_LENGTH)
                    ?: throw SSLException("The pairing TLS exporter is unavailable.")
                val secret = ByteArray(code.length + exporter.size)
                try {
                    for (index in code.indices) {
                        secret[index] = code[index].code.toByte()
                    }
                    exporter.copyInto(secret, destinationOffset = code.length)
                    PairingProtocol.exchange(secure.inputStream, secure.outputStream, secret, clientInfo)
                } finally {
                    secret.fill(0)
                    exporter.fill(0)
                }
            }
        } catch (error: IOException) {
            if (deadlineReached.get()) {
                throw SocketTimeoutException("Wireless debugging pairing timed out.").apply {
                    initCause(error)
                }
            }
            throw error
        } finally {
            deadline.cancel(false)
            scheduler.shutdownNow()
        }
    }

    /**
     * Android pairing uses a self-issued peer certificate. The user-entered pairing code and
     * TLS exporter authenticate the pairing exchange. This trust manager is scoped solely to
     * that exchange. In particular, it must not be used for later shell connections.
     */
    @SuppressLint("CustomX509TrustManager")
    private object PairingPeerTrust : X509TrustManager {
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("WADB is a pairing client.")
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            if (chain.isNullOrEmpty()) throw CertificateException("Missing pairing peer certificate.")
        }
    }
}
