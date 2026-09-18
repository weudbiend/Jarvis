package uz.jarvis.core.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class WakeWordModelTest {

    @Test
    fun `russian is heard by the russian model`() {
        assertEquals(WakeWordModel.RUSSIAN, WakeWordModel.forLanguage("ru-RU"))
    }

    @Test
    fun `english is heard by the english model`() {
        assertEquals(WakeWordModel.ENGLISH, WakeWordModel.forLanguage("en-US"))
        assertEquals(WakeWordModel.ENGLISH, WakeWordModel.forLanguage("en"))
    }

    @Test
    fun `uzbek listens with the russian model`() {
        // "Джарвис" is a Russian-sounding name whoever says it, and Russian
        // phonetics is what hears it. The request that follows goes to a
        // recogniser that does know Uzbek.
        assertEquals(WakeWordModel.RUSSIAN, WakeWordModel.forLanguage("uz-UZ"))
    }

    @Test
    fun `a language nobody planned for still gets a model`() {
        assertEquals(WakeWordModel.RUSSIAN, WakeWordModel.forLanguage(""))
        assertEquals(WakeWordModel.RUSSIAN, WakeWordModel.forLanguage("de-DE"))
    }

    @Test
    fun `the archive is asked for by name`() {
        assertEquals(
            "https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip",
            WakeWordModel.RUSSIAN.archiveUrl,
        )
    }
}
