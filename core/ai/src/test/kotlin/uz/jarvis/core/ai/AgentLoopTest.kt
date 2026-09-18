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
import uz.jarvis.domain.assistant.PendingConfirmation
import uz.jarvis.domain.permission.DeviceCapability
import uz.jarvis.domain.settings.AssistantSettings
import uz.jarvis.domain.settings.ConfirmationLevel
import uz.jarvis.domain.tool.ParameterType
import uz.jarvis.domain.tool.Tool
import uz.jarvis.domain.tool.ToolArguments
import uz.jarvis.domain.tool.ToolCall
import uz.jarvis.domain.tool.ToolParameter
import uz.jarvis.domain.tool.ToolResult
import uz.jarvis.domain.tool.ToolSensitivity
import uz.jarvis.domain.tool.ToolSpec
import uz.jarvis.domain.tool.VerificationPolicy
import uz.jarvis.domain.ui.UiObserver
import uz.jarvis.domain.ui.UiSnapshot

class AgentLoopTest {

    private class FakeTool(
        override val spec: ToolSpec,
        private val result: ToolResult = ToolResult.Success("done"),
    ) : Tool {
        val calls = mutableListOf<ToolArguments>()
        override suspend fun execute(arguments: ToolArguments): ToolResult {
            calls += arguments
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
            uiObserver = DisconnectedUi,
            modelRouter = ModelRouter(),
            contextBuilder = AgentContextBuilder(
                memoryProvider = { emptyList() },
                shortTermProvider = { null },
            ),
            connectivity = { online },
            settingsProvider = { AssistantSettings() },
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

    private fun request(text: String) =
        AssistantRequest(text = text, channel = InputChannel.VOICE, conversationId = "c1")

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
    fun `stops at the step limit instead of looping forever`() = runTest {
        val tool = FakeTool(ToolSpec(name = "read_screen", description = "Read", readOnly = true))
        val decisions = MutableList<AgentDecision>(AgentLoop.DEFAULT_MAX_STEPS) {
            AgentDecision.CallTools(listOf(ToolCall("$it", "read_screen", JsonObject(emptyMap()))))
        }
        val (loop, _) = loop(listOf(tool), decisions)

        val outcome = outcomeOf(loop.handle(request("keep looking")).toList())

        assertEquals(AgentStopReason.STEP_LIMIT_REACHED, outcome.stopReason)
    }
}
