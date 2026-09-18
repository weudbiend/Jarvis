package uz.jarvis.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WakeWordMatchTest {

    @Test
    fun `carries the command said in the same breath`() {
        val match = requireNotNull(WakeWordMatch.find("джарвис открой телеграм", "jarvis"))

        assertEquals("открой телеграм", match.command)
    }

    @Test
    fun `the wake word alone leaves no command`() {
        val match = requireNotNull(WakeWordMatch.find("джарвис", "jarvis"))

        assertEquals("", match.command)
    }

    @Test
    fun `matches what a recogniser actually hears`() {
        // The same word as a recogniser writes it: either script, either case,
        // and the near misses it produces.
        for (heard in listOf("jarvis", "Джарвис", "жарвис", "дарвис", "Jarviss")) {
            assertNotNull(heard, WakeWordMatch.find("$heard включи фонарик", "jarvis"))
        }
    }

    @Test
    fun `does not fire on ordinary words`() {
        // The threshold is set from these: "сервис" scores 0.67 against
        // "jarvis" once both are transliterated, which is close enough that
        // lowering the bar to catch more mishearings would have JARVIS
        // answering whenever someone says "service".
        for (word in listOf("сервис", "привет", "спасибо", "марина", "сервер", "алиса")) {
            assertNull(word, WakeWordMatch.find("$word не работает", "jarvis"))
        }
    }

    @Test
    fun `a changed wake word adds a name rather than taking one away`() {
        // This test used to assert the opposite, and the opposite cost a week.
        // A phone came back with "астра" in the wake-word field — typed in once
        // and forgotten — and from then on saying "Джарвис" to it did nothing
        // at all, which reads as a broken microphone rather than as a setting
        // nobody remembers changing. An assistant that will not answer to its
        // own name is broken in a way nobody thinks to look for.
        assertNotNull(WakeWordMatch.find("алиса сколько времени", "алиса"))
        assertNotNull(WakeWordMatch.find("джарвис сколько времени", "алиса"))
    }

    @Test
    fun `ignores the wake word deep inside a sentence`() {
        // Talking about JARVIS is not talking to it.
        assertNull(WakeWordMatch.find("я вчера рассказывал другу про джарвис", "jarvis"))
    }

    @Test
    fun `a second word still wakes it`() {
        // "Эй, джарвис" and "окей джарвис" are how people actually open.
        assertEquals("включи свет", requireNotNull(WakeWordMatch.find("эй джарвис включи свет", "jarvis")).command)
    }

    @Test
    fun `the third word does not`() {
        // By then it is a sentence about JARVIS, not one addressed to it.
        assertNull(WakeWordMatch.find("а что там джарвис умеет", "jarvis"))
    }

    @Test
    fun `an empty transcript is not a match`() {
        assertNull(WakeWordMatch.find("   ", "jarvis"))
    }
}
