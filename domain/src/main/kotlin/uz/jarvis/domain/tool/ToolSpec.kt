package uz.jarvis.domain.tool

import uz.jarvis.domain.permission.DeviceCapability

/** JSON-schema-compatible parameter types the tool contract supports. */
enum class ParameterType { STRING, INTEGER, NUMBER, BOOLEAN }

/**
 * A single tool input. The engine validates against this before execution
 * (README §20 — "The tool validates inputs before execution").
 */
data class ToolParameter(
    val name: String,
    val type: ParameterType,
    val description: String,
    val required: Boolean = true,
    /** Restricts a STRING parameter to a closed set. */
    val allowedValues: List<String> = emptyList(),
    val minimum: Double? = null,
    val maximum: Double? = null,
)

/**
 * How dangerous an action is. Drives the confirmation system (README §23).
 */
enum class ToolSensitivity {
    /** Harmless and reversible: open an app, scroll, read the screen. */
    ROUTINE,

    /** Leaves the device or costs the user something: SMS, calls, web requests. */
    ELEVATED,

    /** Irreversible, financial, or security-relevant. Always confirmed. */
    CRITICAL,
}

/**
 * What the agent should do after the tool runs, so that success is verified
 * rather than assumed (README §21, §54).
 */
enum class VerificationPolicy {
    /** Nothing to verify — the tool's own result is the answer. */
    NONE,

    /** Re-observe the screen and let the model judge the new state. */
    OBSERVE_SCREEN,
}

/**
 * The contract of one tool: name, description, input schema, permission
 * requirements and confirmation rules (README §19).
 */
data class ToolSpec(
    val name: String,
    val description: String,
    val parameters: List<ToolParameter> = emptyList(),
    val requiredCapabilities: Set<DeviceCapability> = emptySet(),
    val sensitivity: ToolSensitivity = ToolSensitivity.ROUTINE,
    val verification: VerificationPolicy = VerificationPolicy.NONE,
    /** Read-only tools never change device state and are safe to retry. */
    val readOnly: Boolean = false,
    /** Tools that work without the backend, used in offline mode (README §35). */
    val availableOffline: Boolean = true,
) {
    init {
        require(name.isNotBlank()) { "Tool name must not be blank" }
        require(parameters.distinctBy { it.name }.size == parameters.size) {
            "Tool '$name' declares duplicate parameters"
        }
    }

    fun parameter(name: String): ToolParameter? = parameters.firstOrNull { it.name == name }

    /** Confirmation is mandatory for CRITICAL tools regardless of user settings. */
    val alwaysRequiresConfirmation: Boolean get() = sensitivity == ToolSensitivity.CRITICAL
}
