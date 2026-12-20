package com.pocket.assistant.core

/**
 * A bounded, model-neutral execution loop for a sequence of capability calls.
 *
 * The model may propose a plan, but this class only executes registered
 * capabilities through [AiSystemBridge]. It never interprets arbitrary code.
 * A plan stops at the first unavailable, invalid, unapproved, or failed step
 * so later actions cannot run on top of an unexpected state.
 */
data class CapabilityCall(
    val id: String,
    val arguments: Map<String, String> = emptyMap()
)

data class CapabilityStepResult(
    val index: Int,
    val call: CapabilityCall,
    val execution: CapabilityExecution
)

data class CapabilityPlanResult(
    val steps: List<CapabilityStepResult>,
    val stoppedEarly: Boolean,
    val reason: String
) {
    val completed: Boolean
        get() = !stoppedEarly && steps.all { it.execution.completed }
}

/**
 * Executes short plans in order. Approval is scoped to a specific call id
 * and must be supplied by the app's user-approval layer for this invocation.
 */
class CapabilityPlanExecutor(
    private val bridge: AiSystemBridge,
    private val maxSteps: Int = DEFAULT_MAX_STEPS
) {
    init {
        require(maxSteps in 1..MAX_ALLOWED_STEPS) {
            "Plan length must be between 1 and $MAX_ALLOWED_STEPS."
        }
    }

    fun execute(
        calls: List<CapabilityCall>,
        approvedCallIndexes: Set<Int> = emptySet()
    ): CapabilityPlanResult {
        if (calls.isEmpty()) {
            return CapabilityPlanResult(emptyList(), stoppedEarly = false, reason = "The plan is empty.")
        }
        if (calls.size > maxSteps) {
            return CapabilityPlanResult(
                emptyList(),
                stoppedEarly = true,
                reason = "Plan has ${calls.size} steps; the limit is $maxSteps."
            )
        }
        if (approvedCallIndexes.any { it !in calls.indices }) {
            return CapabilityPlanResult(
                emptyList(),
                stoppedEarly = true,
                reason = "Approval refers to a step that is not in this plan."
            )
        }

        val results = mutableListOf<CapabilityStepResult>()
        for ((index, call) in calls.withIndex()) {
            val execution = bridge.execute(
                id = call.id,
                arguments = call.arguments,
                approved = index in approvedCallIndexes
            )
            results += CapabilityStepResult(index, call, execution)
            if (!execution.completed) {
                return CapabilityPlanResult(
                    steps = results,
                    stoppedEarly = true,
                    reason = "Stopped at step ${index + 1}: ${execution.message}"
                )
            }
        }
        return CapabilityPlanResult(
            steps = results,
            stoppedEarly = false,
            reason = "All ${results.size} steps completed."
        )
    }

    companion object {
        const val DEFAULT_MAX_STEPS = 5
        const val MAX_ALLOWED_STEPS = 10
    }
}
