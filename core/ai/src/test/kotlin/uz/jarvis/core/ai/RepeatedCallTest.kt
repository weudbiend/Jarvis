package uz.jarvis.core.ai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import uz.jarvis.domain.tool.ToolCall

/**
 * The counting behind the loop guard, without the loop.
 *
 * [AgentLoop] refuses a call it has already made twice. The rule is worth a
 * test of its own because the failure it prevents is expensive and silent: a
 * request once spent its entire budget tapping the same tab twenty times.
 */
class RepeatedCallTest {

    private fun call(name: String, vararg arguments: Pair<String, String>) = ToolCall(
        id = "c",
        name = name,
        arguments = JsonObject(arguments.associate { it.first to JsonPrimitive(it.second) }),
    )

    private fun signature(call: ToolCall) = "${call.name}(${call.arguments})"

    @Test
    fun `the same call twice is the same signature`() {
        assertEquals(
            signature(call("click_element", "text" to "Чаты")),
            signature(call("click_element", "text" to "Чаты")),
        )
    }

    @Test
    fun `a different argument is a different call`() {
        // Tapping two different rows is progress, however similar it looks.
        assertEquals(
            false,
            signature(call("click_element", "text" to "Чаты")) ==
                signature(call("click_element", "text" to "Каналы")),
        )
    }

    @Test
    fun `a different tool is a different call`() {
        assertEquals(
            false,
            signature(call("click_element", "text" to "Чаты")) ==
                signature(call("find_element", "text" to "Чаты")),
        )
    }
}
