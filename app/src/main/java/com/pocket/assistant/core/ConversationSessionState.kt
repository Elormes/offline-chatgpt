package com.pocket.assistant.core

/** Explicitly scoped messaging session. */
enum class ConversationMode { SUPERVISED, AUTO_REPLY }

data class ConversationSessionState(
    val active: Boolean = false,
    val target: String = "",
    val packageName: String = "",
    val mode: ConversationMode = ConversationMode.SUPERVISED,
    val handledReplies: Int = 0,
    val maxReplies: Int = 8,
    val status: String = "No conversation session is running."
) {
    fun start(target: String, packageName: String, mode: ConversationMode, maxReplies: Int = 8): ConversationSessionState {
        require(target.isNotBlank()) { "Choose a contact or conversation first." }
        require(packageName.isNotBlank()) { "Choose the messaging app first." }
        require(maxReplies in 1..20) { "Session limit must be between 1 and 20 replies." }
        return copy(
            active = true,
            target = target.trim(),
            packageName = packageName.trim(),
            mode = mode,
            handledReplies = 0,
            maxReplies = maxReplies,
            status = "Running with ${mode.name.lowercase().replace('_', ' ')} for $target."
        )
    }

    fun recordReply(): ConversationSessionState {
        if (!active) return this
        val count = handledReplies + 1
        return if (count >= maxReplies) copy(
            active = false,
            handledReplies = count,
            status = "Session limit reached. Conversation session stopped."
        ) else copy(handledReplies = count, status = "Handled $count of $maxReplies replies.")
    }

    fun stop(reason: String = "Conversation session stopped.") =
        copy(active = false, status = reason)

    companion object {
        fun idle() = ConversationSessionState()
    }
}


/**
 * A conversation session must match the exact selected app and notification title.
 * Message bodies are deliberately excluded from contact matching.
 */
fun matchesConversationNotification(
    notificationPackage: String,
    notificationTitle: String,
    selectedPackage: String,
    selectedTarget: String
): Boolean {
    return notificationPackage.equals(selectedPackage.trim(), ignoreCase = true) &&
        notificationTitle.trim().equals(selectedTarget.trim(), ignoreCase = true) &&
        selectedTarget.isNotBlank()
}


/** Confirms a notification is still the exact snapshot the user reviewed. */
fun matchesNotificationSnapshot(
    currentKey: String,
    expectedKey: String,
    currentPackage: String,
    expectedPackage: String,
    currentText: String,
    expectedText: String,
    currentPostTime: Long,
    expectedPostTime: Long
): Boolean {
    return currentKey == expectedKey &&
        currentPackage == expectedPackage &&
        currentText == expectedText &&
        currentPostTime == expectedPostTime
}
