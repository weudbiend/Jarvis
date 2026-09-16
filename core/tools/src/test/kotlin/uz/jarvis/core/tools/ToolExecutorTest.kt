package uz.jarvis.core.tools

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.jarvis.domain.permission.DeviceCapability
import uz.jarvis.domain.settings.ConfirmationLevel
import uz.jarvis.domain.tool.ParameterType
import uz.jarvis.domain.tool.Tool
import uz.jarvis.domain.tool.ToolArguments
import uz.jarvis.domain.tool.ToolCall
import uz.jarvis.domain.tool.ToolErrorCode
import uz.jarvis.domain.tool.ToolParameter
import uz.jarvis.domain.tool.ToolResult
import uz.jarvis.domain.tool.ToolSensitivity
import uz.jarvis.domain.tool.ToolSpec

class ToolExecutorTest {

    private class RecordingTool(
        override val spec: ToolSpec,
        private val result: ToolResult = ToolResult.Success("done"),
    ) : Tool {
        var executions = 0
        override suspend fun execute(arguments: ToolArguments): ToolResult {
            executions++
            return result
        }
    }

    private val smsSpec = ToolSpec(
        name = "send_sms",
        description = "Send an SMS",
        parameters = listOf(
            ToolParameter("contact", ParameterType.STRING, "who"),
            ToolParameter("message", ParameterType.STRING, "what"),
        ),
        requiredCapabilities = setOf(DeviceCapability.SMS, DeviceCapability.CONTACTS),
        sensitivity = ToolSensitivity.ELEVATED,
    )

    private fun executor(
        tool: Tool,
        granted: Set<DeviceCapability>,
        level: ConfirmationLevel = ConfirmationLevel.ELEVATED_AND_ABOVE,
    ) = ToolExecutor(
        registry = ToolRegistry(listOf(tool)),
        capabilityGate = { granted },
        confirmationPolicy = ConfirmationPolicy { level },
    )

    private fun smsCall() = ToolCall(
        id = "1",
        name = "send_sms",
        arguments = buildJsonObject {
            put("contact", "Ali")
            put("message", "On my way")
        },
    )

    @Test
    fun `refuses to run without the required capability`() = runTest {
        val tool = RecordingTool(smsSpec)
        val record = executor(tool, granted = setOf(DeviceCapability.CONTACTS)).execute(smsCall())

        val failure = record.result as ToolResult.Failure
        assertEquals(ToolErrorCode.MISSING_PERMISSION, failure.code)
        assertEquals(0, tool.executions)
    }

    @Test
    fun `asks for confirmation before an elevated action`() = runTest {
        val tool = RecordingTool(smsSpec)
        val record = executor(tool, setOf(DeviceCapability.SMS, DeviceCapability.CONTACTS))
            .execute(smsCall())

        assertTrue(record.result is ToolResult.NeedsConfirmation)
        assertEquals(0, tool.executions)
    }

    @Test
    fun `runs once the user has confirmed`() = runTest {
        val tool = RecordingTool(smsSpec)
        val record = executor(tool, setOf(DeviceCapability.SMS, DeviceCapability.CONTACTS))
            .execute(smsCall(), confirmed = true)

        assertTrue(record.result is ToolResult.Success)
        assertEquals(1, tool.executions)
    }

    @Test
    fun `redacts sensitive arguments in the audit record`() = runTest {
        val spec = smsSpec.copy(
            name = "unlock",
            parameters = listOf(ToolParameter("pin", ParameterType.STRING, "pin")),
            requiredCapabilities = emptySet(),
            sensitivity = ToolSensitivity.ROUTINE,
        )
        val tool = RecordingTool(spec)
        val record = executor(tool, emptySet()).execute(
            ToolCall("2", "unlock", buildJsonObject { put("pin", "4821") }),
        )

        assertEquals("[redacted]", record.redactedArguments["pin"])
    }

    @Test
    fun `turns a thrown exception into a failure instead of crashing`() = runTest {
        val spec = ToolSpec(name = "boom", description = "throws")
        val tool = object : Tool {
            override val spec = spec
            override suspend fun execute(arguments: ToolArguments): ToolResult =
                throw IllegalStateException("kaboom")
        }
        val record = executor(tool, emptySet()).execute(ToolCall("3", "boom", JsonObject(emptyMap())))

        val failure = record.result as ToolResult.Failure
        assertEquals(ToolErrorCode.INTERNAL_ERROR, failure.code)
    }

    @Test
    fun `unknown tools fail unrecoverably`() = runTest {
        val record = executor(RecordingTool(smsSpec), emptySet())
            .execute(ToolCall("4", "does_not_exist", JsonObject(emptyMap())))

        val failure = record.result as ToolResult.Failure
        assertEquals(false, failure.recoverable)
    }
}
