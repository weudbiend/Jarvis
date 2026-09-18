package uz.jarvis.domain.assistant

import uz.jarvis.domain.tool.ToolCall
import uz.jarvis.domain.tool.ToolExecutionRecord

/**
 * One decision from the reasoning layer: either speak, or call tools, or ask
 * the user to confirm something (README §21).
 */
sealed interface AgentDecision {
    data class Respond(val text: String) : AgentDecision
    data class CallTools(val calls: List<ToolCall>) : AgentDecision
    data class AskUser(val question: String) : AgentDecision
    data class Failed(val reason: String, val recoverable: Boolean) : AgentDecision
}

/** Why the agent loop stopped. Reported honestly, including on failure (README §29). */
enum class AgentStopReason {
    COMPLETED,
    NEEDS_USER_INPUT,
    NEEDS_CONFIRMATION,
    STEP_LIMIT_REACHED,

    /** The overall time budget for one request ran out (master instruction §28). */
    BUDGET_EXHAUSTED,
    UNRECOVERABLE_FAILURE,
    CANCELLED,
    OFFLINE,
}

/** The outcome of one user turn. */
data class AgentOutcome(
    val reply: AssistantMessage,
    val stopReason: AgentStopReason,
    val executions: List<ToolExecutionRecord> = emptyList(),
    val pendingConfirmation: PendingConfirmation? = null,
) {
    val succeeded: Boolean get() = stopReason == AgentStopReason.COMPLETED
}

/**
 * A sensitive action waiting for an explicit yes (README §23). Silence is never
 * confirmation, so this survives only until the user answers or cancels.
 */
data class PendingConfirmation(
    /** What will happen, phrased for the user. Rendered with a localised template. */
    val action: String,
    val call: ToolCall,
    val createdAtEpochMillis: Long,
)

/** Progress events the UI and the voice session observe while a turn runs. */
sealed interface AgentEvent {

    /**
     * A piece of the answer, while the model is still writing it. Several of
     * these arrive before [Speaking], and together they spell the same text.
     */
    data class PartialReply(val text: String) : AgentEvent
    data class Thinking(val note: String) : AgentEvent
    data class ToolStarted(val toolName: String) : AgentEvent
    data class ToolFinished(val record: ToolExecutionRecord) : AgentEvent
    data class Speaking(val message: AssistantMessage) : AgentEvent
    data class Finished(val outcome: AgentOutcome) : AgentEvent
}
