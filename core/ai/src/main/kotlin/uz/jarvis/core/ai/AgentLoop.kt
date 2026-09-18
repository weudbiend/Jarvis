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
import uz.jarvis.domain.assistant.AssistantGatewayFailure
import uz.jarvis.domain.assistant.AssistantMessage
import uz.jarvis.domain.assistant.AssistantRequest
import uz.jarvis.domain.assistant.LocalMessageId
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
 * The plan → act → observe → verify loop (master instruction §11, §12, §28).
 *
 * Responsibilities kept here on purpose:
 *  - try the local interpreter first, so simple commands never hit the network;
 *  - ask the gateway what to do next, with a compact context;
 *  - run tool calls through [ToolExecutor], never directly;
 *  - re-observe the screen after actions that claim to change it;
 *  - stop on confirmation, on repeated failure, at the step limit, or when the
 *    overall time budget runs out — an agent must not loop forever (§28);
 *  - record a redacted trace of everything it did (§57);
 *  - report what actually happened, including failure, without prose: replies
 *    are [AssistantMessage]s the Android layer localises (§42).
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
    private val traceRecorder: AgentTraceRecorder = AgentTraceRecorder(),
    private val logger: Logger = NoOpLogger,
    private val clock: Clock = Clock.SYSTEM,
    private val maxSteps: Int = DEFAULT_MAX_STEPS,
    private val budgetMillis: Long = DEFAULT_BUDGET_MILLIS,
) {

    /**
     * Runs one user turn.
     *
     * @param pending a confirmation this turn may be answering (§29).
     */
    fun handle(
        request: AssistantRequest,
        pending: PendingConfirmation? = null,
    ): Flow<AgentEvent> = flow {
        val startedAt = clock.nowEpochMillis()
        val deadline = startedAt + budgetMillis
        val trace = AgentTrace(request.conversationId + "-" + startedAt, startedAt)
        traceRecorder.add(trace)
        trace.record(AgentTrace.Stage.REQUEST, request.text, startedAt)

        val settings = settingsProvider()
        val executions = mutableListOf<ToolExecutionRecord>()
        var confirmedOutcome: ToolOutcomeMessage? = null

        if (pending != null) {
            when (ConfirmationParser.parse(request.text)) {
                ConfirmationAnswer.DECLINED -> {
                    trace.record(AgentTrace.Stage.CONFIRM, "declined", clock.nowEpochMillis())
                    emit(
                        finish(
                            AgentOutcome(
                                reply = AssistantMessage.local(LocalMessageId.CANCELLED),
                                stopReason = AgentStopReason.COMPLETED,
                                executions = executions,
                            ),
                        ),
                    )
                    return@flow
                }

                ConfirmationAnswer.UNCLEAR -> {
                    // Silence and unrelated speech are never consent (§29).
                    trace.record(AgentTrace.Stage.CONFIRM, "unclear answer", clock.nowEpochMillis())
                    emit(
                        finish(
                            AgentOutcome(
                                reply = AssistantMessage.local(
                                    LocalMessageId.CONFIRMATION_UNCLEAR,
                                    pending.action,
                                ),
                                stopReason = AgentStopReason.NEEDS_CONFIRMATION,
                                executions = executions,
                                pendingConfirmation = pending,
                            ),
                        ),
                    )
                    return@flow
                }

                ConfirmationAnswer.CONFIRMED -> {
                    trace.record(AgentTrace.Stage.CONFIRM, "confirmed ${pending.call.name}", clock.nowEpochMillis())
                    emit(AgentEvent.ToolStarted(pending.call.name))
                    val record = runTool(pending.call, confirmed = true, executions)
                    trace.recordTool(record, clock.nowEpochMillis())
                    emit(AgentEvent.ToolFinished(record))

                    when (val result = record.result) {
                        is ToolResult.Failure -> {
                            emit(
                                finish(
                                    AgentOutcome(
                                        reply = failureMessage(result),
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
                                        reply = AssistantMessage.local(
                                            LocalMessageId.CONFIRM_ACTION,
                                            result.action,
                                        ),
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

        // 1. Local fast path — no network, no tokens (§56). It goes through the
        //    Tool Engine like everything else.
        if (pending == null) {
            val local = localInterpreter.interpret(request.text)
            if (local != null && registry[local.call.name] != null) {
                trace.record(AgentTrace.Stage.LOCAL, local.call.name, clock.nowEpochMillis())
                emit(AgentEvent.ToolStarted(local.call.name))
                val record = runTool(local.call, confirmed = false, executions)
                trace.recordTool(record, clock.nowEpochMillis())
                emit(AgentEvent.ToolFinished(record))
                val handled = handleLocalResult(record, local, executions)
                if (handled != null) {
                    emit(finish(handled))
                    return@flow
                }
                // Anything the local path could not finish falls through to the model.
            }
        }

        if (!connectivity.isOnline()) {
            trace.record(AgentTrace.Stage.FAILURE, "offline", clock.nowEpochMillis())
            emit(
                finish(
                    AgentOutcome(
                        reply = AssistantMessage.local(LocalMessageId.OFFLINE_LIMITED),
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
            if (clock.nowEpochMillis() >= deadline) {
                trace.record(AgentTrace.Stage.FAILURE, "time budget exhausted", clock.nowEpochMillis())
                emit(
                    finish(
                        AgentOutcome(
                            reply = AssistantMessage.local(LocalMessageId.TIME_BUDGET_REACHED),
                            stopReason = AgentStopReason.BUDGET_EXHAUSTED,
                            executions = executions,
                        ),
                    ),
                )
                return@flow
            }

            emit(AgentEvent.Thinking(if (step == 0) "understanding" else "planning next step"))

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
                trace.record(AgentTrace.Stage.FAILURE, "gateway: ${error.javaClass.simpleName}", clock.nowEpochMillis())
                emit(
                    finish(
                        AgentOutcome(
                            reply = gatewayFailureMessage(error),
                            stopReason = AgentStopReason.UNRECOVERABLE_FAILURE,
                            executions = executions,
                        ),
                    ),
                )
                return@flow
            }

            when (decision) {
                is AgentDecision.Respond -> {
                    trace.record(AgentTrace.Stage.RESPONSE, decision.text, clock.nowEpochMillis())
                    val message = AssistantMessage.Model(decision.text)
                    emit(AgentEvent.Speaking(message))
                    emit(
                        finish(
                            AgentOutcome(message, AgentStopReason.COMPLETED, executions),
                        ),
                    )
                    return@flow
                }

                is AgentDecision.AskUser -> {
                    trace.record(AgentTrace.Stage.RESPONSE, "question: ${decision.question}", clock.nowEpochMillis())
                    val message = AssistantMessage.Model(decision.question)
                    emit(AgentEvent.Speaking(message))
                    emit(
                        finish(
                            AgentOutcome(
                                reply = message,
                                stopReason = AgentStopReason.NEEDS_USER_INPUT,
                                executions = executions,
                            ),
                        ),
                    )
                    return@flow
                }

                is AgentDecision.Failed -> {
                    trace.record(AgentTrace.Stage.FAILURE, decision.reason, clock.nowEpochMillis())
                    emit(
                        finish(
                            AgentOutcome(
                                reply = AssistantMessage.Model(decision.reason),
                                stopReason = AgentStopReason.UNRECOVERABLE_FAILURE,
                                executions = executions,
                            ),
                        ),
                    )
                    return@flow
                }

                is AgentDecision.CallTools -> {
                    trace.record(
                        stage = AgentTrace.Stage.PLAN,
                        detail = decision.calls.joinToString { it.name },
                        nowEpochMillis = clock.nowEpochMillis(),
                    )
                    val outcomes = mutableListOf<ToolOutcomeMessage>()
                    var needsScreenRefresh = false

                    for (call in decision.calls) {
                        emit(AgentEvent.ToolStarted(call.name))
                        val record = runTool(call, confirmed = false, executions)
                        trace.recordTool(record, clock.nowEpochMillis())
                        emit(AgentEvent.ToolFinished(record))

                        when (val result = record.result) {
                            is ToolResult.NeedsConfirmation -> {
                                trace.record(AgentTrace.Stage.CONFIRM, "asking: ${result.action}", clock.nowEpochMillis())
                                emit(
                                    finish(
                                        AgentOutcome(
                                            reply = AssistantMessage.local(
                                                LocalMessageId.CONFIRM_ACTION,
                                                result.action,
                                            ),
                                            stopReason = AgentStopReason.NEEDS_CONFIRMATION,
                                            executions = executions,
                                            pendingConfirmation = PendingConfirmation(
                                                action = result.action,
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
                                                reply = failureMessage(result),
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
                                    // Let the UI settle, then let the model judge the new state (§12).
                                    uiObserver.awaitScreenChange(SCREEN_SETTLE_MILLIS)
                                    val observed = uiObserver.isConnected && result.verified
                                    trace.record(
                                        stage = AgentTrace.Stage.VERIFY,
                                        detail = "${call.name} verified=$observed",
                                        nowEpochMillis = clock.nowEpochMillis(),
                                    )
                                    observed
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
                        trace.record(AgentTrace.Stage.FAILURE, "retries exhausted", clock.nowEpochMillis())
                        emit(
                            finish(
                                AgentOutcome(
                                    reply = AssistantMessage.local(LocalMessageId.RETRIES_EXHAUSTED),
                                    stopReason = AgentStopReason.UNRECOVERABLE_FAILURE,
                                    executions = executions,
                                ),
                            ),
                        )
                        return@flow
                    }

                    toolResults = outcomes
                    userMessage = null
                    if (needsScreenRefresh) {
                        screenContext = contextBuilder.screenContext(uiObserver)
                        trace.record(
                            stage = AgentTrace.Stage.OBSERVE,
                            detail = screenContext?.lineSequence()?.firstOrNull() ?: "screen unavailable",
                            nowEpochMillis = clock.nowEpochMillis(),
                        )
                    }
                }
            }
        }

        trace.record(AgentTrace.Stage.FAILURE, "step limit", clock.nowEpochMillis())
        emit(
            finish(
                AgentOutcome(
                    reply = AssistantMessage.local(LocalMessageId.STEP_LIMIT_REACHED, maxSteps.toString()),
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
        command: LocalCommand,
        executions: List<ToolExecutionRecord>,
    ): AgentOutcome? = when (val result = record.result) {
        is ToolResult.Success ->
            if (result.verified) {
                AgentOutcome(
                    reply = AssistantMessage.local(command.acknowledgement),
                    stopReason = AgentStopReason.COMPLETED,
                    executions = executions.toList(),
                )
            } else {
                null
            }

        is ToolResult.NeedsConfirmation -> AgentOutcome(
            reply = AssistantMessage.local(LocalMessageId.CONFIRM_ACTION, result.action),
            stopReason = AgentStopReason.NEEDS_CONFIRMATION,
            executions = executions.toList(),
            pendingConfirmation = PendingConfirmation(
                action = result.action,
                call = command.call,
                createdAtEpochMillis = clock.nowEpochMillis(),
            ),
        )

        is ToolResult.Failure -> if (result.code == ToolErrorCode.MISSING_PERMISSION) {
            AgentOutcome(
                reply = failureMessage(result),
                stopReason = AgentStopReason.UNRECOVERABLE_FAILURE,
                executions = executions.toList(),
            )
        } else {
            null
        }
    }

    /** Maps a tool failure onto a sentence the Android layer can localise (§60). */
    private fun failureMessage(failure: ToolResult.Failure): AssistantMessage = when (failure.code) {
        ToolErrorCode.MISSING_PERMISSION -> AssistantMessage.local(
            LocalMessageId.MISSING_PERMISSION,
            failure.missingCapability?.lowercase()?.replace('_', ' ') ?: failure.message,
        )

        ToolErrorCode.SERVICE_UNAVAILABLE -> AssistantMessage.local(LocalMessageId.ACCESSIBILITY_UNAVAILABLE)
        ToolErrorCode.APP_NOT_INSTALLED -> AssistantMessage.local(LocalMessageId.APP_NOT_FOUND, failure.message)
        ToolErrorCode.TARGET_NOT_FOUND -> AssistantMessage.local(LocalMessageId.ELEMENT_NOT_FOUND)
        ToolErrorCode.AMBIGUOUS_TARGET -> AssistantMessage.local(LocalMessageId.AMBIGUOUS_TARGET, failure.message)
        ToolErrorCode.NETWORK_UNAVAILABLE -> AssistantMessage.local(LocalMessageId.NETWORK_UNAVAILABLE)
        ToolErrorCode.CONFIRMATION_DECLINED -> AssistantMessage.local(LocalMessageId.CANCELLED)
        else -> AssistantMessage.local(LocalMessageId.TOOL_FAILED, failure.message)
    }

    private fun finish(outcome: AgentOutcome) = AgentEvent.Finished(outcome)

    /**
     * Turns a gateway failure into something the user can act on. Every one of
     * these used to be "could not reach the server", which sent a signed-out
     * user to check their Wi-Fi.
     */
    private fun gatewayFailureMessage(error: Throwable): AssistantMessage = when (error) {
        is AssistantGatewayFailure.NotSignedIn -> AssistantMessage.local(LocalMessageId.NOT_SIGNED_IN)
        is AssistantGatewayFailure.QuotaReached -> AssistantMessage.local(LocalMessageId.QUOTA_REACHED)
        is AssistantGatewayFailure.AiUnavailable -> AssistantMessage.local(LocalMessageId.AI_UNAVAILABLE)
        is AssistantGatewayFailure.ServerError ->
            AssistantMessage.local(LocalMessageId.SERVER_ERROR, error.code.toString())
        else -> AssistantMessage.local(LocalMessageId.BACKEND_UNREACHABLE)
    }

    companion object {
        private const val TAG = "AgentLoop"
        const val DEFAULT_MAX_STEPS = 8

        /** One request may occupy the device for this long at most (§28). */
        const val DEFAULT_BUDGET_MILLIS = 90_000L
        private const val MAX_CONSECUTIVE_FAILURES = 3
        private const val SCREEN_SETTLE_MILLIS = 1_200L
    }
}

/** Network reachability, injected so the loop stays testable. */
fun interface Connectivity {
    fun isOnline(): Boolean
}
