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

    @Test
    fun `a name inside a spoken label is the name`() {
        /*
         * Straight from a phone. Accessibility labels are written to be read
         * aloud, so one row of a chat list arrives as a whole sentence — and
         * asking to tap the chat by its name was answered with "nothing on
         * screen clearly matches" while the row sat there saying it. Edit
         * distance scored that pair at about 0.2 because the label is long,
         * which is not evidence of anything.
         */
        val row = "Группа. Pablo. Без уведомлений. Получено в 15:49. Искать"
        assertTrue(Text.similarity(row, "Pablo") >= 0.8)

        val chat = "Мама, 5 новых сообщений"
        assertTrue(Text.similarity(chat, "Мама") >= 0.8)
    }

    @Test
    fun `every word somewhere is a match, in any order`() {
        assertTrue(Text.similarity("Karimov Aziz, 3 new messages", "Aziz Karimov") >= 0.75)
    }

    @Test
    fun `two letters inside a sentence are not a match`() {
        // "a" is inside nearly every label on a screen. A query that short has
        // to earn its match the ordinary way, or everything matches everything.
        assertTrue(Text.similarity("Группа. Pablo. Без уведомлений", "об") < 0.5)
    }
}
