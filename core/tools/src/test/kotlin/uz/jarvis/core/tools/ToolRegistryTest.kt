package uz.jarvis.core.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.jarvis.domain.permission.DeviceCapability
import uz.jarvis.domain.tool.Tool
import uz.jarvis.domain.tool.ToolArguments
import uz.jarvis.domain.tool.ToolResult
import uz.jarvis.domain.tool.ToolSpec

class ToolRegistryTest {

    private fun tool(
        name: String,
        capabilities: Set<DeviceCapability> = emptySet(),
        offline: Boolean = true,
    ) = object : Tool {
        override val spec = ToolSpec(
            name = name,
            description = name,
            requiredCapabilities = capabilities,
            availableOffline = offline,
        )

        override suspend fun execute(arguments: ToolArguments): ToolResult = ToolResult.Success("ok")
    }

    @Test
    fun `hides tools whose permission is missing`() {
        val registry = ToolRegistry(
            listOf(
                tool("press_back"),
                tool("send_sms", setOf(DeviceCapability.SMS)),
            ),
        )

        val available = registry.availableSpecs(grantedCapabilities = emptySet()).map { it.name }

        // Advertising a tool that cannot run only teaches the model to fail.
        assertEquals(listOf("press_back"), available)
    }

    @Test
    fun `hides cloud tools when offline`() {
        val registry = ToolRegistry(
            listOf(
                tool("press_back"),
                tool("web_search", offline = false),
            ),
        )

        val offline = registry.availableSpecs(grantedCapabilities = emptySet(), online = false).map { it.name }
        val online = registry.availableSpecs(grantedCapabilities = emptySet(), online = true).map { it.name }

        assertEquals(listOf("press_back"), offline)
        assertTrue(online.contains("web_search"))
    }

    @Test
    fun `reports exactly which capability is missing`() {
        val registry = ToolRegistry(listOf(tool("send_sms", setOf(DeviceCapability.SMS, DeviceCapability.CONTACTS))))
        val spec = registry["send_sms"]!!.spec

        val missing = registry.missingCapabilities(spec, granted = setOf(DeviceCapability.CONTACTS))

        assertEquals(setOf(DeviceCapability.SMS), missing)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `refuses two tools with the same name`() {
        ToolRegistry(listOf(tool("open_app"), tool("open_app")))
    }
}
