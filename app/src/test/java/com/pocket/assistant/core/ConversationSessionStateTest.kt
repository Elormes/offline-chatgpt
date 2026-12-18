package com.pocket.assistant.core

import org.junit.Assert.*
import org.junit.Test

class ConversationSessionStateTest {
    @Test fun startsOnlyWithExplicitTargetAndApp() {
        val state = ConversationSessionState.idle().start(
            "Maya", "com.example.chat", ConversationMode.SUPERVISED, 3
        )
        assertTrue(state.active)
        assertEquals("Maya", state.target)
        assertEquals(3, state.maxReplies)
        assertEquals(0, state.handledReplies)
    }

    @Test fun stopsAtConfiguredReplyLimit() {
        var state = ConversationSessionState.idle().start(
            "Maya", "com.example.chat", ConversationMode.AUTO_REPLY, 2
        )
        state = state.recordReply()
        assertTrue(state.active)
        state = state.recordReply()
        assertFalse(state.active)
        assertEquals(2, state.handledReplies)
        assertTrue(state.status.contains("limit reached"))
    }

    @Test fun stopPreventsFurtherReplyCounting() {
        val started = ConversationSessionState.idle().start(
            "Maya", "com.example.chat", ConversationMode.SUPERVISED, 5
        )
        val stopped = started.stop()
        assertFalse(stopped.active)
        assertEquals(0, stopped.recordReply().handledReplies)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBlankTarget() {
        ConversationSessionState.idle().start("", "com.example.chat", ConversationMode.SUPERVISED)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnboundedLimit() {
        ConversationSessionState.idle().start("Maya", "com.example.chat", ConversationMode.AUTO_REPLY, 21)
    }

    @Test fun notificationMatchingRequiresExactAppAndTitle() {
        assertTrue(matchesConversationNotification(
            "com.example.chat", "Maya", "com.example.chat", "maya"
        ))
        assertFalse(matchesConversationNotification(
            "com.example.other", "Maya", "com.example.chat", "Maya"
        ))
        assertFalse(matchesConversationNotification(
            "com.example.chat", "Maya's group", "com.example.chat", "Maya"
        ))
        assertFalse(matchesConversationNotification(
            "com.example.chat", "A message mentioning Maya", "com.example.chat", "Maya"
        ))
    }

    @Test fun notificationMatchingRejectsBlankTarget() {
        assertFalse(matchesConversationNotification(
            "com.example.chat", "Maya", "com.example.chat", " "
        ))
    }

    @Test fun notificationSnapshotMustStillMatchExactly() {
        assertTrue(matchesNotificationSnapshot(
            "key-1", "key-1", "com.example.chat", "com.example.chat",
            "Are you free?", "Are you free?", 100L, 100L
        ))
        assertFalse(matchesNotificationSnapshot(
            "key-1", "key-1", "com.example.chat", "com.example.chat",
            "A newer message", "Are you free?", 101L, 100L
        ))
        assertFalse(matchesNotificationSnapshot(
            "key-2", "key-1", "com.example.chat", "com.example.chat",
            "Are you free?", "Are you free?", 100L, 100L
        ))
        assertFalse(matchesNotificationSnapshot(
            "key-1", "key-1", "com.example.other", "com.example.chat",
            "Are you free?", "Are you free?", 100L, 100L
        ))
    }
}
