package uz.jarvis.core.ai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StepGuardTest {

    private val chatList = "app=Telegram screen=\"Чаты\" elements=12\ne1 button \"Мама\"\ne2 button \"Поиск\""
    private val insideAChat = "app=Telegram screen=\"Азиз\" elements=9\ne1 input \"Сообщение\""

    @Test
    fun `a step meant for the wrong screen does not run`() {
        /*
         * The case the user kept hitting: Telegram opens inside yesterday's
         * chat, and the plan has to start by going back. Deciding that needed
         * its own call to the provider — act, look, decide — and now it is
         * written into the plan and costs one look at the view tree.
         */
        val goBack = StepGuard.from(buildJsonObject { put("unless_screen_has", "Чаты") })!!

        assertFalse(goBack.allows(chatList))
        assertTrue(goBack.allows(insideAChat))
    }

    @Test
    fun `a step can also wait for the screen it needs`() {
        val onlyOnTheList = StepGuard.from(buildJsonObject { put("when_screen_has", "Чаты") })!!

        assertTrue(onlyOnTheList.allows(chatList))
        assertFalse(onlyOnTheList.allows(insideAChat))
    }

    @Test
    fun `matching forgives case and punctuation`() {
        // The model is quoting a screen it saw a step ago, from memory.
        val guard = StepGuard.from(buildJsonObject { put("when_screen_has", "чаты!") })!!
        assertTrue(guard.allows(chatList))
    }

    @Test
    fun `an unreadable screen lets the step run`() {
        // The safe way round: a step the model asked for happens unless the
        // screen actively says it is unnecessary. Refusing to act because
        // nothing can be read is how a request stalls with nothing done.
        val guard = StepGuard.from(buildJsonObject { put("unless_screen_has", "Чаты") })!!
        assertTrue(guard.allows(""))
    }

    @Test
    fun `a call with no condition is left exactly as it was`() {
        val plain = buildJsonObject { put("text", "Мама") }
        assertNull(StepGuard.from(plain))
        assertEquals(plain, StepGuard.strip(plain))
    }

    @Test
    fun `the condition never reaches the tool`() {
        // Tools take a target and act; handing one an argument it has never
        // heard of turns a valid plan into "invalid arguments".
        val arguments = buildJsonObject {
            put("text", "Мама")
            put("unless_screen_has", "Чаты")
            put("when_screen_has", "Telegram")
        }

        val stripped: JsonObject = StepGuard.strip(arguments)

        assertEquals(1, stripped.size)
        assertEquals(buildJsonObject { put("text", "Мама") }, stripped)
    }
}
