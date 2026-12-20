package com.pocket.assistant.core

import org.junit.Assert.*
import org.junit.Test

class CapabilityPlanExecutorTest {

    @Test fun executesRegisteredCallsInOrderAndReturnsRealResults() {
        val bridge = AiSystemBridge()
        val order = mutableListOf<String>()
        for (id in listOf("device.first", "device.second")) {
            bridge.register(
                CapabilityDescriptor(id, id, "Test capability.")
            ) {
                order += id
                CapabilityResult(true, "$id finished.")
            }
        }

        val result = CapabilityPlanExecutor(bridge).execute(
            listOf(CapabilityCall("device.first"), CapabilityCall("device.second"))
        )

        assertTrue(result.completed)
        assertEquals(listOf("device.first", "device.second"), order)
        assertEquals(2, result.steps.size)
        assertEquals("device.second finished.", result.steps.last().execution.message)
    }

    @Test fun stopsImmediatelyWhenARequiredApprovalIsMissing() {
        val bridge = AiSystemBridge()
        val order = mutableListOf<String>()
        bridge.register(
            CapabilityDescriptor(
                "message.send", "Send message", "Send a message.",
                risk = CapabilityRisk.EXTERNAL_SIDE_EFFECT
            )
        ) {
            order += "send"
            CapabilityResult(true, "Sent.")
        }
        bridge.register(CapabilityDescriptor("device.after", "After", "Must not run.")) {
            order += "after"
            CapabilityResult(true, "Ran.")
        }

        val result = CapabilityPlanExecutor(bridge).execute(
            listOf(CapabilityCall("message.send"), CapabilityCall("device.after"))
        )

        assertFalse(result.completed)
        assertTrue(result.stoppedEarly)
        assertEquals(CapabilityStatus.APPROVAL_REQUIRED, result.steps.single().execution.status)
        assertTrue(order.isEmpty())
    }

    @Test fun approvedCallRunsAndThenTheNextStepCanContinue() {
        val bridge = AiSystemBridge()
        val order = mutableListOf<String>()
        bridge.register(
            CapabilityDescriptor(
                "message.send", "Send message", "Send a message.",
                risk = CapabilityRisk.EXTERNAL_SIDE_EFFECT
            )
        ) {
            order += "send"
            CapabilityResult(true, "Sent.")
        }
        bridge.register(CapabilityDescriptor("device.after", "After", "Follow-up.")) {
            order += "after"
            CapabilityResult(true, "Done.")
        }

        val result = CapabilityPlanExecutor(bridge).execute(
            listOf(CapabilityCall("message.send"), CapabilityCall("device.after")),
            approvedCallIndexes = setOf(0)
        )

        assertTrue(result.completed)
        assertEquals(listOf("send", "after"), order)
    }

    @Test fun failedStepPreventsLaterStepsFromRunning() {
        val bridge = AiSystemBridge()
        var laterRan = false
        bridge.register(CapabilityDescriptor("device.fail", "Fail", "Fails.")) {
            CapabilityResult(false, "Provider failed.")
        }
        bridge.register(CapabilityDescriptor("device.later", "Later", "Must not run.")) {
            laterRan = true
            CapabilityResult(true, "Done.")
        }

        val result = CapabilityPlanExecutor(bridge).execute(
            listOf(CapabilityCall("device.fail"), CapabilityCall("device.later"))
        )

        assertEquals(CapabilityStatus.FAILED, result.steps.single().execution.status)
        assertFalse(laterRan)
    }

    @Test fun rejectsPlansLongerThanConfiguredLimitBeforeRunningAnything() {
        val bridge = AiSystemBridge()
        var ran = false
        bridge.register(CapabilityDescriptor("device.run", "Run", "Run.")) {
            ran = true
            CapabilityResult(true, "Done.")
        }

        val result = CapabilityPlanExecutor(bridge, maxSteps = 2).execute(
            List(3) { CapabilityCall("device.run") }
        )

        assertTrue(result.stoppedEarly)
        assertTrue(result.steps.isEmpty())
        assertFalse(ran)
    }
}
