package uz.jarvis.core.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class VoskResultTest {

    @Test
    fun `a finished utterance gives its words`() {
        assertEquals("джарвис", VoskResult.text("""{"text" : "джарвис"}"""))
    }

    @Test
    fun `a partial result gives what has been said so far`() {
        // The wake word is matched on this, so it is what makes the phone answer
        // while the name is still being said rather than after it.
        assertEquals("джа", VoskResult.partial("""{"partial" : "джа"}"""))
    }

    @Test
    fun `silence reads as nothing rather than as a word`() {
        assertEquals("", VoskResult.text("""{"text" : ""}"""))
        assertEquals("", VoskResult.partial("""{"partial" : ""}"""))
    }

    @Test
    fun `the wanted field is found among others`() {
        val json = """{"result" : [{"conf" : 1.0, "word" : "джарвис"}], "text" : "джарвис"}"""

        assertEquals("джарвис", VoskResult.text(json))
    }

    @Test
    fun `a field that is not there reads as nothing`() {
        assertEquals("", VoskResult.text("""{"partial" : "джа"}"""))
        assertEquals("", VoskResult.partial("""{"text" : "джарвис"}"""))
    }

    @Test
    fun `an escape inside a word does not end it early`() {
        assertEquals("""a"b""", VoskResult.text("""{"text" : "a\"b"}"""))
    }

    @Test
    fun `an unterminated value reads as nothing rather than as the rest of the file`() {
        assertEquals("", VoskResult.text("""{"text" : "джарвис"""))
    }

    @Test
    fun `nonsense reads as nothing`() {
        assertEquals("", VoskResult.text(""))
        assertEquals("", VoskResult.text("not json at all"))
        assertEquals("", VoskResult.text("""{"text"}"""))
    }
}
