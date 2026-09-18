package uz.jarvis.data.repository

import uz.jarvis.core.common.Logger
import uz.jarvis.core.common.NoOpLogger
import uz.jarvis.core.tools.ToolSchema
import uz.jarvis.data.remote.AssistantMessageRequest
import uz.jarvis.data.remote.JarvisApi
import uz.jarvis.data.remote.ToolResultDto
import uz.jarvis.domain.assistant.AgentDecision
import uz.jarvis.domain.assistant.AgentTurnRequest
import uz.jarvis.domain.assistant.AssistantGateway
import uz.jarvis.domain.assistant.AssistantGatewayFailure
import uz.jarvis.domain.tool.ToolCall
import java.io.IOException

/**
 * Sends one reasoning turn to our backend and maps the answer back into an
 * [AgentDecision].
 *
 * Everything the model may do is described by the tool schemas sent here — the
 * AI has no other route into the device (README §20, §25).
 */
class BackendAssistantGateway(
    private val api: JarvisApi,
    private val logger: Logger = NoOpLogger,
) : AssistantGateway {

    override suspend fun decide(request: AgentTurnRequest): Result<AgentDecision> = try {
        val response = api.assistantMessage(
            AssistantMessageRequest(
                conversationId = request.conversationId,
                message = request.userMessage,
                toolResults = request.toolResults.map { outcome ->
                    ToolResultDto(
                        callId = outcome.callId,
                        tool = outcome.toolName,
                        ok = outcome.ok,
                        summary = outcome.summary,
                        data = outcome.data,
                        verified = outcome.verified,
                    )
                },
                tools = ToolSchema.toJson(request.availableTools),
                screenContext = request.screenContext,
                memoryContext = request.memoryContext,
                conversationContext = request.conversationContext,
                language = request.languageTag,
                tier = request.tier.name.lowercase(),
                step = request.stepIndex,
            ),
        )

        val decision = when (response.type) {
            "tool_calls" -> AgentDecision.CallTools(
                response.toolCalls.map { dto -> ToolCall(dto.id, dto.name, dto.arguments) },
            )

            "ask_user" -> AgentDecision.AskUser(response.text.orEmpty())
            "failed" -> AgentDecision.Failed(
                reason = response.text ?: "The assistant could not complete that",
                recoverable = response.recoverable,
            )

            else -> AgentDecision.Respond(response.text.orEmpty())
        }
        Result.success(decision)
    } catch (error: IOException) {
        logger.warn(TAG, "Assistant request failed", error)
        Result.failure(AssistantGatewayFailure.Unreachable(error))
    } catch (error: retrofit2.HttpException) {
        logger.warn(TAG, "Assistant request rejected: ${error.code()}", error)
        Result.failure(failureFor(error.code()))
    }

    /**
     * The status codes this backend actually returns, named. Anything else is
     * reported with its number rather than guessed at.
     */
    private fun failureFor(code: Int): AssistantGatewayFailure = when (code) {
        401 -> AssistantGatewayFailure.NotSignedIn()
        429 -> AssistantGatewayFailure.QuotaReached()
        502 -> AssistantGatewayFailure.AiUnavailable()
        else -> AssistantGatewayFailure.ServerError(code)
    }

    private companion object {
        const val TAG = "AssistantGateway"
    }
}
