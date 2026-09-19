package uz.jarvis.domain.tool

/**
 * Why a tool failed. The agent uses this to decide whether to retry, re-plan,
 * ask the user for something, or stop and report honestly (README §29).
 */
enum class ToolErrorCode {
    MISSING_PERMISSION,
    SERVICE_UNAVAILABLE,

    /**
     * The service is bound and hands over nothing.
     *
     * Different from [SERVICE_UNAVAILABLE] in the only way that matters: the
     * switch is already on, so "grant this permission" is the wrong sentence
     * and sends the user to a settings page that agrees with them. The remedy
     * is to turn it off and on again.
     */
    SERVICE_BLIND,
    INVALID_ARGUMENTS,
    TARGET_NOT_FOUND,
    APP_NOT_INSTALLED,
    AMBIGUOUS_TARGET,
    CONFIRMATION_REQUIRED,
    CONFIRMATION_DECLINED,
    NOT_SUPPORTED_ON_DEVICE,
    NETWORK_UNAVAILABLE,
    TIMEOUT,
    VERIFICATION_FAILED,
    INTERNAL_ERROR,
}

/**
 * The outcome of one tool execution.
 *
 * [Success.verified] is deliberately explicit: a tool that could not confirm
 * its own effect must say so instead of reporting plain success
 * (README §29, §54 — "Do not fabricate success").
 */
sealed interface ToolResult {

    data class Success(
        /** One short human-readable line, safe to speak aloud. */
        val summary: String,
        /** Structured payload handed back to the model. Keep it compact (README §17). */
        val data: Map<String, String> = emptyMap(),
        val verified: Boolean = true,
    ) : ToolResult

    data class Failure(
        val code: ToolErrorCode,
        val message: String,
        /** True when retrying or re-planning could still succeed. */
        val recoverable: Boolean = true,
        /** Set when the failure is a missing capability, to drive the UI. */
        val missingCapability: String? = null,
    ) : ToolResult

    /**
     * The tool was not executed because the user must confirm it first
     * (README §23). The agent surfaces [prompt] and waits for an explicit answer.
     */
    data class NeedsConfirmation(
        /**
         * What the tool is about to do, phrased for a person. The voice and UI
         * layers wrap it in a localised "…. Confirm?" template rather than the
         * engine hardcoding English.
         */
        val action: String,
        val toolName: String,
        val arguments: Map<String, Any?>,
    ) : ToolResult

    val isSuccess: Boolean get() = this is Success
}
