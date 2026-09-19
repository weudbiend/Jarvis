package uz.jarvis.core.ai

import org.junit.Assert.assertEquals
import org.junit.Test
import uz.jarvis.domain.assistant.ModelTier

class ModelRouterTest {

    private val router = ModelRouter()

    @Test
    fun `a locally handled command costs nothing`() {
        val tier = router.route(
            userMessage = "go back",
            handledLocally = true,
            involvesScreenshot = false,
            stepIndex = 0,
        )
        assertEquals(ModelTier.LOCAL, tier)
    }

    @Test
    fun `a short command gets the model that can understand it`() {
        // This is the case the old length rule got wrong: two words, and the
        // whole turn depends on reading them correctly.
        val tier = router.route("открой телеграм", handledLocally = false, involvesScreenshot = false, stepIndex = 0)
        assertEquals(ModelTier.REASONING, tier)
    }

    @Test
    fun `a bare app name is a command, not small talk`() {
        val tier = router.route("телеграм", handledLocally = false, involvesScreenshot = false, stepIndex = 0)
        assertEquals(ModelTier.REASONING, tier)
    }

    @Test
    fun `a multi-clause request uses the reasoning model`() {
        val tier = router.route(
            userMessage = "open Telegram, find Aziz and then tell me what he said",
            handledLocally = false,
            involvesScreenshot = false,
            stepIndex = 0,
        )
        assertEquals(ModelTier.REASONING, tier)
    }

    @Test
    fun `greetings use the cheap model`() {
        for (greeting in listOf("привет", "Привет!", "hello", "salom", "джарвис, привет")) {
            assertEquals(greeting, ModelTier.FAST, router.route(greeting, false, false, 0))
        }
    }

    @Test
    fun `a misheard utterance is worth the better model`() {
        // The recogniser offering several readings means someone has to choose
        // between them, and that choice decides what the whole turn does.
        val tier = router.route(
            userMessage = "accreditation",
            handledLocally = false,
            involvesScreenshot = false,
            stepIndex = 0,
            transcriptAmbiguous = true,
        )
        assertEquals(ModelTier.REASONING, tier)
    }

    @Test
    fun `an image forces the vision model`() {
        val tier = router.route("what is this", handledLocally = false, involvesScreenshot = true, stepIndex = 2)
        assertEquals(ModelTier.VISION, tier)
    }

    @Test
    fun `carrying out a plan still gets the model that can think`() {
        /*
         * This test asserted the opposite, on the theory that execution is
         * mechanical. It is not: "the app opened on the wrong chat, so go back
         * first" happens between two steps, not while planning, and the cheap
         * model does what it was told instead — which is the whole of "he
         * behaves like a script". It is affordable because the steps of a
         * request now arrive in batches: two or three calls rather than twelve.
         */
        val tier = router.route(userMessage = null, handledLocally = false, involvesScreenshot = false, stepIndex = 3)
        assertEquals(ModelTier.REASONING, tier)
    }

    @Test
    fun `a turn that has gone wrong gets judgement back`() {
        val tier = router.route(
            userMessage = null,
            handledLocally = false,
            involvesScreenshot = false,
            stepIndex = 3,
            recovering = true,
        )
        assertEquals(ModelTier.REASONING, tier)
    }

    @Test
    fun `the first step is never the cheap one`() {
        // Whatever else changes, understanding the request is worth paying for:
        // a command read wrongly costs another whole turn.
        val tier = router.route("открой телеграм и напиши маме", handledLocally = false, involvesScreenshot = false, stepIndex = 0)
        assertEquals(ModelTier.REASONING, tier)
    }
}
