package com.trinadhthatakula.wadb

import android.os.Build
import android.content.Context
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.MainThread
import androidx.annotation.RequiresApi
import java.io.Closeable
import java.io.IOException

/** Same-device wireless debugging for an app that has received the user's pairing consent. */
object Wadb {
    const val MIN_WIRELESS_DEBUGGING_SDK = Build.VERSION_CODES.S

    @JvmStatic
    @ChecksSdkIntAtLeast(api = MIN_WIRELESS_DEBUGGING_SDK)
    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= MIN_WIRELESS_DEBUGGING_SDK

    /**
     * Watches this device's pairing dialog. The callback receives its port when it opens
     * and null when its service disappears. Close the session on the main thread when done.
     * Hosts targeting API 37+ need the local network permission for automatic discovery.
     */
    @JvmStatic
    @MainThread
    @RequiresApi(MIN_WIRELESS_DEBUGGING_SDK)
    fun discoverPairingPort(
        context: Context,
        onPortChanged: (Int?) -> Unit,
        onError: (IOException) -> Unit,
    ): Closeable = discoverPairingPort(context, onPortChanged, onError) {}

    /** As above, with a nonterminal diagnostic when an advertised service could not be resolved. */
    @JvmStatic
    @MainThread
    @RequiresApi(MIN_WIRELESS_DEBUGGING_SDK)
    fun discoverPairingPort(
        context: Context,
        onPortChanged: (Int?) -> Unit,
        onError: (IOException) -> Unit,
        onUnresolved: (WadbDiscoveryException) -> Unit,
    ): Closeable = AdbDiscovery(context.applicationContext, "_adb-tls-pairing._tcp", onPortChanged, onError, onUnresolved).apply { start() }

    /** Watches the local device's secure ADB connection port. Same lifecycle as [discoverPairingPort]. */
    @JvmStatic
    @MainThread
    @RequiresApi(MIN_WIRELESS_DEBUGGING_SDK)
    fun discoverConnectionPort(
        context: Context,
        onPortChanged: (Int?) -> Unit,
        onError: (IOException) -> Unit,
    ): Closeable = discoverConnectionPort(context, onPortChanged, onError) {}

    /** As above, with a nonterminal diagnostic when an advertised service could not be resolved. */
    @JvmStatic
    @MainThread
    @RequiresApi(MIN_WIRELESS_DEBUGGING_SDK)
    fun discoverConnectionPort(
        context: Context,
        onPortChanged: (Int?) -> Unit,
        onError: (IOException) -> Unit,
        onUnresolved: (WadbDiscoveryException) -> Unit,
    ): Closeable = AdbDiscovery(context.applicationContext, "_adb-tls-connect._tcp", onPortChanged, onError, onUnresolved).apply { start() }

    /** Returns whether this app holds a key for this identity. Device authorization is checked by [connect]. */
    @JvmStatic
    @Throws(IOException::class)
    fun hasIdentity(identityName: String): Boolean = AdbIdentity.exists(identityName)

    /** Opens a same-device TLS shell session using an existing paired identity. Blocking. */
    @JvmStatic
    @JvmOverloads
    @RequiresApi(MIN_WIRELESS_DEBUGGING_SDK)
    @Throws(IOException::class)
    fun connect(port: Int, identityName: String, timeoutMillis: Int = 10_000): WadbSession {
        check(isSupported())
        require(port in 1..65535 && timeoutMillis > 0)
        return WadbSession.connect(port, identityName, timeoutMillis)
    }

    /**
     * Pairs this installation using the code and port displayed by Android's pairing dialog.
     *
     * This is a blocking call. Run it off the main thread. The returned GUID identifies the
     * paired device, not an active connection. Reuse [identityName] for this installation's
     * identity. [timeoutMillis] bounds the network exchange.
     */
    @JvmStatic
    @JvmOverloads
    @RequiresApi(MIN_WIRELESS_DEBUGGING_SDK)
    @Throws(IOException::class)
    fun pair(
        port: Int,
        pairingCode: String,
        identityName: String,
        displayName: String = "WADB",
        timeoutMillis: Int = 10_000,
    ): WadbPairingResult {
        check(isSupported()) { "WADB wireless debugging requires Android 12 or later." }
        require(port in 1..65535) { "Pairing port must be between 1 and 65535." }
        require(pairingCode.length == 6 && pairingCode.all { it in '0'..'9' }) {
            "Enter the six digits from Android's pairing dialog."
        }
        require(timeoutMillis > 0) { "The pairing timeout must be positive." }
        return AndroidPairing.pair(port, pairingCode, identityName, displayName, timeoutMillis)
    }

    /**
     * Removes the app's local Keystore identity. To revoke Android's authorization too, the
     * user removes the paired device entry in Wireless debugging settings.
     */
    @JvmStatic
    @RequiresApi(MIN_WIRELESS_DEBUGGING_SDK)
    @Throws(IOException::class)
    fun forgetIdentity(identityName: String) {
        check(isSupported()) { "WADB wireless debugging requires Android 12 or later." }
        AdbIdentity.forgetIdentity(identityName)
    }
}

data class WadbPairingResult(val deviceGuid: String)
