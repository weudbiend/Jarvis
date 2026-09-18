package uz.jarvis.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Matching has to work across scripts, because the speech recogniser answers in
 * Cyrillic while wake words and app labels are written in Latin.
 */
class TextTransliterationTest {

    @Test
    fun `the wake word is recognised when it is heard in Russian`() {
        // What Google's recogniser returns for a Russian speaker saying "Jarvis".
        assertTrue(Text.similarity("джарвис", "jarvis") >= 0.82)
        assertTrue(Text.similarity("жарвис", "jarvis") >= 0.82)
        assertTrue(Text.similarity("Джарвис", "jarvis") >= 0.82)
    }

    @Test
    fun `an app asked for in Russian matches its Latin label`() {
        assertTrue(Text.similarity("телеграм", "Telegram") >= 0.7)
        assertTrue(Text.similarity("ютуб", "YouTube") >= 0.7)
    }

    @Test
    fun `Uzbek Cyrillic letters are carried across`() {
        assertEquals("qongiroq", Text.transliterate("қўнғироқ"))
    }

    @Test
    fun `Latin text is left exactly as it was`() {
        assertEquals("telegram", Text.transliterate("telegram"))
        assertEquals(1.0, Text.similarity("Telegram", "telegram"), 0.001)
    }

    @Test
    fun `unrelated words still do not match`() {
        assertTrue(Text.similarity("калькулятор", "jarvis") < 0.5)
    }
}
