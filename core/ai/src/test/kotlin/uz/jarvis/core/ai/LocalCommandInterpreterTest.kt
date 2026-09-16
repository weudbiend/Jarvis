package uz.jarvis.core.ai

import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalCommandInterpreterTest {

    private val interpreter = LocalCommandInterpreter { "test-id" }

    @Test
    fun `handles navigation without the cloud`() {
        assertEquals("press_back", interpreter.interpret("Jarvis, go back")?.call?.name)
        assertEquals("press_home", interpreter.interpret("домой")?.call?.name)
        assertEquals("press_back", interpreter.interpret("orqaga")?.call?.name)
    }

    @Test
    fun `extracts the app name`() {
        val command = interpreter.interpret("Jarvis, open Telegram")
        assertEquals("open_app", command?.call?.name)
        assertEquals("telegram", command?.call?.arguments?.get("app_name")?.jsonPrimitive?.content)
    }

    @Test
    fun `reads a volume percentage`() {
        val command = interpreter.interpret("set the volume to 40 percent")
        assertEquals("set_volume", command?.call?.name)
        assertEquals("40", command?.call?.arguments?.get("percent")?.jsonPrimitive?.content)
    }

    @Test
    fun `leaves anything interesting to the model`() {
        assertNull(interpreter.interpret("what did Aziz say in Telegram this morning?"))
        assertNull(interpreter.interpret("open"))
    }
}
