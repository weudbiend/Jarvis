package uz.jarvis.core.tools

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.jarvis.domain.tool.ParameterType
import uz.jarvis.domain.tool.ToolParameter
import uz.jarvis.domain.tool.ToolSpec

class ToolValidatorTest {

    private val spec = ToolSpec(
        name = "set_volume",
        description = "Set media volume",
        parameters = listOf(
            ToolParameter("percent", ParameterType.INTEGER, "0-100", minimum = 0.0, maximum = 100.0),
            ToolParameter("stream", ParameterType.STRING, "stream", required = false, allowedValues = listOf("media", "ring")),
        ),
    )

    @Test
    fun `accepts valid arguments`() {
        val result = ToolValidator.validate(spec, buildJsonObject { put("percent", 40) })
        assertTrue(result is ValidationResult.Valid)
        assertEquals(40, (result as ValidationResult.Valid).arguments.int("percent"))
    }

    @Test
    fun `coerces quoted numbers models like to emit`() {
        val result = ToolValidator.validate(spec, buildJsonObject { put("percent", "40") })
        assertTrue(result is ValidationResult.Valid)
        assertEquals(40, (result as ValidationResult.Valid).arguments.int("percent"))
    }

    @Test
    fun `rejects out of range values`() {
        val result = ToolValidator.validate(spec, buildJsonObject { put("percent", 140) })
        assertTrue(result is ValidationResult.Invalid)
    }

    @Test
    fun `rejects missing required parameter`() {
        val result = ToolValidator.validate(spec, buildJsonObject { put("stream", "media") })
        assertTrue(result is ValidationResult.Invalid)
    }

    @Test
    fun `rejects unknown parameter`() {
        val result = ToolValidator.validate(
            spec,
            buildJsonObject {
                put("percent", 10)
                put("nonsense", true)
            },
        )
        assertTrue(result is ValidationResult.Invalid)
    }

    @Test
    fun `rejects value outside enum`() {
        val result = ToolValidator.validate(
            spec,
            buildJsonObject {
                put("percent", 10)
                put("stream", "alarm")
            },
        )
        assertTrue(result is ValidationResult.Invalid)
    }
}
