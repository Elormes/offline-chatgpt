package com.pocket.assistant.core

/**
 * Model-neutral contract between the AI and the Android system.
 *
 * Models see only [CapabilityDescriptor] values. They never receive Android
 * objects, shell access, or direct references to capability implementations.
 * The app owns registration, availability checks, argument validation and
 * execution.
 */
enum class CapabilityRisk {
    READ_ONLY,
    REVERSIBLE,
    EXTERNAL_SIDE_EFFECT,
    SENSITIVE
}

data class CapabilityArgument(
    val name: String,
    val description: String,
    val required: Boolean = true
)

data class CapabilityDescriptor(
    val id: String,
    val title: String,
    val description: String,
    val arguments: List<CapabilityArgument> = emptyList(),
    val risk: CapabilityRisk = CapabilityRisk.READ_ONLY
)

data class CapabilityAvailability(
    val available: Boolean,
    val reason: String = ""
)

data class CapabilityResult(
    val success: Boolean,
    val message: String,
    val data: Map<String, String> = emptyMap()
)

enum class CapabilityStatus {
    COMPLETED,
    NOT_FOUND,
    UNAVAILABLE,
    INVALID_ARGUMENTS,
    APPROVAL_REQUIRED,
    FAILED
}

data class CapabilityExecution(
    val status: CapabilityStatus,
    val message: String,
    val data: Map<String, String> = emptyMap()
) {
    val completed: Boolean get() = status == CapabilityStatus.COMPLETED
}

/**
 * A live registry of capabilities currently provided by this installation.
 *
 * Registration is the extension point: adding a new provider makes it
 * discoverable on the next snapshot without changing the model-facing
 * contract. Removing a provider immediately removes it from future snapshots.
 */
class AiSystemBridge {

    private data class Entry(
        val descriptor: CapabilityDescriptor,
        val availability: () -> CapabilityAvailability,
        val handler: ((Map<String, String>) -> CapabilityResult)?
    )

    private val entries = linkedMapOf<String, Entry>()

    @Synchronized
    fun register(
        descriptor: CapabilityDescriptor,
        availability: () -> CapabilityAvailability = { CapabilityAvailability(true) },
        handler: ((Map<String, String>) -> CapabilityResult)? = null
    ) {
        require(descriptor.id.isNotBlank()) { "Capability id cannot be blank." }
        require(descriptor.id.matches(Regex("[a-z][a-z0-9_.-]*"))) {
            "Capability id must use lowercase letters, numbers, dots, underscores or hyphens."
        }
        require(descriptor.arguments.map { it.name }.distinct().size == descriptor.arguments.size) {
            "Capability argument names must be unique."
        }
        entries[descriptor.id] = Entry(descriptor, availability, handler)
    }

    @Synchronized
    fun unregister(id: String): Boolean = entries.remove(id) != null

    /** Returns fresh availability for every registered capability. */
    @Synchronized
    fun snapshot(): List<CapabilityDescriptor> =
        entries.values.mapNotNull { entry ->
            val state = runCatching(entry.availability).getOrElse {
                CapabilityAvailability(false, "Availability check failed.")
            }
            if (state.available) entry.descriptor else null
        }

    /** Human/model-readable inventory including why unavailable tools are hidden. */
    @Synchronized
    fun availabilityReport(): String = buildString {
        appendLine("AI-HUB live system capabilities:")
        if (entries.isEmpty()) {
            appendLine("- No system capabilities are registered.")
        } else {
            entries.values.forEach { entry ->
                val state = runCatching(entry.availability).getOrElse {
                    CapabilityAvailability(false, "Availability check failed.")
                }
                val descriptor = entry.descriptor
                append("- ${descriptor.id}: ${descriptor.title} [")
                append(if (state.available) "AVAILABLE" else "UNAVAILABLE")
                append("] Risk: ${descriptor.risk}. ${descriptor.description}")
                if (!state.available && state.reason.isNotBlank()) append(" Reason: ${state.reason}")
                appendLine()
                descriptor.arguments.forEach { argument ->
                    appendLine("  - ${argument.name}${if (argument.required) " (required)" else " (optional)"}: ${argument.description}")
                }
            }
        }
        append("Only registered capabilities can execute. Never invent a tool or claim success without a completed result.")
    }

    /** Validates a model request without executing the capability. */
    @Synchronized
    fun validateRequest(id: String, arguments: Map<String, String>): CapabilityExecution {
        val entry = entries[id]
            ?: return CapabilityExecution(CapabilityStatus.NOT_FOUND, "Capability '$id' is not registered.")
        val state = runCatching(entry.availability).getOrElse {
            CapabilityAvailability(false, "Availability check failed.")
        }
        if (!state.available) {
            return CapabilityExecution(
                CapabilityStatus.UNAVAILABLE,
                state.reason.ifBlank { "Capability '$id' is currently unavailable." }
            )
        }
        val allowedNames = entry.descriptor.arguments.map { it.name }.toSet()
        val unknown = arguments.keys - allowedNames
        val missing = entry.descriptor.arguments
            .filter { it.required && arguments[it.name].isNullOrBlank() }
            .map { it.name }
        if (unknown.isNotEmpty() || missing.isNotEmpty()) {
            val details = buildList {
                if (missing.isNotEmpty()) add("Missing required arguments: ${missing.joinToString()}.")
                if (unknown.isNotEmpty()) add("Unknown arguments: ${unknown.joinToString()}.")
            }.joinToString(" ")
            return CapabilityExecution(CapabilityStatus.INVALID_ARGUMENTS, details)
        }
        return CapabilityExecution(CapabilityStatus.COMPLETED, "Capability request validated.")
    }

    /**
     * Executes only a registered capability. External or sensitive actions
     * require a separate, explicit approval from the app's UI/policy layer.
     */
    @Synchronized
    fun execute(
        id: String,
        arguments: Map<String, String>,
        approved: Boolean = false
    ): CapabilityExecution {
        val entry = entries[id]
            ?: return CapabilityExecution(CapabilityStatus.NOT_FOUND, "Capability '$id' is not registered.")

        val state = runCatching(entry.availability).getOrElse {
            CapabilityAvailability(false, "Availability check failed.")
        }
        if (!state.available) {
            return CapabilityExecution(
                CapabilityStatus.UNAVAILABLE,
                state.reason.ifBlank { "Capability '$id' is currently unavailable." }
            )
        }

        val allowedNames = entry.descriptor.arguments.map { it.name }.toSet()
        val unknown = arguments.keys - allowedNames
        val missing = entry.descriptor.arguments
            .filter { it.required && arguments[it.name].isNullOrBlank() }
            .map { it.name }
        if (unknown.isNotEmpty() || missing.isNotEmpty()) {
            val details = buildList {
                if (missing.isNotEmpty()) add("Missing required arguments: ${missing.joinToString()}.")
                if (unknown.isNotEmpty()) add("Unknown arguments: ${unknown.joinToString()}.")
            }.joinToString(" ")
            return CapabilityExecution(CapabilityStatus.INVALID_ARGUMENTS, details)
        }

        if (entry.descriptor.risk == CapabilityRisk.EXTERNAL_SIDE_EFFECT ||
            entry.descriptor.risk == CapabilityRisk.SENSITIVE
        ) {
            if (!approved) {
                return CapabilityExecution(
                    CapabilityStatus.APPROVAL_REQUIRED,
                    "Approval is required before ${entry.descriptor.title.lowercase()}."
                )
            }
        }

        val handler = entry.handler ?: return CapabilityExecution(
            CapabilityStatus.UNAVAILABLE,
            "Capability '$id' is registered for discovery but has no direct executor."
        )

        return try {
            val result = handler(arguments)
            CapabilityExecution(
                if (result.success) CapabilityStatus.COMPLETED else CapabilityStatus.FAILED,
                result.message,
                result.data
            )
        } catch (error: Exception) {
            CapabilityExecution(
                CapabilityStatus.FAILED,
                error.message?.takeIf { it.isNotBlank() } ?: "Capability execution failed."
            )
        }
    }
}
