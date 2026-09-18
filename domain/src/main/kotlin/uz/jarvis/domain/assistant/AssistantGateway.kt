package uz.jarvis.domain.assistant

import uz.jarvis.domain.tool.ToolSpec

/**
 * The only route to the AI provider: the app talks to our backend, the backend
 * holds the provider key (README §4, §30, §31).
 */
interface AssistantGateway {
    suspend fun decide(request: AgentTurnRequest): Result<AgentDecision>

    /**
     * The same turn, with the prose reported as the model writes it.
     *
     * [onText] receives each piece of the answer so the device can start
     * speaking the first sentence instead of waiting for the last — the
     * difference between a wait of a few hundred milliseconds and a wait of
     * several seconds, which is most of what "slow" means to someone talking to
     * an assistant.
     *
     * The default keeps working for any gateway that has nothing to stream: the
     * answer simply arrives in one piece.
     */
    suspend fun decideStreaming(
        request: AgentTurnRequest,
        onText: (String) -> Unit,
    ): Result<AgentDecision> = decide(request)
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
