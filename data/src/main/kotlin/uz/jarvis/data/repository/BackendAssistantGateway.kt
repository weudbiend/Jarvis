package uz.jarvis.data.repository

import uz.jarvis.core.common.Logger
import uz.jarvis.core.common.NoOpLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import uz.jarvis.core.tools.ToolSchema
import uz.jarvis.data.remote.AssistantMessageRequest
import uz.jarvis.data.remote.AssistantMessageResponse
import uz.jarvis.data.remote.JarvisApi
import uz.jarvis.data.remote.ServerSentEvents
import uz.jarvis.data.remote.StreamError
import uz.jarvis.data.remote.TextDelta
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
        Result.success(decisionOf(api.assistantMessage(requestFor(request))))
    } catch (error: IOException) {
        logger.warn(TAG, "Assistant request failed", error)
        Result.failure(AssistantGatewayFailure.Unreachable(error))
    } catch (error: retrofit2.HttpException) {
        logger.warn(TAG, "Assistant request rejected: ${error.code()}", error)
        Result.failure(failureFor(error.code()))
    }

    /**
     * The same turn over an event stream, reporting each piece of prose through
     * [onText] as it arrives.
     *
     * The decision still comes from the final "done" event, so nothing acts on a
     * half-written answer; only the speaking starts early. A stream that ends
     * without one — a dropped connection mid-answer — is a failure, not a
     * partial success.
     */
    override suspend fun decideStreaming(
        request: AgentTurnRequest,
        onText: (String) -> Unit,
    ): Result<AgentDecision> = try {
        var finished: AssistantMessageResponse? = null
        var failure: AssistantGatewayFailure? = null

        withContext(Dispatchers.IO) {
            ServerSentEvents.read(api.assistantMessageStream(requestFor(request))) { name, data ->
                when (name) {
                    "text" -> onText(json.decodeFromString<TextDelta>(data).delta)
                    "done" -> finished = json.decodeFromString<AssistantMessageResponse>(data)
                    "error" -> failure = failureForCode(json.decodeFromString<StreamError>(data).code)
                    else -> Unit
                }
            }
        }

        val response = finished
        when {
            failure != null -> Result.failure(failure!!)
            response != null -> Result.success(decisionOf(response))
            else -> Result.failure(
                AssistantGatewayFailure.Unreachable(IOException("the stream ended without an answer")),
            )
        }
    } catch (error: IOException) {
        logger.warn(TAG, "Assistant stream failed", error)
        Result.failure(AssistantGatewayFailure.Unreachable(error))
    } catch (error: retrofit2.HttpException) {
        logger.warn(TAG, "Assistant stream rejected: ${error.code()}", error)
        Result.failure(failureFor(error.code()))
    }

    private fun requestFor(request: AgentTurnRequest): AssistantMessageRequest =
        AssistantMessageRequest(
            conversationId = request.conversationId,
            message = request.userMessage,
            transcriptAlternatives = request.transcriptAlternatives,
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
            deviceContext = request.deviceContext,
            language = request.languageTag,
            tier = request.tier.name.lowercase(),
            step = request.stepIndex,
        )

    private fun decisionOf(response: AssistantMessageResponse): AgentDecision =
        when (response.type) {
            "tool_calls" -> AgentDecision.CallTools(
                calls = response.toolCalls.map { dto -> ToolCall(dto.id, dto.name, dto.arguments) },
                // What the model said in the same breath as the steps. It ends
                // the turn when the steps all work, which is what makes a plain
                // request cost one call rather than two.
                closingReply = response.text.orEmpty(),
            )

            "ask_user" -> AgentDecision.AskUser(response.text.orEmpty())
            "failed" -> AgentDecision.Failed(
                reason = response.text ?: "The assistant could not complete that",
                recoverable = response.recoverable,
            )

            else -> AgentDecision.Respond(response.text.orEmpty())
        }

    /**
     * The status codes this backend actually returns, named. Anything else is
     * reported with its number rather than guessed at.
     */
    private fun failureFor(code: Int): AssistantGatewayFailure = when (code) {
        400 -> AssistantGatewayFailure.ServerTooOld()
        401 -> AssistantGatewayFailure.NotSignedIn()
        429 -> AssistantGatewayFailure.QuotaReached()
        502 -> AssistantGatewayFailure.AiUnavailable()
        else -> AssistantGatewayFailure.ServerError(code)
    }

    /** The backend's own error codes, for failures that arrive mid-stream. */
    private fun failureForCode(code: String): AssistantGatewayFailure = when (code) {
        "provider_unavailable" -> AssistantGatewayFailure.AiUnavailable()
        else -> AssistantGatewayFailure.ServerError(500)
    }

    private companion object {
        const val TAG = "AssistantGateway"

        val json = Json { ignoreUnknownKeys = true }
    }
}
