package com.pocket.assistant.notifications

import android.app.Notification
import android.content.ComponentName
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Reads notifications and sends replies for the user. Android binds this
 * service only after the user turns on Notification access for the app.
 */
class PocketNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        instance = this
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        var instance: PocketNotificationListener? = null
            private set

        fun active(): Array<StatusBarNotification>? {
            val service = instance ?: return null
            return runCatching { service.activeNotifications }.getOrNull()
        }

        /** Active media sessions are available only after notification access is granted. */
        fun activeMediaControllers(): List<MediaController>? {
            val service = instance ?: return null
            return runCatching {
                val manager = service.getSystemService(MediaSessionManager::class.java)
                manager?.getActiveSessions(ComponentName(service, PocketNotificationListener::class.java))
            }.getOrNull()
        }

        fun titleOf(notification: Notification): String {
            val extras = notification.extras ?: Bundle()
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val conversation = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString().orEmpty()
            return title.ifBlank { conversation }.trim()
        }

        fun textOf(notification: Notification): String {
            val extras = notification.extras ?: Bundle()
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            if (text.isNotBlank()) return text.trim()
            val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
            if (big.isNotBlank()) return big.trim()
            val summary = extras.getCharSequence("android.summaryText")?.toString().orEmpty()
            if (summary.isNotBlank()) return summary.trim()
            val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            if (messages != null) {
                val last = messages.lastOrNull() as? Bundle
                if (last != null) {
                    return last.getCharSequence("text")?.toString()?.trim().orEmpty()
                }
            }
            return ""
        }
    }
}
