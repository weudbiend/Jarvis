package uz.jarvis.domain.assistant

import uz.jarvis.domain.tool.ToolSpec

/**
 * The only route to the AI provider: the app talks to our backend, the backend
 * holds the provider key (README §4, §30, §31).
 */
interface AssistantGateway {
    suspend fun decide(request: AgentTurnRequest): Result<AgentDecision>
}

/**
 * One turn of reasoning input. Everything here is deliberately compact — the
 * screen is summarised, memory is a short list, and history is trimmed
 * (README §17, §28, §33, §55).
 */
data class AgentTurnRequest(
    val conversationId: String,
    /** Null on follow-up steps, where the model is reacting to tool results. */
    val userMessage: String?,
    val toolResults: List<ToolOutcomeMessage> = emptyList(),
    val availableTools: List<ToolSpec>,
    val screenContext: String? = null,
    val memoryContext: String? = null,
    val conversationContext: String? = null,
    val languageTag: String,
    val tier: ModelTier,
    val stepIndex: Int = 0,
)

/** A tool result as the model sees it. */
data class ToolOutcomeMessage(
    val callId: String,
    val toolName: String,
    val ok: Boolean,
    val summary: String,
    val data: Map<String, String> = emptyMap(),
    /**
     * False when the tool ran but its effect could not be confirmed. The model
     * must not claim success in that case (README §54).
     */
    val verified: Boolean = true,
)
