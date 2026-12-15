package com.pocket.assistant.hidden

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Gets the six-digit code from the pairing notification and pairs with it. */
class PairingReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != HiddenPairingNotify.ACTION_PAIR_CODE) return
        val code = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(HiddenPairingNotify.EXTRA_CODE)
            ?.toString()
            ?.trim()
            .orEmpty()
        val port = intent.getIntExtra(HiddenPairingNotify.EXTRA_PORT, 0)
            .takeIf { it > 0 }
            ?: HiddenScreenBridge.savedPairingPort(context)
        if (code.length != 6 || code.any { it !in '0'..'9' } || port <= 0) {
            HiddenPairingNotify.showResult(context, "Type the 6 digits from the dialog.")
            return
        }
        if (!HiddenScreenBridge.isSupported()) {
            HiddenPairingNotify.showResult(context, "This phone needs Android 12 or newer.")
            return
        }
        val pending = goAsync()
        val app = context.applicationContext
        Thread {
            val message = try {
                HiddenScreenBridge.pair(code, port)
                "Paired. Open Pocket Assistant and tap Connect."
            } catch (error: Exception) {
                "Pairing failed. Open Pocket Assistant and tap Pair again."
            }
            HiddenPairingNotify.clear(app)
            HiddenPairingNotify.showResult(app, message)
            pending.finish()
        }.start()
    }
}
