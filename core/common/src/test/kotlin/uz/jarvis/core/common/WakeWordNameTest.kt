package uz.jarvis.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WakeWordNameTest {

    @Test
    fun `its own name works even when the setting says something else`() {
        // The phone that produced this test had "астра" in the wake-word field.
        // Saying "Джарвис" did nothing at all, and the log read as a microphone
        // fault rather than as a setting.
        assertNotNull(WakeWordMatch.find("джарвис", wakeWord = "астра"))
        assertNotNull(WakeWordMatch.find("jarvis open telegram", wakeWord = "астра"))
    }

    @Test
    fun `a custom wake word still works`() {
        assertNotNull(WakeWordMatch.find("астра открой телеграм", wakeWord = "астра"))
    }

    @Test
    fun `the command after the name is still carried`() {
        val found = WakeWordMatch.find("джарвис открой телеграм", wakeWord = "астра")

        assertEquals("открой телеграм", found?.command)
    }

    @Test
    fun `adding a name does not make everything a wake word`() {
        assertNull(WakeWordMatch.find("привет как дела", wakeWord = "астра"))
        assertNull(WakeWordMatch.find("сколько сейчас времени", wakeWord = "астра"))
    }

    @Test
    fun `a blank setting leaves the name working`() {
        assertNotNull(WakeWordMatch.find("джарвис", wakeWord = ""))
    }
}
