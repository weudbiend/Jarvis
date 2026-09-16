package uz.jarvis.core.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortTermMemoryTest {

    @Test
    fun `keeps only the most recent turns`() {
        val memory = ShortTermMemory(maxTurns = 4)
        repeat(10) { index -> memory.recordUserTurn("c1", "message $index") }

        val context = memory.context("c1")!!

        assertEquals(4, context.recentTurns.size)
        assertTrue(context.recentTurns.last().contains("message 9"))
    }

    @Test
    fun `remembers which app the conversation is about`() {
        val memory = ShortTermMemory()
        memory.recordUserTurn("c1", "open telegram")
        memory.setActiveApp("c1", "Telegram")

        // "Find Aziz" only makes sense with this context (README §28).
        val prompt = memory.context("c1")!!.toPromptText()

        assertTrue(prompt.contains("active_app=Telegram"))
        assertTrue(prompt.contains("open telegram"))
    }

    @Test
    fun `conversations do not leak into each other`() {
        val memory = ShortTermMemory()
        memory.recordUserTurn("c1", "first")
        memory.recordUserTurn("c2", "second")

        assertEquals(listOf("user: first"), memory.context("c1")!!.recentTurns)
        assertEquals(listOf("user: second"), memory.context("c2")!!.recentTurns)
    }

    @Test
    fun `clearing removes everything about that conversation`() {
        val memory = ShortTermMemory()
        memory.recordUserTurn("c1", "something private")
        memory.setActiveApp("c1", "Telegram")

        memory.clear("c1")

        assertNull(memory.context("c1"))
    }
}
