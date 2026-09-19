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
    fun `carrying out a plan uses the cheap model`() {
        // Deciding what to do is the hard step; "here is the screen, take the
        // next step" is not, and a ten-step request made of ten expensive calls
        // is most of what this costs to run.
        val tier = router.route(userMessage = null, handledLocally = false, involvesScreenshot = false, stepIndex = 3)
        assertEquals(ModelTier.FAST, tier)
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
