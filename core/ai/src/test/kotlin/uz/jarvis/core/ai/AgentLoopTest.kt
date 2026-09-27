package uz.jarvis.core.ai

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.jarvis.core.tools.ConfirmationPolicy
import uz.jarvis.core.tools.ToolExecutor
import uz.jarvis.core.tools.ToolRegistry
import uz.jarvis.domain.assistant.AgentDecision
import uz.jarvis.domain.assistant.AgentEvent
import uz.jarvis.domain.assistant.AgentStopReason
import uz.jarvis.domain.assistant.AgentTurnRequest
import uz.jarvis.domain.assistant.AssistantGateway
import uz.jarvis.domain.assistant.AssistantGatewayFailure
import uz.jarvis.domain.assistant.AssistantMessage
import uz.jarvis.domain.assistant.AssistantRequest
import uz.jarvis.domain.assistant.InputChannel
import uz.jarvis.domain.assistant.LocalMessageId
import uz.jarvis.domain.assistant.ModelTier
import uz.jarvis.domain.assistant.PendingConfirmation
import uz.jarvis.domain.automation.Protocol
import uz.jarvis.domain.automation.ProtocolStep
import uz.jarvis.domain.permission.DeviceCapability
import uz.jarvis.domain.settings.AssistantSettings
import uz.jarvis.domain.settings.ConfirmationLevel
import uz.jarvis.domain.settings.PrivacySettings
import uz.jarvis.domain.tool.ParameterType
import uz.jarvis.domain.tool.Tool
import uz.jarvis.domain.tool.ToolArguments
import uz.jarvis.domain.tool.ToolCall
import uz.jarvis.domain.tool.ToolErrorCode
import uz.jarvis.domain.tool.ToolParameter
import uz.jarvis.domain.tool.ToolResult
import uz.jarvis.domain.tool.ToolSensitivity
import uz.jarvis.domain.tool.ToolSpec
import uz.jarvis.domain.tool.VerificationPolicy
import uz.jarvis.domain.ui.UiElement
import uz.jarvis.domain.ui.UiObserver
import uz.jarvis.domain.ui.UiSnapshot

class AgentLoopTest {

    private class FakeTool(
        override val spec: ToolSpec,
        private val result: ToolResult = ToolResult.Success("done"),
        /** Shared between tools when a test cares what ran in what order. */
        private val order: MutableList<String>? = null,
    ) : Tool {
        val calls = mutableListOf<ToolArguments>()
        override suspend fun execute(arguments: ToolArguments): ToolResult {
            calls += arguments
            order?.add(spec.name)
            return result
        }
    }

    private class ScriptedGateway(private val decisions: MutableList<AgentDecision>) : AssistantGateway {
        val requests = mutableListOf<AgentTurnRequest>()

        fun enqueue(decision: AgentDecision) {
            decisions += decision
        }

        override suspend fun decide(request: AgentTurnRequest): Result<AgentDecision> {
            requests += request
            check(decisions.isNotEmpty()) { "Gateway called more times than the test scripted" }
            return Result.success(decisions.removeAt(0))
        }
    }

    private class FailingGateway(private val failure: Throwable) : AssistantGateway {
        override suspend fun decide(request: AgentTurnRequest): Result<AgentDecision> =
            Result.failure(failure)
    }

    private object DisconnectedUi : UiObserver {
        override val isConnected = false
        override suspend fun snapshot() = UiSnapshot.unavailable("accessibility off")
        override suspend fun awaitScreenChange(timeoutMillis: Long) = false
    }

    /** A screen the agent can actually read, showing [foreground]. */
    private class VisibleUi(
        private val foreground: String,
        private val label: String,
    ) : UiObserver {
        /**
         * How many times something waited for this screen to settle.
         *
         * Each wait is a second of the user's time and a walk of the whole view
         * tree, so a test that counts them is testing how fast the assistant
         * feels.
         */
        var settleWaits = 0
        override val isConnected = true
        override suspend fun snapshot() = UiSnapshot(
            packageName = foreground,
            appLabel = label,
            screenTitle = "Chats",
            elements = listOf(UiElement(id = "e1", text = "Aziz", clickable = true)),
            capturedAtEpochMillis = 1L,
        )

        override suspend fun awaitScreenChange(timeoutMillis: Long): Boolean {
            settleWaits++
            return true
        }
    }

    /** A screen that is readable and never changes, however hard it is tapped. */
    private class StuckUi(
        private val foreground: String,
        private val label: String,
    ) : UiObserver {
        override val isConnected = true
        override suspend fun snapshot() = UiSnapshot(
            packageName = foreground,
            appLabel = label,
            screenTitle = "Chats",
            elements = listOf(UiElement(id = "e1", text = "Aziz", clickable = true)),
            capturedAtEpochMillis = 1L,
        )

        override suspend fun awaitScreenChange(timeoutMillis: Long) = false
    }

    private val openAppSpec = ToolSpec(
        name = "open_app",
        description = "Open an application",
        parameters = listOf(ToolParameter("app_name", ParameterType.STRING, "app")),
        verification = VerificationPolicy.OBSERVE_SCREEN,
    )

    private val smsSpec = ToolSpec(
        name = "send_sms",
        description = "Send an SMS",
        parameters = listOf(
            ToolParameter("contact", ParameterType.STRING, "who"),
            ToolParameter("message", ParameterType.STRING, "what"),
        ),
        requiredCapabilities = setOf(DeviceCapability.SMS),
        sensitivity = ToolSensitivity.ELEVATED,
    )

    private fun loop(
        tools: List<Tool>,
        decisions: MutableList<AgentDecision>,
        online: Boolean = true,
        granted: Set<DeviceCapability> = setOf(DeviceCapability.SMS),
        gateway: ScriptedGateway = ScriptedGateway(decisions),
        ui: UiObserver = DisconnectedUi,
        settings: AssistantSettings = AssistantSettings(),
        protocols: List<Protocol> = emptyList(),
    ): Pair<AgentLoop, ScriptedGateway> {
        val registry = ToolRegistry(tools)
        val executor = ToolExecutor(
            registry = registry,
            capabilityGate = { granted },
            confirmationPolicy = ConfirmationPolicy { ConfirmationLevel.ELEVATED_AND_ABOVE },
        )
        val loop = AgentLoop(
            gateway = gateway,
            executor = executor,
            registry = registry,
            capabilityGate = { granted },
            uiObserver = ui,
            modelRouter = ModelRouter(),
            contextBuilder = AgentContextBuilder(
                memoryProvider = { emptyList() },
                shortTermProvider = { null },
                selfPackage = SELF_PACKAGE,
            ),
            connectivity = { online },
            settingsProvider = { settings },
            protocols = { protocols },
            screenVerifier = ScreenVerifier(ui, selfPackage = SELF_PACKAGE),
        )
        return loop to gateway
    }

    private suspend fun messageAfterFailure(failure: Throwable): AssistantMessage {
        val registry = ToolRegistry(emptyList())
        val loop = AgentLoop(
            gateway = FailingGateway(failure),
            executor = ToolExecutor(
                registry = registry,
                capabilityGate = { emptySet() },
                confirmationPolicy = ConfirmationPolicy { ConfirmationLevel.ELEVATED_AND_ABOVE },
            ),
            registry = registry,
            capabilityGate = { emptySet() },
            uiObserver = DisconnectedUi,
            modelRouter = ModelRouter(),
            contextBuilder = AgentContextBuilder(
                memoryProvider = { emptyList() },
                shortTermProvider = { null },
            ),
            connectivity = { true },
            settingsProvider = { AssistantSettings() },
        )
        return outcomeOf(loop.handle(request("что там по погоде")).toList()).reply
    }

    @Test
    fun `a signed-out device is told to sign in, not to check its network`() = runTest {
        val reply = messageAfterFailure(AssistantGatewayFailure.NotSignedIn())
        assertEquals(LocalMessageId.NOT_SIGNED_IN, (reply as AssistantMessage.Local).id)
    }

    @Test
    fun `a spent quota says so`() = runTest {
        val reply = messageAfterFailure(AssistantGatewayFailure.QuotaReached())
        assertEquals(LocalMessageId.QUOTA_REACHED, (reply as AssistantMessage.Local).id)
    }

    @Test
    fun `a backend without a working provider is distinguished from a dead backend`() = runTest {
        val reply = messageAfterFailure(AssistantGatewayFailure.AiUnavailable())
        assertEquals(LocalMessageId.AI_UNAVAILABLE, (reply as AssistantMessage.Local).id)
    }

    @Test
    fun `a server that rejects the request is named as out of date`() = runTest {
        // 400 on an assistant turn means the deployed server does not
        // understand a field this app sends. Showing the number sent people
        // looking at the phone, where there is nothing to fix.
        val reply = messageAfterFailure(AssistantGatewayFailure.ServerTooOld())
        assertEquals(LocalMessageId.SERVER_TOO_OLD, (reply as AssistantMessage.Local).id)
    }

    @Test
    fun `an unexpected status code is reported with its number`() = runTest {
        val reply = messageAfterFailure(AssistantGatewayFailure.ServerError(503)) as AssistantMessage.Local
        assertEquals(LocalMessageId.SERVER_ERROR, reply.id)
        assertEquals(listOf("503"), reply.arguments)
    }

    @Test
    fun `only a genuine network failure claims the server is unreachable`() = runTest {
        val reply = messageAfterFailure(AssistantGatewayFailure.Unreachable(java.io.IOException("no route")))
        assertEquals(LocalMessageId.BACKEND_UNREACHABLE, (reply as AssistantMessage.Local).id)
    }

    private fun request(text: String, alternatives: List<String> = emptyList()) =
        AssistantRequest(
            text = text,
            channel = InputChannel.VOICE,
            conversationId = "c1",
            alternatives = alternatives,
        )

    private suspend fun outcomeOf(events: List<AgentEvent>) =
        (events.last() as AgentEvent.Finished).outcome

    @Test
    fun `even a command a pattern could match is decided by the model`() = runTest {
        val tool = FakeTool(ToolSpec(name = "press_back", description = "Back"))
        val (loop, gateway) = loop(
            tools = listOf(tool),
            decisions = mutableListOf(
                AgentDecision.CallTools(listOf(ToolCall("1", "press_back", JsonObject(emptyMap())))),
                AgentDecision.Respond("Готово."),
            ),
        )

        val events = loop.handle(request("Jarvis, go back")).toList()

        assertEquals(AgentStopReason.COMPLETED, outcomeOf(events).stopReason)
        assertEquals(1, tool.calls.size)
        // Two turns: one to decide what "go back" means, one to speak the result.
        assertEquals(2, gateway.requests.size)
    }

    @Test
    fun `stop is still answered on the device, without the model`() = runTest {
        val tool = FakeTool(ToolSpec(name = "press_back", description = "Back"))
        val (loop, gateway) = loop(listOf(tool), mutableListOf())

        val events = loop.handle(request("стоп")).toList()

        assertEquals(AgentStopReason.CANCELLED, outcomeOf(events).stopReason)
        assertTrue(gateway.requests.isEmpty())
        assertTrue(tool.calls.isEmpty())
    }

    @Test
    fun `runs a tool then answers`() = runTest {
        val tool = FakeTool(openAppSpec, ToolResult.Success("Opened Telegram"))
        val (loop, gateway) = loop(
            tools = listOf(tool),
            decisions = mutableListOf(
                AgentDecision.CallTools(
                    listOf(ToolCall("1", "open_app", buildJsonObject { put("app_name", "Telegram") })),
                ),
                AgentDecision.Respond("Telegram is open."),
            ),
        )

        val events = loop.handle(request("show me telegram messages")).toList()
        val outcome = outcomeOf(events)

        assertEquals(AssistantMessage.Model("Telegram is open."), outcome.reply)
        assertEquals(AgentStopReason.COMPLETED, outcome.stopReason)
        assertEquals(1, tool.calls.size)
        // The second turn carries the tool result back to the model.
        assertEquals(1, gateway.requests[1].toolResults.size)
    }

    @Test
    fun `an action the screen confirms is reported as verified, with the evidence`() = runTest {
        val tool = FakeTool(
            openAppSpec,
            // Exactly what OpenAppTool returns: it cannot confirm its own
            // effect, which is the whole reason the screen is consulted.
            ToolResult.Success(
                summary = "Opened Telegram",
                data = mapOf("package" to "org.telegram.messenger", "app" to "Telegram"),
                verified = false,
            ),
        )
        val (loop, gateway) = loop(
            tools = listOf(tool),
            decisions = mutableListOf(
                AgentDecision.CallTools(
                    listOf(ToolCall("1", "open_app", buildJsonObject { put("app_name", "Telegram") })),
                ),
                AgentDecision.Respond("Телеграм открыт."),
            ),
            ui = VisibleUi("org.telegram.messenger", "Telegram"),
        )

        loop.handle(request("открой телеграм")).toList()

        val outcome = gateway.requests[1].toolResults.single()
        assertTrue(outcome.verified)
        // The model needs something it can say out loud, not just a boolean.
        assertEquals("Telegram is in the foreground", outcome.data["screen"])
    }

    @Test
    fun `the model sees the screen before it decides, not only afterwards`() = runTest {
        val (loop, gateway) = loop(
            tools = emptyList(),
            decisions = mutableListOf(AgentDecision.Respond("Нажал.")),
            ui = VisibleUi("org.telegram.messenger", "Telegram"),
            settings = sharingTheWholeScreen,
        )

        loop.handle(request("нажми на Азиза")).toList()

        val screen = requireNotNull(gateway.requests.first().screenContext)
        assertTrue(screen, screen.contains("Telegram"))
        assertTrue(screen, screen.contains("Aziz"))
    }

    @Test
    fun `minimising cloud data sends which app is open, not what is written in it`() = runTest {
        // The default. The switch existed in the privacy screen and changed
        // nothing; naming the foreground app is what the model needs to stop
        // mistaking JARVIS's own window for a failed launch, and the messages on
        // the screen are not part of that.
        val (loop, gateway) = loop(
            tools = emptyList(),
            decisions = mutableListOf(AgentDecision.Respond("Нажал.")),
            ui = VisibleUi("org.telegram.messenger", "Telegram"),
        )

        loop.handle(request("нажми на Азиза")).toList()

        val screen = requireNotNull(gateway.requests.first().screenContext)
        assertTrue(screen, screen.contains("Telegram"))
        assertFalse(screen, screen.contains("Aziz"))
    }

    @Test
    fun `our own window is labelled as ours rather than read as a failed action`() = runTest {
        val (loop, gateway) = loop(
            tools = emptyList(),
            decisions = mutableListOf(AgentDecision.Respond("Привет!")),
            ui = VisibleUi(SELF_PACKAGE, "JARVIS"),
        )

        loop.handle(request("привет")).toList()

        val screen = requireNotNull(gateway.requests.first().screenContext)
        assertTrue(screen, screen.contains("JARVIS's own window"))
    }

    @Test
    fun `what else the recogniser heard reaches the model`() = runTest {
        val (loop, gateway) = loop(
            tools = emptyList(),
            decisions = mutableListOf(AgentDecision.Respond("Открываю Telegram.")),
        )

        loop.handle(request("accreditation", alternatives = listOf("открой телеграм"))).toList()

        val turn = gateway.requests.single()
        assertEquals(listOf("открой телеграм"), turn.transcriptAlternatives)
        // Choosing between readings is judgement, so it is not the cheap model's.
        assertEquals(ModelTier.REASONING, turn.tier)
    }

    @Test
    fun `the model is told when the user spoke rather than typed`() = runTest {
        val (loop, gateway) = loop(
            tools = emptyList(),
            decisions = mutableListOf(AgentDecision.Respond("Привет!")),
        )

        loop.handle(request("привет")).toList()

        val device = requireNotNull(gateway.requests.single().deviceContext)
        assertTrue(device, device.contains("spoken"))
    }

    @Test
    fun `an unverifiable action is reported as unverified to the model`() = runTest {
        val tool = FakeTool(openAppSpec, ToolResult.Success("Opened Telegram"))
        val (loop, gateway) = loop(
            tools = listOf(tool),
            decisions = mutableListOf(
                AgentDecision.CallTools(
                    listOf(ToolCall("1", "open_app", buildJsonObject { put("app_name", "Telegram") })),
                ),
                AgentDecision.Respond("I opened it, but couldn't confirm the screen."),
            ),
        )

        loop.handle(request("open telegram and check the chat")).toList()

        // The accessibility service is off, so success must not be claimed blindly.
        assertFalse(gateway.requests[1].toolResults.single().verified)
    }

    @Test
    fun `a request that takes many steps is not cut off halfway`() = runTest {
        // "Open Telegram, find Aziz, write to him" is open, read, tap search,
        // type, read, tap the contact, tap the field, type, send. The old limit
        // of eight ended it somewhere around finding the contact, and the user
        // was told JARVIS had given up on a request it was most of the way
        // through.
        val tool = FakeTool(openAppSpec, ToolResult.Success("did it"))
        val steps = 10
        // Ten different steps, because that is what a long request is. Ten
        // identical ones would be a loop, and the loop guard now stops those on
        // the third — see `a call that has changed nothing twice is refused`.
        val decisions = MutableList<AgentDecision>(steps) {
            AgentDecision.CallTools(
                listOf(ToolCall("$it", "open_app", buildJsonObject { put("app_name", "app$it") })),
            )
        }
        decisions += AgentDecision.Respond("Отправил.")
        val (loop, _) = loop(
            tools = listOf(tool),
            decisions = decisions,
            ui = VisibleUi("org.telegram.messenger", "Telegram"),
        )

        val outcome = outcomeOf(loop.handle(request("открой телеграм, найди Азиза и напиши ему")).toList())

        assertEquals(AgentStopReason.COMPLETED, outcome.stopReason)
        assertEquals(steps, tool.calls.size)
    }

    @Test
    fun `the screen is re-read after a step fails, so the next one can recover`() = runTest {
        val failing = FakeTool(
            ToolSpec(
                name = "click_element",
                description = "Tap",
                parameters = listOf(ToolParameter("text", ParameterType.STRING, "what")),
                verification = VerificationPolicy.OBSERVE_SCREEN,
            ),
            ToolResult.Failure(ToolErrorCode.TARGET_NOT_FOUND, "no such element", recoverable = true),
        )
        val (loop, gateway) = loop(
            tools = listOf(failing),
            decisions = mutableListOf(
                AgentDecision.CallTools(
                    listOf(ToolCall("1", "click_element", buildJsonObject { put("text", "Поиск") })),
                ),
                AgentDecision.Respond("Не нашёл кнопку поиска."),
            ),
            ui = VisibleUi("org.telegram.messenger", "Telegram"),
        )

        loop.handle(request("найди Азиза")).toList()

        // A tap that missed still moves the screen as often as one that landed,
        // and the model cannot pick a different target without seeing it.
        val screen = requireNotNull(gateway.requests[1].screenContext)
        assertTrue(screen, screen.contains("Aziz"))
    }

    @Test
    fun `sensitive action stops for confirmation and runs only after a clear yes`() = runTest {
        val tool = FakeTool(smsSpec)
        val (loop, gateway) = loop(
            tools = listOf(tool),
            decisions = mutableListOf(
                AgentDecision.CallTools(
                    listOf(
                        ToolCall(
                            "1",
                            "send_sms",
                            buildJsonObject {
                                put("contact", "Ali")
                                put("message", "On my way")
                            },
                        ),
                    ),
                ),
            ),
        )

        val first = outcomeOf(loop.handle(request("text Ali that I'm on my way")).toList())
        assertEquals(AgentStopReason.NEEDS_CONFIRMATION, first.stopReason)
        assertEquals(0, tool.calls.size)

        val pending = requireNotNull(first.pendingConfirmation)

        // An unrelated answer is not consent.
        val unclear = outcomeOf(loop.handle(request("what time is it"), pending).toList())
        assertEquals(AgentStopReason.NEEDS_CONFIRMATION, unclear.stopReason)
        assertEquals(0, tool.calls.size)

        gateway.enqueue(AgentDecision.Respond("Sent."))
        val confirmed = outcomeOf(loop.handle(request("confirm"), pending).toList())
        assertEquals(1, tool.calls.size)
        assertEquals(AgentStopReason.COMPLETED, confirmed.stopReason)
        assertEquals(AssistantMessage.Model("Sent."), confirmed.reply)
        // The model is told what the confirmed tool actually did.
        assertEquals("send_sms", gateway.requests.last().toolResults.single().toolName)
    }

    @Test
    fun `declining cancels without executing`() = runTest {
        val tool = FakeTool(smsSpec)
        val (loop, _) = loop(listOf(tool), mutableListOf())
        val pending = PendingConfirmation(
            action = "Send an SMS",
            call = ToolCall("1", "send_sms", JsonObject(emptyMap())),
            createdAtEpochMillis = 0,
        )

        val outcome = outcomeOf(loop.handle(request("no"), pending).toList())

        assertEquals(AssistantMessage.local(LocalMessageId.CANCELLED), outcome.reply)
        assertEquals(0, tool.calls.size)
    }

    @Test
    fun `offline turns still do local work and say so honestly`() = runTest {
        val (loop, gateway) = loop(
            tools = listOf(FakeTool(ToolSpec(name = "press_home", description = "Home"))),
            decisions = mutableListOf(),
            online = false,
        )

        val outcome = outcomeOf(loop.handle(request("summarise my notifications")).toList())

        assertEquals(AgentStopReason.OFFLINE, outcome.stopReason)
        assertTrue(gateway.requests.isEmpty())
    }

    @Test
    fun `a call that has changed nothing twice is refused`() = runTest {
        /*
         * A whole request once went on tapping one tab: tap, read, tap, read,
         * twenty times, with the chat it was looking for listed on every screen
         * it read back. The model cannot tell that from the screen — every
         * attempt looks like the first — so the loop says it.
         */
        val tool = FakeTool(
            ToolSpec(
                name = "click_element",
                description = "Tap",
                parameters = listOf(ToolParameter("text", ParameterType.STRING, "label")),
            ),
            ToolResult.Success("Tapped"),
        )
        val decisions = MutableList<AgentDecision>(5) {
            AgentDecision.CallTools(
                listOf(ToolCall("$it", "click_element", buildJsonObject { put("text", "Чаты") })),
            )
        }
        decisions += AgentDecision.Respond("Готово.")
        val (loop, _) = loop(tools = listOf(tool), decisions = decisions)

        loop.handle(request("открой чат")).toList()

        // Twice, and then never again however often it is asked for.
        assertEquals(2, tool.calls.size)
    }

    @Test
    fun `reading the screen again is not a loop`() = runTest {
        // Every action is followed by a look, so read_screen with no arguments
        // comes round as often as there are steps. Refusing it would stop the
        // agent seeing what it just did.
        val tool = FakeTool(ToolSpec(name = "read_screen", description = "Read", readOnly = true))
        val decisions = MutableList<AgentDecision>(5) {
            AgentDecision.CallTools(listOf(ToolCall("$it", "read_screen", JsonObject(emptyMap()))))
        }
        decisions += AgentDecision.Respond("Вижу.")
        val (loop, _) = loop(tools = listOf(tool), decisions = decisions)

        loop.handle(request("что на экране")).toList()

        assertEquals(5, tool.calls.size)
    }

    @Test
    fun `stops at the step limit instead of looping forever`() = runTest {
        val tool = FakeTool(ToolSpec(name = "read_screen", description = "Read", readOnly = true))
        val decisions = MutableList<AgentDecision>(AgentLoop.DEFAULT_MAX_STEPS) {
            AgentDecision.CallTools(listOf(ToolCall("$it", "read_screen", JsonObject(emptyMap()))))
        }
        val (loop, _) = loop(listOf(tool), decisions)

        val outcome = outcomeOf(loop.handle(request("keep looking")).toList())

        assertEquals(AgentStopReason.STEP_LIMIT_REACHED, outcome.stopReason)
    }

    private val clickSpec = ToolSpec(
        name = "click_element",
        description = "Tap",
        parameters = listOf(ToolParameter("text", ParameterType.STRING, "label")),
        verification = VerificationPolicy.OBSERVE_SCREEN,
    )

    private val typeSpec = ToolSpec(
        name = "type_text",
        description = "Type",
        parameters = listOf(ToolParameter("text", ParameterType.STRING, "what")),
        verification = VerificationPolicy.OBSERVE_SCREEN,
    )

    private fun call(index: Int, name: String, argument: String? = null, key: String = "text") =
        ToolCall(
            id = index.toString(),
            name = name,
            arguments = if (argument == null) {
                JsonObject(emptyMap())
            } else {
                buildJsonObject { put(key, argument) }
            },
        )

    @Test
    fun `steps the model already knows run on one answer instead of one each`() = runTest {
        /*
         * The whole point of this change. "Открой телеграм, найди маму и напиши
         * ей" used to be ten or more answers from the model — open, look, tap
         * search, look, type, look — each one paying for the entire prompt
         * again, which is where ten cents a command came from. None of these
         * four steps needs to see a screen first, so they arrive together.
         */
        val order = mutableListOf<String>()
        val open = FakeTool(
            openAppSpec,
            ToolResult.Success(
                summary = "Opened Telegram",
                data = mapOf("package" to "org.telegram.messenger"),
                verified = false,
            ),
            order,
        )
        val click = FakeTool(clickSpec, ToolResult.Success("Tapped"), order)
        val type = FakeTool(typeSpec, ToolResult.Success("Typed"), order)
        val enter = FakeTool(
            ToolSpec(name = "press_enter", description = "Submit", verification = VerificationPolicy.OBSERVE_SCREEN),
            ToolResult.Success("Submitted"),
            order,
        )

        val (loop, gateway) = loop(
            tools = listOf(open, click, type, enter),
            decisions = mutableListOf(
                AgentDecision.CallTools(
                    listOf(
                        call(1, "open_app", "Telegram", key = "app_name"),
                        call(2, "click_element", "Поиск"),
                        call(3, "type_text", "мама"),
                        call(4, "press_enter"),
                    ),
                ),
                AgentDecision.Respond("Нашёл, пишу."),
            ),
            ui = VisibleUi("org.telegram.messenger", "Telegram"),
        )

        val outcome = outcomeOf(loop.handle(request("открой телеграм и напиши маме")).toList())

        assertEquals(AgentStopReason.COMPLETED, outcome.stopReason)
        assertEquals(listOf("open_app", "click_element", "type_text", "press_enter"), order)
        // Two calls to the provider for four steps, not five.
        assertEquals(2, gateway.requests.size)
        // And the model is told what each of them did.
        assertEquals(4, gateway.requests[1].toolResults.size)
    }

    @Test
    fun `a step that fails takes the rest of the answer with it`() = runTest {
        /*
         * A batch is planned for itself: type into the field the tap before it
         * opened. If the tap misses, carrying on types the user's message into
         * whatever happens to be in front — so the rest is abandoned, and the
         * model is told exactly where the plan stopped rather than left to work
         * it out from a screen that makes no sense.
         */
        val order = mutableListOf<String>()
        val click = FakeTool(
            clickSpec,
            ToolResult.Failure(ToolErrorCode.TARGET_NOT_FOUND, "no element says Поиск", recoverable = true),
            order,
        )
        val type = FakeTool(typeSpec, ToolResult.Success("Typed"), order)

        val (loop, gateway) = loop(
            tools = listOf(click, type),
            decisions = mutableListOf(
                AgentDecision.CallTools(
                    listOf(
                        call(1, "click_element", "Поиск"),
                        call(2, "type_text", "мама"),
                    ),
                ),
                AgentDecision.Respond("Не нашёл поиск."),
            ),
            ui = VisibleUi("org.telegram.messenger", "Telegram"),
        )

        loop.handle(request("найди маму")).toList()

        assertEquals(listOf("click_element"), order)
        assertTrue(type.calls.isEmpty())
        val skipped = gateway.requests[1].toolResults.last()
        assertEquals("type_text", skipped.toolName)
        assertFalse(skipped.ok)
        assertTrue(skipped.summary, skipped.summary.contains("not attempted"))
    }

    @Test
    fun `an answer longer than a plan can honestly be is cut off, not run blind`() = runTest {
        // Past a handful of steps the model is no longer describing what it
        // knows; it is guessing at screens nobody has looked at. The tail comes
        // back as "not attempted" so it can ask again with the real screen in
        // front of it.
        val order = mutableListOf<String>()
        val click = FakeTool(clickSpec, ToolResult.Success("Tapped"), order)
        val (loop, gateway) = loop(
            tools = listOf(click),
            decisions = mutableListOf(
                AgentDecision.CallTools(
                    List(AgentLoop.MAX_BATCH + 3) { call(it, "click_element", "row $it") },
                ),
                AgentDecision.Respond("Пока столько."),
            ),
            ui = VisibleUi("org.telegram.messenger", "Telegram"),
        )

        loop.handle(request("тапни всё подряд")).toList()

        assertEquals(AgentLoop.MAX_BATCH, order.size)
        val results = gateway.requests[1].toolResults
        assertEquals(AgentLoop.MAX_BATCH + 3, results.size)
        assertTrue(results.last().summary, results.last().summary.contains("not attempted"))
    }

    @Test
    fun `the middle of a batch is not waited on twice, the end of it is`() = runTest {
        /*
         * Every action used to be followed by a second of watching the screen
         * settle and a walk of the whole view tree — worth it when the model
         * decides again straight after, wasted when the next step is already
         * known. Inside a batch the next step is the better witness: typing
         * only succeeds if the tap opened the field, and if it did not, that
         * step fails and the whole screen comes back.
         *
         * A launch is the exception, and it is checked wherever it sits: the
         * step after it taps inside the app, so the app has to be in front
         * first.
         */
        val order = mutableListOf<String>()
        val click = FakeTool(clickSpec, ToolResult.Success("Tapped"), order)
        val ui = VisibleUi("org.telegram.messenger", "Telegram")

        val (loop, gateway) = loop(
            tools = listOf(click),
            decisions = mutableListOf(
                AgentDecision.CallTools(
                    listOf(
                        call(1, "click_element", "Чаты"),
                        call(2, "click_element", "Мама"),
                        call(3, "click_element", "Сообщение"),
                    ),
                ),
                AgentDecision.Respond("Открыл."),
            ),
            ui = ui,
        )

        loop.handle(request("открой чат с мамой")).toList()

        assertEquals(3, order.size)
        assertEquals(1, ui.settleWaits)

        val results = gateway.requests[1].toolResults
        // The last step carries the evidence the model reports from.
        assertEquals("the screen changed, now showing Telegram", results.last().data["screen"])
        // The ones before it are not hedged about: the step after each of them
        // found what it needed on the screen that step produced.
        assertTrue(results.all { it.verified })
        assertTrue(results.dropLast(1).none { it.data.containsKey("screen") })
    }

    @Test
    fun `a batch that stopped early sends the screen it actually ended on`() = runTest {
        /*
         * The screen the model plans from may be the one verification just
         * looked at, but only when that look came after the last step that ran.
         * A batch that opened an app and then failed a tap ends on the app's
         * screen, not on the snapshot taken when it launched — and planning
         * against a screen the phone has left behind is the failure this loop
         * keeps coming back to.
         */
        val open = FakeTool(
            openAppSpec,
            ToolResult.Success("Opened", mapOf("package" to "org.telegram.messenger"), verified = false),
        )
        val click = FakeTool(
            clickSpec,
            ToolResult.Failure(ToolErrorCode.TARGET_NOT_FOUND, "no such element", recoverable = true),
        )
        val ui = VisibleUi("org.telegram.messenger", "Telegram")
        val (loop, gateway) = loop(
            tools = listOf(open, click),
            decisions = mutableListOf(
                AgentDecision.CallTools(
                    listOf(
                        call(1, "open_app", "Telegram", key = "app_name"),
                        call(2, "click_element", "Поиск"),
                    ),
                ),
                AgentDecision.Respond("Открыл, но поиска не нашёл."),
            ),
            ui = ui,
            settings = sharingTheWholeScreen,
        )

        loop.handle(request("открой телеграм и найди поиск")).toList()

        val screen = requireNotNull(gateway.requests[1].screenContext)
        assertTrue(screen, screen.contains("Aziz"))
    }

    @Test
    fun `the screen is not offered as a tool when it is already attached`() = runTest {
        /*
         * Six read_screen calls in one command, against a screen sent with
         * every one of those same requests. The prompt has said not to since
         * build 99; a tool that is offered gets called. So it stops being
         * offered when there is nothing it could add — and take_screenshot,
         * which is six seconds and a picture sent to a vision model, stops
         * being offered in the middle of a task for the same reason.
         */
        val read = FakeTool(ToolSpec(name = "read_screen", description = "Read", readOnly = true))
        val shot = FakeTool(ToolSpec(name = "take_screenshot", description = "Look", readOnly = true))
        val click = FakeTool(clickSpec, ToolResult.Success("Tapped"))

        val (loop, gateway) = loop(
            tools = listOf(read, shot, click),
            decisions = mutableListOf(
                AgentDecision.CallTools(listOf(call(1, "click_element", "Чаты"))),
                AgentDecision.Respond("Готово."),
            ),
            ui = VisibleUi("org.telegram.messenger", "Telegram"),
        )

        loop.handle(request("открой чаты")).toList()

        val first = gateway.requests.first().availableTools.map { it.name }
        assertFalse(first.toString(), "read_screen" in first)
        // The first step is the one where the user has just asked something,
        // and "what is in this photo?" is a real question for a vision model.
        assertTrue(first.toString(), "take_screenshot" in first)

        val second = gateway.requests[1].availableTools.map { it.name }
        assertFalse(second.toString(), "read_screen" in second)
        assertFalse(second.toString(), "take_screenshot" in second)
        assertTrue(second.toString(), "click_element" in second)
    }

    @Test
    fun `when nothing can be read, reading is worth offering again`() = runTest {
        // The accessibility service is off or the window will not answer. Now
        // read_screen is the only thing that can say anything new, so it is
        // back on the list.
        val read = FakeTool(ToolSpec(name = "read_screen", description = "Read", readOnly = true))
        val (loop, gateway) = loop(
            tools = listOf(read),
            decisions = mutableListOf(AgentDecision.Respond("Экран не читается.")),
            ui = DisconnectedUi,
        )

        loop.handle(request("что на экране")).toList()

        val offered = gateway.requests.first().availableTools.map { it.name }
        assertTrue(offered.toString(), "read_screen" in offered)
    }

    @Test
    fun `an answer that carries its own closing line finishes the command in one call`() = runTest {
        /*
         * What the user asked for in the plainest terms: one request to the
         * provider for one command. The model writes the steps and the sentence
         * together — "Готово, открыл" alongside the launch — and when every step
         * works and the screen confirms it, there is nothing left to ask
         * anybody.
         */
        val open = FakeTool(
            openAppSpec,
            ToolResult.Success("Opened Telegram", mapOf("package" to "org.telegram.messenger"), verified = false),
        )
        val (loop, gateway) = loop(
            tools = listOf(open),
            decisions = mutableListOf(
                AgentDecision.CallTools(
                    calls = listOf(call(1, "open_app", "Telegram", key = "app_name")),
                    closingReply = "Готово, открыл Telegram.",
                ),
            ),
            ui = VisibleUi("org.telegram.messenger", "Telegram"),
        )

        val outcome = outcomeOf(loop.handle(request("открой телеграм")).toList())

        assertEquals(AgentStopReason.COMPLETED, outcome.stopReason)
        assertEquals(AssistantMessage.Model("Готово, открыл Telegram."), outcome.reply)
        // One call to the provider for the whole command.
        assertEquals(1, gateway.requests.size)
        assertEquals(1, open.calls.size)
    }

    @Test
    fun `a closing line is thrown away when a step fails`() = runTest {
        // The guard that makes the whole thing safe. A sentence saying the
        // message was sent, about a message that was never sent, is worse than
        // any number of round trips.
        val click = FakeTool(
            clickSpec,
            ToolResult.Failure(ToolErrorCode.TARGET_NOT_FOUND, "no element says Отправить", recoverable = true),
        )
        val (loop, gateway) = loop(
            tools = listOf(click),
            decisions = mutableListOf(
                AgentDecision.CallTools(
                    calls = listOf(call(1, "click_element", "Отправить")),
                    closingReply = "Готово, отправил.",
                ),
                AgentDecision.Respond("Не нашёл кнопку отправки."),
            ),
            ui = VisibleUi("org.telegram.messenger", "Telegram"),
        )

        val outcome = outcomeOf(loop.handle(request("отправь сообщение")).toList())

        assertEquals(AssistantMessage.Model("Не нашёл кнопку отправки."), outcome.reply)
        assertEquals(2, gateway.requests.size)
    }

    @Test
    fun `a closing line is thrown away when the screen will not confirm the last step`() = runTest {
        // The tool says it tapped; the screen says nothing moved. That is
        // exactly the case where the model must look rather than announce.
        val click = FakeTool(clickSpec, ToolResult.Success("Tapped"))
        val (loop, gateway) = loop(
            tools = listOf(click),
            decisions = mutableListOf(
                AgentDecision.CallTools(
                    calls = listOf(call(1, "click_element", "Отправить")),
                    closingReply = "Готово, отправил.",
                ),
                AgentDecision.Respond("Экран не изменился, проверь."),
            ),
            ui = StuckUi("org.telegram.messenger", "Telegram"),
        )

        val outcome = outcomeOf(loop.handle(request("отправь сообщение")).toList())

        assertEquals(AssistantMessage.Model("Экран не изменился, проверь."), outcome.reply)
        assertEquals(2, gateway.requests.size)
    }

    @Test
    fun `a step the model made conditional is skipped without asking anybody`() = runTest {
        /*
         * The whole point of conditions: "go back, unless we are already on the
         * chat list" is decided here, against the screen, for nothing — instead
         * of costing a call to the provider to look and decide. The steps after
         * it still run, because a skipped step is the plan working.
         */
        val order = mutableListOf<String>()
        val back = FakeTool(
            ToolSpec(name = "press_back", description = "Back", verification = VerificationPolicy.OBSERVE_SCREEN),
            ToolResult.Success("Went back"),
            order,
        )
        val click = FakeTool(clickSpec, ToolResult.Success("Tapped"), order)

        val (loop, gateway) = loop(
            tools = listOf(back, click),
            decisions = mutableListOf(
                AgentDecision.CallTools(
                    listOf(
                        ToolCall("1", "press_back", buildJsonObject { put("unless_screen_has", "Chats") }),
                        call(2, "click_element", "Aziz"),
                    ),
                ),
                AgentDecision.Respond("Открыл."),
            ),
            // The screen this fake shows has screenTitle "Chats".
            ui = VisibleUi("org.telegram.messenger", "Telegram"),
        )

        loop.handle(request("открой чат с Азизом")).toList()

        assertEquals(listOf("click_element"), order)
        assertTrue(back.calls.isEmpty())
        val skipped = gateway.requests[1].toolResults.first()
        assertEquals("press_back", skipped.toolName)
        assertTrue(skipped.ok)
        assertTrue(skipped.summary, skipped.summary.contains("not needed"))
    }

    @Test
    fun `a condition that holds lets the step run, without reaching the tool`() = runTest {
        val back = FakeTool(
            ToolSpec(name = "press_back", description = "Back", verification = VerificationPolicy.OBSERVE_SCREEN),
            ToolResult.Success("Went back"),
        )
        val (loop, _) = loop(
            tools = listOf(back),
            decisions = mutableListOf(
                AgentDecision.CallTools(
                    listOf(ToolCall("1", "press_back", buildJsonObject { put("when_screen_has", "Chats") })),
                ),
                AgentDecision.Respond("Вернулся."),
            ),
            ui = VisibleUi("org.telegram.messenger", "Telegram"),
        )

        loop.handle(request("вернись назад")).toList()

        assertEquals(1, back.calls.size)
        // The tool never sees the condition: it takes a target and acts.
        assertTrue(back.calls.single().toString(), back.calls.single().asMap().isEmpty())
    }

    @Test
    fun `a command the user saved runs without asking anybody`() = runTest {
        /*
         * The cheapest request there is: no model, no network, no tokens. The
         * gateway must not be touched at all — that is the entire feature.
         */
        val open = FakeTool(
            openAppSpec,
            ToolResult.Success("Opened Telegram", mapOf("package" to "org.telegram.messenger"), verified = false),
        )
        val type = FakeTool(typeSpec, ToolResult.Success("Typed"))
        val saved = Protocol(
            id = "1",
            name = "напиши маме",
            steps = listOf(
                ProtocolStep("open_app", mapOf("app_name" to "Telegram")),
                ProtocolStep("type_text", mapOf("text" to Protocol.SLOT)),
            ),
        )

        val (loop, gateway) = loop(
            tools = listOf(open, type),
            decisions = mutableListOf(),
            ui = VisibleUi("org.telegram.messenger", "Telegram"),
            protocols = listOf(saved),
        )

        val outcome = outcomeOf(loop.handle(request("напиши маме что опаздываю")).toList())

        assertEquals(AgentStopReason.COMPLETED, outcome.stopReason)
        assertTrue(gateway.requests.isEmpty())
        assertEquals(1, open.calls.size)
        // What the user said after the name is what got typed.
        assertEquals("что опаздываю", type.calls.single().string("text"))
    }

    @Test
    fun `a protocol that breaks on the screen is finished by thinking`() = runTest {
        val click = FakeTool(
            clickSpec,
            ToolResult.Failure(ToolErrorCode.TARGET_NOT_FOUND, "no element says Мама", recoverable = true),
        )
        val saved = Protocol(
            id = "1",
            name = "открой маму",
            steps = listOf(ProtocolStep("click_element", mapOf("text" to "Мама"))),
        )

        val (loop, gateway) = loop(
            tools = listOf(click),
            decisions = mutableListOf(AgentDecision.Respond("Открыл чат с мамой.")),
            ui = VisibleUi("org.telegram.messenger", "Telegram"),
            protocols = listOf(saved),
        )

        val outcome = outcomeOf(loop.handle(request("открой маму")).toList())

        // The words were enough to do the job; a guess about the screen being
        // wrong is not a reason to hand the user back their own sentence.
        assertEquals(AgentStopReason.COMPLETED, outcome.stopReason)
        assertEquals(1, gateway.requests.size)
        val handover = gateway.requests.single()
        assertEquals("открой маму", handover.userMessage)
        // The model starts from what went wrong, not from nothing.
        assertEquals("click_element", handover.toolResults.single().toolName)
        assertEquals("TARGET_NOT_FOUND", handover.toolResults.single().data["error"])
    }

    @Test
    fun `a protocol stopped by a permission says which one, without paying for a thought`() = runTest {
        val click = FakeTool(
            clickSpec,
            ToolResult.Failure(
                code = ToolErrorCode.MISSING_PERMISSION,
                message = "accessibility is off",
                recoverable = false,
                missingCapability = "ACCESSIBILITY",
            ),
        )
        val saved = Protocol(
            id = "1",
            name = "открой маму",
            steps = listOf(ProtocolStep("click_element", mapOf("text" to "Мама"))),
        )

        val (loop, gateway) = loop(
            tools = listOf(click),
            decisions = mutableListOf(),
            ui = VisibleUi("org.telegram.messenger", "Telegram"),
            protocols = listOf(saved),
        )

        val outcome = outcomeOf(loop.handle(request("открой маму")).toList())

        assertEquals(AgentStopReason.UNRECOVERABLE_FAILURE, outcome.stopReason)
        val reply = outcome.reply as AssistantMessage.Local
        assertEquals(LocalMessageId.PROTOCOL_STEP_FAILED, reply.id)
        // Which permission, so the sentence can say what to switch back on.
        assertEquals("MISSING_PERMISSION:ACCESSIBILITY", reply.arguments.last())
        // No amount of thinking grants a permission, so no request is made.
        assertTrue(gateway.requests.isEmpty())
    }

    @Test
    fun `a request that is not a saved command still goes to the model`() = runTest {
        val saved = Protocol(
            id = "1",
            name = "напиши маме",
            steps = listOf(ProtocolStep("open_app", mapOf("app_name" to "Telegram"))),
        )
        val (loop, gateway) = loop(
            tools = emptyList(),
            decisions = mutableListOf(AgentDecision.Respond("Погода хорошая.")),
            protocols = listOf(saved),
        )

        loop.handle(request("что там по погоде")).toList()

        assertEquals(1, gateway.requests.size)
    }

    private val sharingTheWholeScreen = AssistantSettings(
        privacy = PrivacySettings(minimiseDataSentToCloud = false),
    )

    private companion object {
        const val SELF_PACKAGE = "uz.jarvis.app"
    }
}
