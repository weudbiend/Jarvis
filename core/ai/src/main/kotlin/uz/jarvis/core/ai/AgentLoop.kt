package uz.jarvis.core.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import uz.jarvis.core.common.Clock
import uz.jarvis.core.common.Logger
import uz.jarvis.core.common.NoOpLogger
import uz.jarvis.core.tools.CapabilityGate
import uz.jarvis.core.tools.ConfirmationAnswer
import uz.jarvis.core.tools.ConfirmationParser
import uz.jarvis.core.tools.ToolExecutor
import uz.jarvis.core.tools.ToolRegistry
import uz.jarvis.domain.assistant.AgentDecision
import uz.jarvis.domain.assistant.AgentEvent
import uz.jarvis.domain.assistant.AgentOutcome
import uz.jarvis.domain.assistant.AgentStopReason
import uz.jarvis.domain.assistant.AgentTurnRequest
import uz.jarvis.domain.assistant.AssistantGateway
import uz.jarvis.domain.assistant.AssistantRequest
import uz.jarvis.domain.assistant.PendingConfirmation
import uz.jarvis.domain.assistant.ToolOutcomeMessage
import uz.jarvis.domain.settings.AssistantSettings
import uz.jarvis.domain.tool.ToolCall
import uz.jarvis.domain.tool.ToolErrorCode
import uz.jarvis.domain.tool.ToolExecutionRecord
import uz.jarvis.domain.tool.ToolResult
import uz.jarvis.domain.tool.VerificationPolicy
import uz.jarvis.domain.ui.UiObserver

/**
 * The plan -> act -> observe -> verify loop (README §21, §54).
 *
 * Responsibilities kept here on purpose:
 *  - try the local interpreter first, so simple commands never hit the network;
 *  - ask the gateway what to do next, with a compact context;
 *  - run tool calls through [ToolExecutor], never directly;
 *  - re-observe the screen after actions that claim to change it;
 *  - stop on confirmation, on repeated failure, or at the step limit;
 *  - report what actually happened, including failure (README §29).
 */
class AgentLoop(
    private val gateway: AssistantGateway,
    private val executor: ToolExecutor,
    private val registry: ToolRegistry,
    private val capabilityGate: CapabilityGate,
    private val uiObserver: UiObserver,
    private val localInterpreter: LocalCommandInterpreter,
    private val modelRouter: ModelRouter,
    private val contextBuilder: AgentContextBuilder,
    private val connectivity: Connectivity,
    private val settingsProvider: suspend () -> AssistantSettings,
    private val logger: Logger = NoOpLogger,
    private val clock: Clock = Clock.SYSTEM,
    private val maxSteps: Int = DEFAULT_MAX_STEPS,
) {

    /**
     * Runs one user turn.
     *
     * @param pending a confirmation this turn may be answering (README §23).
     */
    fun handle(
        request: AssistantRequest,
        pending: PendingConfirmation? = null,
    ): Flow<AgentEvent> = flow {
        val settings = settingsProvider()
        val executions = mutableListOf<ToolExecutionRecord>()
        var confirmedOutcome: ToolOutcomeMessage? = null

        if (pending != null) {
            when (ConfirmationParser.parse(request.text)) {
                ConfirmationAnswer.DECLINED -> {
                    emit(finish(AgentOutcome("Cancelled.", AgentStopReason.COMPLETED, executions)))
                    return@flow
                }

                ConfirmationAnswer.UNCLEAR -> {
                    // Never treat an unrelated answer as consent (README §23).
                    emit(
                        finish(
                            AgentOutcome(
                                reply = "I still need a clear yes or no. ${pending.prompt}",
                                stopReason = AgentStopReason.NEEDS_CONFIRMATION,
                                executions = executions,
                                pendingConfirmation = pending,
                            ),
                        ),
                    )
                    return@flow
                }

                ConfirmationAnswer.CONFIRMED -> {
                    emit(AgentEvent.ToolStarted(pending.call.name))
                    val record = runTool(pending.call, confirmed = true, executions)
                    emit(AgentEvent.ToolFinished(record))
                    when (val result = record.result) {
                        is ToolResult.Failure -> {
                            emit(
                                finish(
                                    AgentOutcome(
                                        reply = failureReply(result),
                                        stopReason = AgentStopReason.UNRECOVERABLE_FAILURE,
                                        executions = executions,
                                    ),
                                ),
                            )
                            return@flow
                        }

                        is ToolResult.Success -> {
                            // The action ran; the model still gets the result so it
                            // can report what happened in the user's own words.
                            confirmedOutcome = ToolOutcomeMessage(
                                callId = pending.call.id,
                                toolName = pending.call.name,
                                ok = true,
                                summary = result.summary,
                                data = result.data,
                                verified = result.verified,
                            )
                        }

                        is ToolResult.NeedsConfirmation -> {
                            // Should not happen: the call was already confirmed.
                            emit(
                                finish(
                                    AgentOutcome(
                                        reply = result.prompt,
                                        stopReason = AgentStopReason.NEEDS_CONFIRMATION,
                                        executions = executions,
                                        pendingConfirmation = pending,
                                    ),
                                ),
                            )
                            return@flow
                        }
                    }
                }
            }
        }

        // 1. Local fast path — no network, no tokens (README §34).
        if (pending == null) {
            val local = localInterpreter.interpret(request.text)
            if (local != null && registry[local.call.name] != null) {
                emit(AgentEvent.ToolStarted(local.call.name))
                val record = runTool(local.call, confirmed = false, executions)
                emit(AgentEvent.ToolFinished(record))
                val handled = handleLocalResult(record, local.acknowledgement, executions)
                if (handled != null) {
                    emit(finish(handled))
                    return@flow
                }
                // Anything the local path could not finish falls through to the model.
            }
        }

        if (!connectivity.isOnline()) {
            emit(
                finish(
                    AgentOutcome(
                        reply = "I'm offline right now, so I can only do basic device actions.",
                        stopReason = AgentStopReason.OFFLINE,
                        executions = executions,
                    ),
                ),
            )
            return@flow
        }

        // 2. Reasoning loop.
        var toolResults = listOfNotNull(confirmedOutcome)
        // After a confirmation the model is reacting to the tool result, not to
        // the word "yes".
        var userMessage: String? = if (confirmedOutcome == null) request.text else null
        var screenContext: String? = null
        var consecutiveFailures = 0

        for (step in 0 until maxSteps) {
            emit(AgentEvent.Thinking(if (step == 0) "Understanding the request" else "Deciding the next step"))

            val granted = capabilityGate.grantedCapabilities()
            val turn = AgentTurnRequest(
                conversationId = request.conversationId,
                userMessage = userMessage,
                toolResults = toolResults,
                availableTools = registry.availableSpecs(granted, online = true),
                screenContext = screenContext,
                memoryContext = contextBuilder.memoryContext(settings),
                conversationContext = contextBuilder.conversationContext(request.conversationId),
                languageTag = settings.language.tag,
                tier = modelRouter.route(
                    userMessage = userMessage,
                    handledLocally = false,
                    involvesScreenshot = toolResults.any { it.toolName == "take_screenshot" },
                    stepIndex = step,
                ),
                stepIndex = step,
            )

            val decision = gateway.decide(turn).getOrElse { error ->
                logger.warn(TAG, "Gateway failed", error)
                emit(
                    finish(
                        AgentOutcome(
                            reply = "I couldn't reach my backend just now.",
                            stopReason = AgentStopReason.UNRECOVERABLE_FAILURE,
                            executions = executions,
                        ),
                    ),
                )
                return@flow
            }

            when (decision) {
                is AgentDecision.Respond -> {
                    emit(AgentEvent.Speaking(decision.text))
                    emit(finish(AgentOutcome(decision.text, AgentStopReason.COMPLETED, executions)))
                    return@flow
                }

                is AgentDecision.AskUser -> {
                    emit(AgentEvent.Speaking(decision.question))
                    emit(
                        finish(
                            AgentOutcome(
                                reply = decision.question,
                                stopReason = AgentStopReason.NEEDS_USER_INPUT,
                                executions = executions,
                            ),
                        ),
                    )
                    return@flow
                }

                is AgentDecision.Failed -> {
                    emit(
                        finish(
                            AgentOutcome(
                                reply = decision.reason,
                                stopReason = AgentStopReason.UNRECOVERABLE_FAILURE,
                                executions = executions,
                            ),
                        ),
                    )
                    return@flow
                }

                is AgentDecision.CallTools -> {
                    val outcomes = mutableListOf<ToolOutcomeMessage>()
                    var needsScreenRefresh = false

                    for (call in decision.calls) {
                        emit(AgentEvent.ToolStarted(call.name))
                        val record = runTool(call, confirmed = false, executions)
                        emit(AgentEvent.ToolFinished(record))

                        when (val result = record.result) {
                            is ToolResult.NeedsConfirmation -> {
                                emit(
                                    finish(
                                        AgentOutcome(
                                            reply = result.prompt,
                                            stopReason = AgentStopReason.NEEDS_CONFIRMATION,
                                            executions = executions,
                                            pendingConfirmation = PendingConfirmation(
                                                prompt = result.prompt,
                                                call = call,
                                                createdAtEpochMillis = clock.nowEpochMillis(),
                                            ),
                                        ),
                                    ),
                                )
                                return@flow
                            }

                            is ToolResult.Failure -> {
                                consecutiveFailures++
                                outcomes += ToolOutcomeMessage(
                                    callId = call.id,
                                    toolName = call.name,
                                    ok = false,
                                    summary = result.message,
                                    data = mapOf("error" to result.code.name),
                                )
                                if (!result.recoverable) {
                                    emit(
                                        finish(
                                            AgentOutcome(
                                                reply = failureReply(result),
                                                stopReason = AgentStopReason.UNRECOVERABLE_FAILURE,
                                                executions = executions,
                                            ),
                                        ),
                                    )
                                    return@flow
                                }
                            }

                            is ToolResult.Success -> {
                                consecutiveFailures = 0
                                val spec = registry[call.name]?.spec
                                val verified = if (spec?.verification == VerificationPolicy.OBSERVE_SCREEN) {
                                    needsScreenRefresh = true
                                    // Let the UI settle, then let the model judge the new state.
                                    uiObserver.awaitScreenChange(SCREEN_SETTLE_MILLIS)
                                    uiObserver.isConnected && result.verified
                                } else {
                                    result.verified
                                }
                                outcomes += ToolOutcomeMessage(
                                    callId = call.id,
                                    toolName = call.name,
                                    ok = true,
                                    summary = result.summary,
                                    data = result.data,
                                    verified = verified,
                                )
                            }
                        }
                    }

                    if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                        emit(
                            finish(
                                AgentOutcome(
                                    reply = "I tried a few times and couldn't get that to work.",
                                    stopReason = AgentStopReason.UNRECOVERABLE_FAILURE,
                                    executions = executions,
                                ),
                            ),
                        )
                        return@flow
                    }

                    toolResults = outcomes
                    userMessage = null
                    screenContext = if (needsScreenRefresh) contextBuilder.screenContext(uiObserver) else screenContext
                }
            }
        }

        emit(
            finish(
                AgentOutcome(
                    reply = "I stopped after $maxSteps steps without finishing that.",
                    stopReason = AgentStopReason.STEP_LIMIT_REACHED,
                    executions = executions,
                ),
            ),
        )
    }

    private suspend fun runTool(
        call: ToolCall,
        confirmed: Boolean,
        executions: MutableList<ToolExecutionRecord>,
    ): ToolExecutionRecord = executor.execute(call, confirmed).also { executions += it }

    /**
     * Local commands only finish the turn when they clearly succeeded; anything
     * else is handed to the model, which may have a better idea.
     */
    private fun handleLocalResult(
        record: ToolExecutionRecord,
        acknowledgement: String?,
        executions: List<ToolExecutionRecord>,
    ): AgentOutcome? = when (val result = record.result) {
        is ToolResult.Success ->
            if (result.verified) {
                AgentOutcome(
                    reply = acknowledgement ?: result.summary,
                    stopReason = AgentStopReason.COMPLETED,
                    executions = executions.toList(),
                )
            } else {
                null
            }

        is ToolResult.NeedsConfirmation -> AgentOutcome(
            reply = result.prompt,
            stopReason = AgentStopReason.NEEDS_CONFIRMATION,
            executions = executions.toList(),
            pendingConfirmation = PendingConfirmation(
                prompt = result.prompt,
                call = ToolCall(record.callId, record.toolName, executor.emptyArguments()),
                createdAtEpochMillis = clock.nowEpochMillis(),
            ),
        )

        is ToolResult.Failure -> if (result.code == ToolErrorCode.MISSING_PERMISSION) {
            AgentOutcome(
                reply = failureReply(result),
                stopReason = AgentStopReason.UNRECOVERABLE_FAILURE,
                executions = executions.toList(),
            )
        } else {
            null
        }
    }

    private fun failureReply(failure: ToolResult.Failure): String = when (failure.code) {
        ToolErrorCode.MISSING_PERMISSION ->
            "${failure.message}. You can enable it in the Permission Center."

        ToolErrorCode.APP_NOT_INSTALLED -> failure.message
        ToolErrorCode.TARGET_NOT_FOUND -> "I couldn't find that on the screen."
        ToolErrorCode.SERVICE_UNAVAILABLE ->
            "${failure.message}. Accessibility service may be off."

        ToolErrorCode.NETWORK_UNAVAILABLE -> "I have no network connection right now."
        ToolErrorCode.CONFIRMATION_DECLINED -> "Cancelled."
        else -> "I couldn't do that: ${failure.message}"
    }

    private fun finish(outcome: AgentOutcome) = AgentEvent.Finished(outcome)

    companion object {
        private const val TAG = "AgentLoop"
        const val DEFAULT_MAX_STEPS = 8
        private const val MAX_CONSECUTIVE_FAILURES = 3
        private const val SCREEN_SETTLE_MILLIS = 1_200L
    }
}

/** Network reachability, injected so the loop stays testable. */
fun interface Connectivity {
    fun isOnline(): Boolean
}
