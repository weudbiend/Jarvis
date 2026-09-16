package uz.jarvis.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RedactorTest {

    @Test
    fun `removes tokens keys and card numbers`() {
        val redacted = Redactor.redact(
            "Authorization: Bearer abc123def456ghi789 key sk-abcdefghijklmnopqrstuvwxyz card 4111 1111 1111 1111",
        )
        assertFalse(redacted.contains("abc123def456ghi789"))
        assertFalse(redacted.contains("sk-abcdefghijklmnopqrstuvwxyz"))
        assertFalse(redacted.contains("4111 1111 1111 1111"))
    }

    @Test
    fun `removes one time codes in every launch language`() {
        assertFalse(Redactor.redact("your code is 483921").contains("483921"))
        assertFalse(Redactor.redact("ваш код 483921").contains("483921"))
        assertFalse(Redactor.redact("tasdiqlash kod 483921").contains("483921"))
    }

    @Test
    fun `masks sensitive tool arguments by key`() {
        val redacted = Redactor.redactArguments(mapOf("pin" to "4821", "message" to "on my way"))
        assertEquals("[redacted]", redacted["pin"])
        assertEquals("on my way", redacted["message"])
    }
}
