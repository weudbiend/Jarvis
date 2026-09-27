package uz.jarvis.core.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import uz.jarvis.domain.automation.Protocol
import uz.jarvis.domain.automation.ProtocolStep

class ProtocolMatcherTest {

    private val matcher = ProtocolMatcher()

    private fun protocol(name: String) = Protocol(
        id = name,
        name = name,
        steps = listOf(ProtocolStep("open_app", mapOf("app_name" to "Telegram"))),
    )

    private val saved = listOf(
        protocol("напиши маме"),
        protocol("напиши маме срочно"),
        protocol("утро"),
    )

    @Test
    fun `the name on its own runs it`() {
        val match = matcher.match("утро", saved)
        assertEquals("утро", match?.protocol?.name)
        assertEquals("", match?.spokenText)
    }

    @Test
    fun `what comes after the name is what the protocol types`() {
        val match = matcher.match("напиши маме что опаздываю", saved)
        assertEquals("напиши маме", match?.protocol?.name)
        assertEquals("что опаздываю", match?.spokenText)
    }

    @Test
    fun `the longer name wins when both fit`() {
        // Somebody who made both meant the more specific one.
        assertEquals("напиши маме срочно", matcher.match("напиши маме срочно", saved)?.protocol?.name)
    }

    @Test
    fun `a misheard ending still matches`() {
        // Speech recognition loses endings: "маму" for "маме". The comparison
        // is over the whole name, so this forgiveness cannot let a different
        // sentence through.
        assertEquals("напиши маме", matcher.match("напиши маму привет", saved)?.protocol?.name)
    }

    @Test
    fun `a sentence that merely mentions the name is not a command`() {
        /*
         * The rule that makes this safe to run without a model. "Напомни мне
         * запустить «напиши маме»" is a request for a reminder; sending the
         * message instead is the kind of surprise that ends trust in the whole
         * feature.
         */
        assertNull(matcher.match("напомни мне запустить напиши маме", saved))
        assertNull(matcher.match("а что если написать маме", saved))
    }

    @Test
    fun `nothing saved means nothing matched`() {
        assertNull(matcher.match("напиши маме привет", emptyList()))
        assertNull(matcher.match("", saved))
    }
}
