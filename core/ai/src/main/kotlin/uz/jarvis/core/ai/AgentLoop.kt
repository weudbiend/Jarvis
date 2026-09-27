package uz.jarvis.core.ai

import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
import uz.jarvis.domain.automation.Protocol
import uz.jarvis.domain.automation.ProtocolStep
import uz.jarvis.domain.permission.DeviceCapability
import uz.jarvis.domain.settings.AssistantSettings
import uz.jarvis.domain.tool.ToolCall
import uz.jarvis.domain.tool.ToolErrorCode
import uz.jarvis.domain.tool.ToolExecutionRecord
import uz.jarvis.domain.tool.ToolResult
import uz.jarvis.domain.tool.ToolSpec
import uz.jarvis.domain.tool.VerificationPolicy
import uz.jarvis.domain.ui.UiObserver
import uz.jarvis.domain.ui.UiSnapshot

/**
 * The plan → act → observe → verify loop (master instruction §11, §12, §28).
 *
 * Responsibilities kept here on purpose:
 *  - try the local interpreter first, so simple commands never hit the network;
 *  - ask the gateway what to do next, with a compact context;
 *  - run every step of that answer, in order, stopping at the first that fails:
 *    one answer may plan several steps, which is what makes a three-part request
 *    cost three calls to the provider instead of fifteen;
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
    private val modelRouter: ModelRouter,
    private val contextBuilder: AgentContextBuilder,
    private val connectivity: Connectivity,
    private val settingsProvider: suspend () -> AssistantSettings,
    /**
     * The user's own commands, tried before anything is sent anywhere.
     *
     * A protocol that matches costs no call to a provider at all — see
     * [ProtocolMatcher]. Empty by default, which is exactly the behaviour
     * there was before protocols existed.
     */
    private val protocols: suspend () -> List<Protocol> = { emptyList() },
    private val protocolMatcher: ProtocolMatcher = ProtocolMatcher(),
    /**
     * Where the steps of a finished turn are left, so the user can say "save
     * that as «утро маме»" and the tool that does it has something to save.
     */
    private val rememberPlan: (List<ProtocolStep>) -> Unit = {},
    /** Answers "did that actually happen?" by looking at the screen (§12, §54). */
    private val screenVerifier: ScreenVerifier = ScreenVerifier(uiObserver),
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

        /*
         * The calls made this turn, in order, for spotting a loop.
         *
         * Kept here rather than derived from [executions] because the record
         * holds arguments after redaction, and two different messages redact to
         * the same thing — which would read as a repeat when it is the opposite.
         */
        val seen = mutableListOf<String>()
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
                    val record = runTool(pending.call, confirmed = true, executions, seen)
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
                            // can report what happened in the user's own words. A
                            // confirmed action is verified the same way as any
                            // other — the user's "yes" says it was wanted, not that
                            // it worked.
                            val spec = registry[pending.call.name]?.spec
                            val verdict = if (spec?.verification == VerificationPolicy.OBSERVE_SCREEN) {
                                screenVerifier.verify(result.data["package"])
                            } else {
                                null
                            }
                            confirmedOutcome = ToolOutcomeMessage(
                                callId = pending.call.id,
                                toolName = pending.call.name,
                                ok = true,
                                summary = result.summary,
                                data = verdict?.let { result.data + ("screen" to it.evidence) } ?: result.data,
                                verified = verdict?.verified ?: result.verified,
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

        // The model decides what a request means — every request, including the
        // ones a pattern could have matched. A table of phrases answers what it
        // was written for and nothing else: it cannot tell "открой телеграм и
        // напиши Азизу" from "открой телеграм", and every new phrasing is
        // another line of code. Understanding is the product, and it is what the
        // provider is paid for.
        //
        // Two things are still decided on the device, and neither is
        // interpretation: "stop", which must work when the network does not, and
        // the offline case below, where there is nothing to ask.
        if (InterruptionParser.isStopCommand(request.text)) {
            trace.record(AgentTrace.Stage.LOCAL, "stop", clock.nowEpochMillis())
            emit(
                finish(
                    AgentOutcome(
                        reply = AssistantMessage.local(LocalMessageId.CANCELLED),
                        stopReason = AgentStopReason.CANCELLED,
                        executions = executions,
                    ),
                ),
            )
            return@flow
        }

        /*
         * The user's own command, run without asking anybody.
         *
         * This is the cheapest request there is: no model, no network, no
         * tokens. It sits after "stop" and before the offline check on
         * purpose — a protocol is exactly what should still work on a phone
         * with no signal.
         */
        /**
         * What a protocol got done before it broke, when thinking could finish it.
         *
         * Null means there was no protocol, or it ran to the end, or it stopped
         * for something no amount of thinking fixes.
         */
        var protocolHandover: List<ToolOutcomeMessage>? = null

        val protocol = protocolMatcher.match(request.text, protocols())
        if (protocol != null) {
            trace.record(AgentTrace.Stage.LOCAL, "protocol \"${protocol.protocol.name}\"", clock.nowEpochMillis())
            emitAll(
                runProtocol(
                    match = protocol,
                    trace = trace,
                    executions = executions,
                    deadline = deadline,
                    onStuck = { done -> protocolHandover = done },
                ),
            )
            if (protocolHandover == null) return@flow
            /*
             * The saved command could not finish, so the thinking takes over.
             *
             * A protocol is a guess about what will be on the screen, written
             * before the screen was there to look at — and a guess that is
             * wrong by one step ("type into Search" on a Telegram that has no
             * search field until the magnifier is tapped) used to end the whole
             * command with an apology. The user then said the same thing again
             * in their own words and JARVIS did it properly, which is a round
             * trip they should never have had to make: if the words were enough
             * the second time, they were enough the first.
             *
             * So the model is handed everything the protocol actually managed,
             * the failure that stopped it, and the screen as it is now, and asked
             * to get on with the original request. This costs one model call and
             * only ever happens on a command that would otherwise have failed.
             */
            trace.record(
                stage = AgentTrace.Stage.PLAN,
                detail = "protocol \"${protocol.protocol.name}\" could not finish — thinking it through",
                nowEpochMillis = clock.nowEpochMillis(),
            )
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
        // A protocol that got halfway is halfway: what it did is the model's
        // starting position, not something for it to work out again.
        var toolResults = protocolHandover ?: listOfNotNull(confirmedOutcome)
        // After a confirmation the model is reacting to the tool result, not to
        // the word "yes".
        var userMessage: String? = if (confirmedOutcome == null) request.text else null
        // The screen is context for the first decision, not just for judging the
        // last one. "Нажми отправить" cannot be planned without it, and asking
        // for it after the fact meant every such request cost a round trip to
        // discover what was already on the display.
        //
        // Before anything has been acted on, how much of it leaves the device is
        // the user's call (§55): the privacy setting either sends the whole
        // screen or just the name of the app in front, which is enough to stop
        // JARVIS reporting on its own window as though it were Telegram's.
        var screenContext: String? = contextBuilder.screenContext(
            uiObserver = uiObserver,
            detail = if (settings.privacy.minimiseDataSentToCloud) {
                ScreenDetail.HEADER_ONLY
            } else {
                ScreenDetail.FULL
            },
        )
        val deviceContext = contextBuilder.deviceContext(settings, request.channel)
        var consecutiveFailures = 0

        /*
         * Whether anything has gone wrong in this turn yet.
         *
         * Unlike [consecutiveFailures] this never resets: a turn that has hit
         * one problem is a turn where the screen was not what was expected, and
         * the cheap model is not the one to work out why.
         */
        // A command that arrived here through a broken protocol step is already
        // a turn where the screen was not what somebody expected.
        var recovering = protocolHandover != null

        /** The screen verification last looked at, so the step need not look again. */
        var lastVerifiedScreen: UiSnapshot? = null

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
                availableTools = offeredTools(granted, screenContext, step),
                screenContext = screenContext,
                memoryContext = contextBuilder.memoryContext(),
                conversationContext = contextBuilder.conversationContext(request.conversationId),
                languageTag = settings.language.tag,
                tier = modelRouter.route(
                    userMessage = userMessage,
                    handledLocally = false,
                    involvesScreenshot = toolResults.any { it.toolName == "take_screenshot" },
                    stepIndex = step,
                    transcriptAmbiguous = request.alternatives.isNotEmpty(),
                    recovering = recovering,
                ),
                stepIndex = step,
                // Only on the first step: after that the model is reacting to
                // tool results, and re-sending what the microphone heard would
                // invite it to re-interpret a request it already acted on.
                transcriptAlternatives = if (step == 0) request.alternatives else emptyList(),
                deviceContext = deviceContext,
            )

            /*
             * The answer is collected before any of it is said out loud.
             *
             * It used to be spoken as it arrived, a sentence at a time, to save
             * a second on a long reply. That stops working the moment prose and
             * steps come in the same answer — the model writes "Готово,
             * отправил маме" alongside the taps that will send it, and speaking
             * that while the taps are still running is a claim about something
             * that has not happened yet. Which of the two it is only becomes
             * clear when the answer is complete, so nothing is said until then.
             *
             * The pieces are produced on the network thread, so they travel
             * through a channel and are consumed from this coroutine — a flow
             * may only be emitted to by the coroutine that collects it.
             */
            val result = coroutineScope {
                val pieces = Channel<String>(Channel.UNLIMITED)
                val answer = async {
                    try {
                        gateway.decideStreaming(turn) { piece -> pieces.trySend(piece) }
                    } finally {
                        pieces.close()
                    }
                }
                // Drained rather than spoken: see above.
                @Suppress("UNUSED_VARIABLE")
                for (piece in pieces) Unit
                answer.await()
            }

            val decision = result.getOrElse { error ->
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
                    // Whatever this turn did is now a plan somebody could save
                    // under a name of their own. Steps that only looked at the
                    // screen are left out: a protocol is what to do, not what
                    // to check.
                    rememberPlan(planFrom(executions))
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

                    /*
                     * Whether this answer's steps all worked, with evidence.
                     *
                     * Set false by a failure, by a step that never ran, and by
                     * a last step the screen would not confirm. Only while it
                     * is true may the sentence the model wrote alongside the
                     * steps end the turn — see [AgentDecision.CallTools].
                     */
                    var everythingWorked = true

                    /*
                     * The last step of this answer that is allowed to run.
                     *
                     * One answer may ask for several steps — open the app, tap
                     * search, type the name, submit — and they run here in
                     * order, which is what turned a ten-round request into a
                     * three-round one. Past a handful the model is no longer
                     * describing what it knows, it is guessing at screens
                     * nobody has seen, so the tail is handed back instead of
                     * run blind.
                     */
                    val lastRunnable = minOf(decision.calls.size, MAX_BATCH) - 1

                    /*
                     * True once a step in this answer has failed.
                     *
                     * Everything planned after it is abandoned, not attempted.
                     * The steps of a batch were planned for one another — type
                     * into the field the previous tap opened — so carrying on
                     * past a failure is how a message gets typed into whatever
                     * happens to be in front instead. The model is told exactly
                     * where the plan stopped and gets the screen with it.
                     */
                    var planAbandoned = false

                    decision.calls.forEachIndexed { index, call ->
                        if (planAbandoned || index > lastRunnable) {
                            outcomes += ToolOutcomeMessage(
                                callId = call.id,
                                toolName = call.name,
                                ok = false,
                                summary = if (planAbandoned) {
                                    "not attempted: a step before it in the same answer failed, so the " +
                                        "screen this step was planned for never arrived"
                                } else {
                                    "not attempted: at most $MAX_BATCH steps of one answer are run, so " +
                                        "ask for the rest now you can see where the first ones landed"
                                },
                            )
                            everythingWorked = false
                            return@forEachIndexed
                        }

                        /*
                         * A step the model made conditional on the screen.
                         *
                         * "Go back, unless we are already on the chat list" is
                         * a decision that used to need its own call to the
                         * provider: act, look, decide. Written into the plan it
                         * costs one look at the tree, here on the device, and
                         * the whole request still fits in a single answer. A
                         * step skipped this way is the plan working, not a
                         * failure — so it does not abandon what comes after it.
                         */
                        val guard = StepGuard.from(call.arguments)
                        if (guard != null && !guard.allows(screenTextNow())) {
                            outcomes += ToolOutcomeMessage(
                                callId = call.id,
                                toolName = call.name,
                                ok = true,
                                summary = "not needed: ${guard.explain()}",
                            )
                            trace.record(
                                stage = AgentTrace.Stage.PLAN,
                                detail = "skipped ${call.name}: ${guard.explain()}",
                                nowEpochMillis = clock.nowEpochMillis(),
                            )
                            return@forEachIndexed
                        }
                        val step = if (guard == null) call else call.copy(arguments = StepGuard.strip(call.arguments))

                        emit(AgentEvent.ToolStarted(step.name))
                        val record = runTool(step, confirmed = false, executions, seen)
                        trace.recordTool(record, clock.nowEpochMillis())
                        emit(AgentEvent.ToolFinished(record))

                        /*
                         * Whatever was read before this step is now history.
                         *
                         * The screen sent to the model after a batch may be the
                         * one verification already looked at, but only if that
                         * look came after the last step that ran. A batch that
                         * stopped in the middle, or one whose last step needed
                         * no look, must read the screen fresh — reusing the
                         * snapshot taken after the launch three steps ago would
                         * hand the model a screen the phone has left behind, and
                         * planning against a screen that has moved on is the
                         * whole failure this loop keeps running into.
                         */
                        lastVerifiedScreen = null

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
                                                call = step,
                                                createdAtEpochMillis = clock.nowEpochMillis(),
                                            ),
                                        ),
                                    ),
                                )
                                return@flow
                            }

                            is ToolResult.Failure -> {
                                consecutiveFailures++
                                recovering = true
                                planAbandoned = true
                                everythingWorked = false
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
                                var data = result.data
                                val observesScreen = spec?.verification == VerificationPolicy.OBSERVE_SCREEN
                                if (observesScreen) needsScreenRefresh = true
                                // A launch is checked wherever it sits in the
                                // answer: the step after it taps something
                                // inside the app, and waiting for the app to be
                                // in front is what stops that tap landing on
                                // JARVIS's own window.
                                val launched = result.data["package"]?.takeIf { it.isNotBlank() }
                                val verified = when {
                                    !observesScreen -> result.verified

                                    index == lastRunnable || launched != null -> {
                                        // Look at the screen and report what is on it
                                        // (§12). The evidence travels with the result:
                                        // "Telegram is in the foreground" is something
                                        // the model can tell the user, and a bare
                                        // verified=false is something it can only hedge
                                        // about.
                                        val verdict = screenVerifier.verify(launched)
                                        lastVerifiedScreen = verdict.snapshot
                                        data = data + ("screen" to verdict.evidence)
                                        trace.record(
                                            stage = AgentTrace.Stage.VERIFY,
                                            detail = "${call.name} verified=${verdict.verified}: ${verdict.evidence}",
                                            nowEpochMillis = clock.nowEpochMillis(),
                                        )
                                        verdict.verified
                                    }

                                    /*
                                     * A middle step of a batch is verified by the
                                     * step that follows it, not by a second look.
                                     *
                                     * Watching the screen settle costs a second and
                                     * a walk of the whole tree, and in the middle of
                                     * a batch it answers a question the next step is
                                     * about to answer better: typing into the search
                                     * field only succeeds if the tap opened it, and
                                     * if it did not, that step fails, the rest is
                                     * abandoned and the model gets the real screen.
                                     * So the cheap evidence is the true one here,
                                     * and the last step is still checked properly.
                                     */
                                    else -> true
                                }
                                if (!verified) everythingWorked = false
                                outcomes += ToolOutcomeMessage(
                                    callId = call.id,
                                    toolName = call.name,
                                    ok = true,
                                    summary = result.summary,
                                    data = data,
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

                    /*
                     * One call, one command.
                     *
                     * The model may write the answer in the same response as
                     * the steps: "Открываю Telegram" with the launch, "Готово,
                     * отправил маме" with the last tap. When every step ran,
                     * and the screen confirmed the one that claimed to change
                     * it, there is nothing left to decide — asking the provider
                     * again only pays for a second call to be told what the
                     * device already knows.
                     *
                     * The guard is the whole of it. One failure, one step that
                     * never ran, one unverified effect, and the sentence is
                     * dropped and the model gets the screen: a reply that says
                     * "отправил" about a message that was never sent is worse
                     * than any number of round trips.
                     */
                    val closing = decision.closingReply.trim()
                    if (everythingWorked && closing.isNotEmpty()) {
                        rememberPlan(planFrom(executions))
                        trace.record(AgentTrace.Stage.RESPONSE, closing, clock.nowEpochMillis())
                        val message = AssistantMessage.Model(closing)
                        emit(AgentEvent.Speaking(message))
                        emit(
                            finish(
                                AgentOutcome(message, AgentStopReason.COMPLETED, executions),
                            ),
                        )
                        return@flow
                    }

                    toolResults = outcomes
                    userMessage = null
                    // Re-read the screen after every round of tools, not only
                    // after one that claimed to change it. A tap that failed
                    // moves the screen just as often as one that worked, and
                    // "open Telegram, find Aziz, write to him" is a sequence of
                    // steps each of which is planned from what the last one
                    // left on the display. Planning step three against the
                    // screen from step one is why the second step never
                    // happened.
                    //
                    // In full from here on: something is being acted on now, so
                    // the elements are what a tool needs (§55), which is the
                    // line the privacy setting draws.
                    screenContext = contextBuilder.screenContext(
                        uiObserver,
                        ScreenDetail.FULL,
                        // Whatever verification just read. Reading it twice per
                        // step was a tenth of a second and a whole tree walk
                        // for a screen that had not moved in between.
                        alreadyRead = lastVerifiedScreen,
                    )
                    if (needsScreenRefresh || screenContext != null) {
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

    /**
     * The tools worth offering for this step.
     *
     * Two of them were being spent on questions this request has already
     * answered, and a tool that is offered is a tool that gets called however
     * often the prompt says otherwise. In one trace of a single command,
     * read_screen was called six times against a screen that was attached to
     * every one of those same requests, and the vision model — six seconds and
     * a picture of the display — was asked "which app is this?" about a screen
     * listed underneath the question in words.
     *
     * So the loop stops offering them rather than asking the model not to use
     * them:
     *
     *  - read_screen is offered only when the screen could not be read, which
     *    is the one case where it can say something new;
     *  - take_screenshot is offered when the user has just asked something —
     *    "what is this photo?" is a real question for a vision model — and when
     *    there is no readable screen. Not in the middle of carrying out a task,
     *    where the tree says everything and costs a hundredth as much.
     *
     * Everything else is always offered. The list is otherwise the same from
     * step to step, which matters for more than tidiness: the tool definitions
     * are the front of the cached prompt, and a list that changed every step
     * would be paid for in full every step.
     */
    private fun offeredTools(
        granted: Set<DeviceCapability>,
        screenContext: String?,
        stepIndex: Int,
    ): List<ToolSpec> {
        val specs = registry.availableSpecs(granted, online = true)
        val screenIsAttached = screenContext != null
        return specs.filterNot { spec ->
            when (spec.name) {
                READ_SCREEN -> screenIsAttached
                TAKE_SCREENSHOT -> screenIsAttached && stepIndex > 0
                else -> false
            }
        }
    }

    /**
     * Runs one of the user's own commands.
     *
     * Every step goes through the same executor, the same confirmation policy
     * and the same verification as a step the model asked for — a protocol is
     * a shortcut past the thinking, not past the safety. Sensitive steps still
     * stop and ask; conditions still work, so a protocol written for a phone
     * that sometimes opens on the wrong screen copes with it.
     *
     * A step that fails on the screen — nothing to tap, the wrong screen in
     * front, an argument that made no sense here — hands what it managed to the
     * model through [onStuck], which finishes the job by thinking. A step that
     * fails on the phone instead — no permission, the service stopped, no
     * network, the app not installed — ends the protocol and says which, because
     * no amount of thinking installs an app.
     */
    private fun runProtocol(
        match: ProtocolMatcher.Match,
        trace: AgentTrace,
        executions: MutableList<ToolExecutionRecord>,
        deadline: Long,
        /** Called with what the protocol did, when the model should finish it. */
        onStuck: (List<ToolOutcomeMessage>) -> Unit,
    ): Flow<AgentEvent> = flow {
        val seen = mutableListOf<String>()
        val spoken = match.spokenText

        /** What each step did, in the form the model reads. */
        val outcomes = mutableListOf<ToolOutcomeMessage>()

        match.protocol.steps.forEachIndexed { index, rawStep ->
            if (clock.nowEpochMillis() >= deadline) {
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

            val step = rawStep.filled(spoken)
            val call = ToolCall(
                id = "p${index + 1}",
                name = step.tool,
                arguments = JsonObject(step.arguments.mapValues { (_, value) -> JsonPrimitive(value) }),
            )

            val guard = StepGuard.from(call.arguments)
            if (guard != null && !guard.allows(screenTextNow())) {
                trace.record(
                    stage = AgentTrace.Stage.PLAN,
                    detail = "skipped ${call.name}: ${guard.explain()}",
                    nowEpochMillis = clock.nowEpochMillis(),
                )
                return@forEachIndexed
            }
            val runnable = if (guard == null) call else call.copy(arguments = StepGuard.strip(call.arguments))

            emit(AgentEvent.ToolStarted(runnable.name))
            val record = runTool(runnable, confirmed = false, executions, seen)
            trace.recordTool(record, clock.nowEpochMillis())
            emit(AgentEvent.ToolFinished(record))

            when (val result = record.result) {
                is ToolResult.NeedsConfirmation -> {
                    // A protocol may contain something irreversible, and a
                    // saved command is not standing consent to send a message
                    // (§29). It stops here exactly as the model's own call
                    // would.
                    emit(
                        finish(
                            AgentOutcome(
                                reply = AssistantMessage.local(LocalMessageId.CONFIRM_ACTION, result.action),
                                stopReason = AgentStopReason.NEEDS_CONFIRMATION,
                                executions = executions,
                                pendingConfirmation = PendingConfirmation(
                                    action = result.action,
                                    call = runnable,
                                    createdAtEpochMillis = clock.nowEpochMillis(),
                                ),
                            ),
                        ),
                    )
                    return@flow
                }

                is ToolResult.Failure -> {
                    trace.record(
                        stage = AgentTrace.Stage.FAILURE,
                        detail = "protocol step ${index + 1} (${call.name}): ${result.message}",
                        nowEpochMillis = clock.nowEpochMillis(),
                    )
                    outcomes += ToolOutcomeMessage(
                        callId = call.id,
                        toolName = call.name,
                        ok = false,
                        summary = result.message,
                        data = mapOf("error" to result.code.name),
                    )
                    if (result.code !in UNTHINKABLE) {
                        onStuck(outcomes.toList())
                        return@flow
                    }
                    emit(
                        finish(
                            AgentOutcome(
                                reply = AssistantMessage.local(
                                    LocalMessageId.PROTOCOL_STEP_FAILED,
                                    match.protocol.name,
                                    (index + 1).toString(),
                                    // Why, in a word the device can translate.
                                    // "Stopped at step 3" tells somebody who
                                    // wrote the protocol nothing they can act
                                    // on; "could not find what to tap" tells
                                    // them the screen was not the one that
                                    // step was written for.
                                    //
                                    // A missing permission carries which one:
                                    // "a permission is missing" is the least
                                    // useful true sentence there is, and the
                                    // permission in question is nearly always
                                    // Accessibility having been stopped by the
                                    // system again — which is a thing the user
                                    // can fix in twenty seconds if somebody
                                    // tells them that is what happened.
                                    result.missingCapability
                                        ?.let { "${result.code.name}:$it" }
                                        ?: result.code.name,
                                ),
                                stopReason = AgentStopReason.UNRECOVERABLE_FAILURE,
                                executions = executions,
                            ),
                        ),
                    )
                    return@flow
                }

                is ToolResult.Success -> {
                    val spec = registry[call.name]?.spec
                    if (spec?.verification == VerificationPolicy.OBSERVE_SCREEN) {
                        screenVerifier.verify(result.data["package"])
                    }
                    outcomes += ToolOutcomeMessage(
                        callId = call.id,
                        toolName = call.name,
                        ok = true,
                        summary = result.summary,
                        data = result.data,
                    )
                }
            }
        }

        val message = match.protocol.reply
            ?.let { AssistantMessage.Model(it) }
            ?: AssistantMessage.local(LocalMessageId.PROTOCOL_DONE, match.protocol.name)
        emit(AgentEvent.Speaking(message))
        emit(finish(AgentOutcome(message, AgentStopReason.COMPLETED, executions)))
    }

    /**
     * The screen as text, for a condition to be checked against.
     *
     * A walk of the view tree, on the device, costing no call to anybody. An
     * unreadable screen answers with nothing, which fails a `when_screen_has`
     * and passes an `unless_screen_has` — the safe way round: a step the model
     * asked for happens unless the screen actively says it is unnecessary.
     */
    private suspend fun screenTextNow(): String {
        if (!uiObserver.isConnected) return ""
        val snapshot = runCatching { uiObserver.snapshot() }.getOrNull() ?: return ""
        if (snapshot.empty) return ""
        return snapshot.toPromptText()
    }

    /**
     * What this turn actually did, as protocol steps.
     *
     * Only what succeeded, and only what changes something: read_screen and
     * the rest of the looking is how the model worked out the plan, not part
     * of the plan. Arguments are the redacted ones the record kept, which is
     * the same text the user would see in the protocol list.
     */
    private fun planFrom(executions: List<ToolExecutionRecord>): List<ProtocolStep> = executions
        .filter { it.result is ToolResult.Success }
        .filterNot { registry[it.toolName]?.spec?.readOnly == true }
        .map { ProtocolStep(tool = it.toolName, arguments = it.redactedArguments) }

    private suspend fun runTool(
        call: ToolCall,
        confirmed: Boolean,
        executions: MutableList<ToolExecutionRecord>,
        seen: MutableList<String>,
    ): ToolExecutionRecord {
        repeatedCall(call, seen)?.let { refusal ->
            executions += refusal
            return refusal
        }
        return executor.execute(call, confirmed).also { executions += it }
    }

    /**
     * Refuses a call that has already been made, unchanged, twice.
     *
     * This is not a safety rail, it is the difference between an assistant and
     * a stuck one. A request to open a chat spent its entire budget tapping the
     * same tab twenty times: the tap worked every time, the screen the model was
     * reading did not say what it expected, so it tapped again — with the thing
     * it was looking for listed on that very screen. Telling a model "you have
     * done this twice, it changed nothing, do something else" is the one piece
     * of information it cannot get from the screen, and it costs one comparison.
     *
     * Only identical calls count. Tapping two different rows, or typing two
     * different words, is progress however similar it looks.
     */
    private fun repeatedCall(
        call: ToolCall,
        seen: MutableList<String>,
    ): ToolExecutionRecord? {
        val signature = "${call.name}(${call.arguments})"
        val recent = seen.takeLast(RECENT_CALLS)
        seen += signature

        // Reading the screen again is not a loop, it is the job: every action is
        // followed by a look, so read_screen with no arguments comes round as
        // often as there are steps. Only something that changes the device can
        // be stuck.
        if (registry[call.name]?.spec?.readOnly == true) return null

        val already = recent.count { it == signature }
        if (already < MAX_IDENTICAL_CALLS) return null

        logger.warn(TAG, "Refusing a ${call.name} call repeated $already times")
        return ToolExecutionRecord(
            callId = call.id,
            toolName = call.name,
            redactedArguments = call.arguments.mapValues { (_, value) -> value.toString() },
            result = ToolResult.Failure(
                code = ToolErrorCode.VERIFICATION_FAILED,
                message = "You have already called ${call.name} with exactly these arguments " +
                    "$already times and nothing changed. It will not work the third time either. " +
                    "Read the screen and act on what is actually on it — the thing you are " +
                    "looking for is often already listed — or take a different route, or tell " +
                    "the user plainly what is in the way.",
                recoverable = true,
            ),
            durationMillis = 0,
            startedAtEpochMillis = clock.nowEpochMillis(),
        )
    }

    /**
     * Local commands only finish the turn when they clearly succeeded; anything
     * else is handed to the model, which may have a better idea.
     */
    private fun failureMessage(failure: ToolResult.Failure): AssistantMessage = when (failure.code) {
        ToolErrorCode.MISSING_PERMISSION -> AssistantMessage.local(
            LocalMessageId.MISSING_PERMISSION,
            failure.missingCapability?.lowercase()?.replace('_', ' ') ?: failure.message,
        )

        ToolErrorCode.SERVICE_UNAVAILABLE -> AssistantMessage.local(LocalMessageId.ACCESSIBILITY_UNAVAILABLE)

        // The switch is on and the service is bound; it is simply not being
        // given anything. Telling this user to grant a permission sends them to
        // a page that already says yes, which is where the last two evenings
        // went.
        ToolErrorCode.SERVICE_BLIND -> AssistantMessage.local(LocalMessageId.ACCESSIBILITY_BLIND)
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
        is AssistantGatewayFailure.ServerTooOld -> AssistantMessage.local(LocalMessageId.SERVER_TOO_OLD)
        is AssistantGatewayFailure.ServerError ->
            AssistantMessage.local(LocalMessageId.SERVER_ERROR, error.code.toString())
        else -> AssistantMessage.local(LocalMessageId.BACKEND_UNREACHABLE)
    }

    companion object {
        private const val TAG = "AgentLoop"

        /**
         * Failures a protocol cannot think its way past.
         *
         * Everything else — nothing on the screen to tap, two things with that
         * name, an argument that meant nothing here, a step that timed out — is
         * a wrong guess about the screen, and a wrong guess about the screen is
         * exactly what the model is for. These are the phone saying no: a
         * permission that is not granted, a service that is not running, an app
         * that is not installed, a network that is not there. Handing one of
         * these to the model buys a request and the same answer.
         */
        private val UNTHINKABLE = setOf(
            ToolErrorCode.MISSING_PERMISSION,
            ToolErrorCode.SERVICE_UNAVAILABLE,
            ToolErrorCode.SERVICE_BLIND,
            ToolErrorCode.APP_NOT_INSTALLED,
            ToolErrorCode.NETWORK_UNAVAILABLE,
            ToolErrorCode.NOT_SUPPORTED_ON_DEVICE,
            ToolErrorCode.CONFIRMATION_DECLINED,
        )

        /** Answered by the screen attached to every request. */
        private const val READ_SCREEN = "read_screen"

        /** Six seconds and a vision call; a last resort, not a way to look. */
        private const val TAKE_SCREENSHOT = "take_screenshot"

        /**
         * How many times the same call, with the same arguments, is allowed.
         *
         * Two: once to try it, once in case the screen was mid-transition. A
         * third is not persistence, it is a loop — a single request once spent
         * its whole budget tapping one tab twenty times while what it was
         * looking for sat on the screen it kept re-reading.
         */
        private const val MAX_IDENTICAL_CALLS = 2

        /**
         * How many steps one answer of the model may ask for.
         *
         * A request used to cost ten to twenty calls to the provider because
         * the loop asked for one step at a time and paid for the whole prompt
         * again on each — around ten cents a command, which at a hundred
         * commands a day is a bill nobody would keep paying. Most of those
         * steps were not decisions at all: tap search, type a name, submit.
         * Sent together they cost one call, and the ones that are decisions —
         * which row is the right chat — still get their own.
         *
         * Six, because that is roughly the longest stretch of a real request
         * that is genuinely known in advance. Past it the model is describing
         * screens nobody has seen, and a wrong guess at step seven undoes the
         * six that worked.
         */
        const val MAX_BATCH = 6

        /**
         * How far back a repeat still counts.
         *
         * Long enough to catch tap-read-tap-read going nowhere, short enough
         * that coming back to the same button later in a long request — which
         * is ordinary — is not mistaken for it.
         */
        private const val RECENT_CALLS = 6

        /**
         * How many plan-act-observe rounds one request gets.
         *
         * Eight was enough for "open Telegram" and nothing more. A request like
         * "open Telegram, find Aziz and write to him" is open, read, tap search,
         * type a name, read, tap the contact, tap the input, type, tap send —
         * nine before anything goes wrong, and something usually does. The limit
         * exists so a confused agent stops rather than loops (§28); it should
         * not be the reason an ordinary three-part request is abandoned halfway.
         */
        /*
         * Sixteen became twenty when half the steps stopped being wasted.
         *
         * Most of a request's budget used to go on read_screen calls asking for
         * a screen that had already been sent, so a three-part request ran out
         * somewhere in the middle and the user retyped it. With those gone and
         * repeats refused, twenty steps of real work is further than sixteen
         * ever reached — and costs less, because all but the first go to the
         * fast model.
         */
        /*
         * Twelve, now that a step is a batch rather than a single tap.
         *
         * The limit exists so a confused agent stops instead of looping (§28),
         * and with six actions allowed per step twelve steps is seventy-two
         * actions — further than any real request goes. It is also the ceiling
         * on what one command can cost, and twenty rounds of a model that has
         * lost the thread is not a budget anybody agreed to.
         */
        const val DEFAULT_MAX_STEPS = 12

        /**
         * One request may occupy the device for this long at most (§28).
         *
         * Each round costs a model call plus a settle for the screen, so the old
         * ninety seconds ran out around the sixth step — the budget, not the
         * step limit, was what ended most multi-part requests.
         */
        const val DEFAULT_BUDGET_MILLIS = 180_000L
        private const val MAX_CONSECUTIVE_FAILURES = 3
    }
}

/** Network reachability, injected so the loop stays testable. */
fun interface Connectivity {
    fun isOnline(): Boolean
}
