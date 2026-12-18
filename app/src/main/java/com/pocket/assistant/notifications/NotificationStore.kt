package com.pocket.assistant.notifications

import android.app.Notification
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import com.pocket.assistant.core.matchesNotificationSnapshot

/** One notification on the phone. */
data class PhoneNotification(
    val app: String,
    val pkg: String,
    val title: String,
    val text: String,
    val time: Long,
    /** Android's stable key for this exact active notification. */
    val notificationKey: String
)

/** Result of a reply through a notification. */
sealed interface ReplyResult {
    data object Sent : ReplyResult
    data object NoAccess : ReplyResult
    data object NoMatch : ReplyResult
    data object NoReplyAction : ReplyResult
    data object Failed : ReplyResult
}

/**
 * Reads active notifications and sends quick replies through the notification
 * listener. No ADB is needed here. The user must allow Notification access in
 * the Settings tab one time.
 */
object NotificationStore {

    fun hasAccess(context: Context): Boolean {
        val flat = runCatching {
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        }.getOrNull().orEmpty()
        if (flat.isBlank()) return false
        val me = context.packageName
        return flat.split(':').any { item ->
            val component = ComponentName.unflattenFromString(item)
            component?.packageName == me || item.startsWith("$me/")
        }
    }

    fun active(context: Context): List<PhoneNotification> {
        val raw = PocketNotificationListener.active()
        if (raw == null) {
            if (hasAccess(context)) requestRebind(context)
            return emptyList()
        }
        val pm = context.packageManager
        val out = ArrayList<PhoneNotification>()
        val own = context.packageName
        for (sbn in raw) {
            val notification = sbn.notification ?: continue
            if (sbn.packageName == own) continue
            if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) continue
            if (sbn.isOngoing) continue
            val title = PocketNotificationListener.titleOf(notification)
            val text = PocketNotificationListener.textOf(notification)
            if (title.isBlank() && text.isBlank()) continue
            val app = runCatching {
                pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)).toString()
            }.getOrDefault(sbn.packageName)
            out += PhoneNotification(app, sbn.packageName, title, text, sbn.postTime, sbn.key)
        }
        return out
            .sortedByDescending { it.time }
            .distinctBy { it.notificationKey }
            .take(12)
    }

    /**
     * Replies only through the exact notification that was reviewed. Never searches
     * by contact-name substring, because that can select a different conversation.
     */
    fun replyToNotification(
        context: Context,
        notificationKey: String,
        expectedPackage: String,
        expectedIncomingText: String,
        expectedPostTime: Long,
        text: String
    ): ReplyResult {
        if (!hasAccess(context)) return ReplyResult.NoAccess
        if (notificationKey.isBlank() || expectedPackage.isBlank()) return ReplyResult.NoMatch
        val raw = PocketNotificationListener.active()
        if (raw == null) {
            requestRebind(context)
            return ReplyResult.NoMatch
        }
        val sbn = raw.firstOrNull {
            matchesNotificationSnapshot(
                currentKey = it.key,
                expectedKey = notificationKey,
                currentPackage = it.packageName,
                expectedPackage = expectedPackage,
                currentText = PocketNotificationListener.textOf(it.notification),
                expectedText = expectedIncomingText,
                currentPostTime = it.postTime,
                expectedPostTime = expectedPostTime
            ) && it.packageName != context.packageName &&
                it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0
        } ?: return ReplyResult.NoMatch
        val notification = sbn.notification ?: return ReplyResult.NoMatch
        val actions = notification.actions.orEmpty()
        for (action in actions) {
            val inputs = action.remoteInputs ?: continue
            val input = inputs.firstOrNull { it.allowFreeFormInput } ?: inputs.firstOrNull() ?: continue
            val pendingIntent = action.actionIntent ?: continue
            return try {
                val fillIn = Intent()
                val bundle = Bundle()
                bundle.putCharSequence(input.resultKey, text)
                RemoteInput.addResultsToIntent(arrayOf(input), fillIn, bundle)
                pendingIntent.send(context, 0, fillIn)
                ReplyResult.Sent
            } catch (error: Exception) {
                ReplyResult.Failed
            }
        }
        return ReplyResult.NoReplyAction
    }

    fun reply(context: Context, target: String, text: String, packageName: String? = null): ReplyResult {
        if (!hasAccess(context)) return ReplyResult.NoAccess
        val raw = PocketNotificationListener.active()
        if (raw == null) {
            requestRebind(context)
            return ReplyResult.NoMatch
        }
        val wanted = target.trim().lowercase()
        if (wanted.isEmpty()) return ReplyResult.NoMatch
        val sorted = raw.sortedByDescending { it.postTime }
        var matchedWithoutAction = false
        for (sbn in sorted) {
            if (packageName != null && sbn.packageName != packageName) continue
            val notification = sbn.notification ?: continue
            if (sbn.packageName == context.packageName) continue
            if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) continue
            val title = PocketNotificationListener.titleOf(notification)
            val body = PocketNotificationListener.textOf(notification)
            val haystack = "$title $body".lowercase()
            if (!haystack.contains(wanted)) continue
            val actions = notification.actions.orEmpty()
            for (action in actions) {
                val inputs = action.remoteInputs ?: continue
                val input = inputs.firstOrNull { it.allowFreeFormInput } ?: inputs.firstOrNull() ?: continue
                if (action.actionIntent == null) continue
                try {
                    val fillIn = Intent()
                    val bundle = Bundle()
                    bundle.putCharSequence(input.resultKey, text)
                    RemoteInput.addResultsToIntent(arrayOf(input), fillIn, bundle)
                    action.actionIntent.send(context, 0, fillIn)
                    return ReplyResult.Sent
                } catch (error: Exception) {
                    return ReplyResult.Failed
                }
            }
            matchedWithoutAction = true
        }
        return if (matchedWithoutAction) ReplyResult.NoReplyAction else ReplyResult.NoMatch
    }

    private fun requestRebind(context: Context) {
        runCatching {
            NotificationListenerService.requestRebind(
                ComponentName(context, PocketNotificationListener::class.java)
            )
        }
    }
}
