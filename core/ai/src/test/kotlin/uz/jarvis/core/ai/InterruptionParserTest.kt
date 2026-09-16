package uz.jarvis.core.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InterruptionParserTest {

    @Test
    fun `recognises stop in every launch language`() {
        listOf("stop", "Stop!", "хватит", "стоп", "to'xta", "bas", "Jarvis, stop")
            .forEach { command -> assertTrue(command, InterruptionParser.isStopCommand(command)) }
    }

    @Test
    fun `does not swallow real requests that merely contain stop`() {
        listOf("stop the timer at five", "остановись на третьей странице", "")
            .forEach { command -> assertFalse(command, InterruptionParser.isStopCommand(command)) }
    }
}
