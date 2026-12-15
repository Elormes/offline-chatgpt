package com.pocket.assistant.hidden

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import com.pocket.assistant.MainActivity

/**
 * The pairing dialog must stay open while the app pairs. Both apps are not
 * visible at once on the same screen, so the prompt is a notification. The user
 * types the six-digit code in the reply box, and the dialog stays open.
 */
internal object HiddenPairingNotify {
    const val ACTION_PAIR_CODE = "com.pocket.assistant.action.PAIR_CODE"
    const val EXTRA_PORT = "port"
    const val EXTRA_CODE = "code"

    private const val CHANNEL = "hidden_pairing"
    private const val PROMPT_ID = 4201
    private const val RESULT_ID = 4202

    fun showPrompt(context: Context, port: Int) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(context, manager)
        val reply = RemoteInput.Builder(EXTRA_CODE)
            .setLabel("6-digit code")
            .build()
        val intent = Intent(context, PairingReplyReceiver::class.java)
            .setAction(ACTION_PAIR_CODE)
            .putExtra(EXTRA_PORT, port)
        val pending = PendingIntent.getBroadcast(
            context,
            port,
            intent,
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val action = Notification.Action.Builder(null, "Enter code", pending)
            .addRemoteInput(reply)
            .setAllowGeneratedReplies(false)
            .build()
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE
        )
        val text = "Wireless debugging dialog found. Type the 6-digit code."
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Pocket Assistant")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(action)
            .build()
        runCatching { manager.notify(PROMPT_ID, notification) }
    }

    fun clear(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching { manager.cancel(PROMPT_ID) }
    }

    fun showResult(context: Context, text: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(context, manager)
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Pocket Assistant")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .build()
        runCatching { manager.notify(RESULT_ID, notification) }
    }

    private fun ensureChannel(context: Context, manager: NotificationManager) {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Hidden screen pairing", NotificationManager.IMPORTANCE_HIGH)
        )
    }
}
