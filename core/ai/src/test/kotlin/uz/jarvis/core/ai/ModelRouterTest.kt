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
    fun `a short command uses the cheap model`() {
        val tier = router.route("open telegram", handledLocally = false, involvesScreenshot = false, stepIndex = 0)
        assertEquals(ModelTier.FAST, tier)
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
    fun `an image forces the vision model`() {
        val tier = router.route("what is this", handledLocally = false, involvesScreenshot = true, stepIndex = 2)
        assertEquals(ModelTier.VISION, tier)
    }

    @Test
    fun `later steps keep the reasoning model`() {
        val tier = router.route(userMessage = null, handledLocally = false, involvesScreenshot = false, stepIndex = 3)
        assertEquals(ModelTier.REASONING, tier)
    }
}
