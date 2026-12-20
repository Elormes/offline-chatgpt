package com.pocket.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiSystemBridgeTest {

    @Test fun newlyRegisteredCapabilityAppearsInLiveSnapshotAndCanBeRemoved() {
        val bridge = AiSystemBridge()
        val descriptor = CapabilityDescriptor(
            id = "device.read_battery",
            title = "Read battery",
            description = "Read the current battery level."
        )

        assertTrue(bridge.snapshot().isEmpty())
        bridge.register(descriptor) { CapabilityResult(true, "Battery is at 80%.") }

        assertEquals(listOf(descriptor), bridge.snapshot())
        assertTrue(bridge.unregister("device.read_battery"))
        assertTrue(bridge.snapshot().isEmpty())
        assertFalse(bridge.unregister("device.read_battery"))
    }

    @Test fun availabilityIsCheckedAtSnapshotAndExecutionTime() {
        val bridge = AiSystemBridge()
        var connected = false
        bridge.register(
            descriptor = CapabilityDescriptor("screen.inspect", "Inspect screen", "Read visible UI."),
            availability = { CapabilityAvailability(connected, "Connect the built-in ADB bridge.") },
            handler = { CapabilityResult(true, "Screen read.") }
        )

        assertTrue(bridge.snapshot().isEmpty())
        assertEquals(
            CapabilityStatus.UNAVAILABLE,
            bridge.execute("screen.inspect", emptyMap()).status
        )

        connected = true
        assertEquals(1, bridge.snapshot().size)
        assertEquals(CapabilityStatus.COMPLETED, bridge.execute("screen.inspect", emptyMap()).status)
    }

    @Test fun requiredAndUnknownArgumentsAreRejectedBeforeExecution() {
        val bridge = AiSystemBridge()
        bridge.register(
            CapabilityDescriptor(
                id = "notes.save",
                title = "Save note",
                description = "Save a note.",
                arguments = listOf(CapabilityArgument("text", "Note contents."))
            )
        ) { CapabilityResult(true, "Saved.") }

        assertEquals(
            CapabilityStatus.INVALID_ARGUMENTS,
            bridge.execute("notes.save", emptyMap()).status
        )
        assertEquals(
            CapabilityStatus.INVALID_ARGUMENTS,
            bridge.execute("notes.save", mapOf("text" to "hello", "extra" to "no")).status
        )
    }

    @Test fun externalSideEffectsRequireExplicitApproval() {
        val bridge = AiSystemBridge()
        var executed = false
        bridge.register(
            CapabilityDescriptor(
                id = "message.send",
                title = "Send message",
                description = "Send a message to a contact.",
                arguments = listOf(CapabilityArgument("text", "Message body.")),
                risk = CapabilityRisk.EXTERNAL_SIDE_EFFECT
            )
        ) {
            executed = true
            CapabilityResult(true, "Message sent.")
        }

        val blocked = bridge.execute("message.send", mapOf("text" to "Hello"))
        assertEquals(CapabilityStatus.APPROVAL_REQUIRED, blocked.status)
        assertFalse(executed)

        val approved = bridge.execute("message.send", mapOf("text" to "Hello"), approved = true)
        assertEquals(CapabilityStatus.COMPLETED, approved.status)
        assertTrue(executed)
    }

    @Test fun unavailableCapabilityCanStillBeRoutedSoDispatcherCanExplainSetup() {
        val bridge = AiSystemBridge()
        bridge.register(
            descriptor = CapabilityDescriptor(
                id = "screen.task",
                title = "Do a task on screen",
                description = "Perform a task in an installed app.",
                arguments = listOf(CapabilityArgument("task", "What to do."))
            ),
            availability = { CapabilityAvailability(false, "Connect the hidden screen.") }
        )

        assertTrue(bridge.availabilityReport().contains("UNAVAILABLE"))
        assertEquals(
            CapabilityStatus.COMPLETED,
            bridge.validateRequest("screen.task", mapOf("task" to "Open settings")).status
        )
        assertEquals(
            CapabilityStatus.UNAVAILABLE,
            bridge.execute("screen.task", mapOf("task" to "Open settings")).status
        )
    }

    @Test fun handlerFailureIsReportedAsFailureNotSuccess() {
        val bridge = AiSystemBridge()
        bridge.register(
            CapabilityDescriptor("device.open", "Open app", "Open an installed app.")
        ) { CapabilityResult(false, "Android rejected the launch.") }

        val result = bridge.execute("device.open", emptyMap())
        assertEquals(CapabilityStatus.FAILED, result.status)
        assertFalse(result.completed)
        assertTrue(result.message.contains("rejected"))
    }
}
