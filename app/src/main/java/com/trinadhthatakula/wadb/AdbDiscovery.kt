package com.trinadhthatakula.wadb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.Closeable
import java.io.IOException
import java.net.NetworkInterface
import java.net.SocketException

private val resolveRetryDelaysMs = longArrayOf(250, 1_000)

// NSD_FAILURE_PERMISSION_DENIED was added in Android 17 (API 37).
private const val NSD_FAILURE_PERMISSION_DENIED = 7

/** An Android NSD error. A transient failure can succeed on a subsequent lookup. */
class WadbDiscoveryException internal constructor(val errorCode: Int) :
    IOException("Wireless debugging discovery failed (NSD error $errorCode).",
        if (errorCode == NSD_FAILURE_PERMISSION_DENIED) SecurityException("Local network discovery permission is required.") else null) {
    val isTransient: Boolean get() = errorCode == NsdManager.FAILURE_INTERNAL_ERROR ||
        errorCode == NsdManager.FAILURE_ALREADY_ACTIVE || errorCode == NsdManager.FAILURE_MAX_LIMIT
}

/** A short-lived discovery session. Callbacks and close run on the main thread. */
@Suppress("DEPRECATION") // One-shot resolveService also supports Android 12.
internal class AdbDiscovery(
    context: Context,
    private val serviceType: String,
    private val onPortChanged: (Int?) -> Unit,
    private val onError: (IOException) -> Unit,
    private val onUnresolved: (WadbDiscoveryException) -> Unit,
    private val resolve: (NsdServiceInfo, NsdManager.ResolveListener) -> Unit =
        context.getSystemService(NsdManager::class.java)::resolveService,
) : NsdManager.DiscoveryListener, Closeable {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private class Candidate(val info: NsdServiceInfo, var retries: Int = 0)

    private val found = mutableMapOf<String, Candidate>()
    private val pending = ArrayDeque<Candidate>()
    private var resolving = false
    private var active: Candidate? = null
    private var registered = false
    private var closed = false

    fun start() {
        check(Looper.myLooper() == Looper.getMainLooper())
        nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, this)
        registered = true
    }

    override fun onServiceFound(info: NsdServiceInfo) {
        main.post {
            val entry = Candidate(info)
            if (!closed && found.putIfAbsent(info.serviceName, entry) == null) {
                pending.addLast(entry)
                resolveNext()
            }
        }
    }

    override fun onServiceLost(info: NsdServiceInfo) {
        main.post {
            if (closed) return@post
            val lost = found.remove(info.serviceName) ?: return@post
            main.removeCallbacksAndMessages(lost)
            if (active === lost) {
                active = null
                onPortChanged(null)
            }
        }
    }

    private fun resolveNext() {
        if (resolving || closed) return
        while (pending.isNotEmpty()) {
            val entry = pending.removeFirst()
            if (found[entry.info.serviceName] !== entry) continue
            resolving = true
            try {
                resolve(entry.info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                        main.post { resolveFailed(entry, errorCode) }
                    }
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        main.post { resolved(entry, info) }
                    }
                })
                return
            } catch (error: SecurityException) {
                fail(IOException("Local network discovery permission is required.", error))
                return
            }
        }
    }

    private fun resolveFailed(entry: Candidate, errorCode: Int) {
        resolving = false
        if (closed) return
        if (found[entry.info.serviceName] === entry) {
            val error = WadbDiscoveryException(errorCode)
            if (errorCode == NSD_FAILURE_PERMISSION_DENIED) {
                fail(error)
                return
            }
            val delay = resolveRetryDelaysMs.getOrNull(entry.retries)
            if (error.isTransient && delay != null) {
                entry.retries++
                main.postDelayed({
                    if (!closed && found[entry.info.serviceName] === entry) {
                        pending.addLast(entry)
                        resolveNext()
                    }
                }, entry, delay)
            } else {
                // A failed advertisement may belong to another device. Keep watching for ours.
                onUnresolved(error)
            }
        }
        resolveNext()
    }

    private fun resolved(entry: Candidate, info: NsdServiceInfo) {
        resolving = false
        if (closed) return
        if (found[entry.info.serviceName] === entry && info.port in 1..65535) {
            val addresses = if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else listOfNotNull(info.host)
            val local = addresses.any { address ->
                address.isLoopbackAddress || try {
                    NetworkInterface.getByInetAddress(address) != null
                } catch (_: SocketException) {
                    false
                }
            }
            if (local) {
                active = entry
                onPortChanged(info.port)
            }
        }
        resolveNext()
    }

    override fun onDiscoveryStarted(serviceType: String) = Unit
    override fun onDiscoveryStopped(serviceType: String) = Unit
    override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
    override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
        main.post { fail(WadbDiscoveryException(errorCode)) }
    }

    private fun fail(error: IOException) {
        if (!closed) {
            close()
            onError(error)
        }
    }

    override fun close() {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (closed) return
        closed = true
        main.removeCallbacksAndMessages(null)
        if (registered) {
            try {
                nsd.stopServiceDiscovery(this)
            } catch (_: IllegalArgumentException) {
                // NSD may already have removed a listener after a failed start.
            }
        }
        pending.clear()
        found.clear()
    }
}
