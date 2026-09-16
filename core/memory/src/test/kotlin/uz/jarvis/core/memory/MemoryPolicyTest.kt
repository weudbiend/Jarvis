package uz.jarvis.core.memory

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryPolicyTest {

    @Test
    fun `stores ordinary preferences`() {
        assertTrue(MemoryPolicy.isStorable("Speaks Uzbek at home, Russian at work"))
    }

    @Test
    fun `refuses credentials in every launch language`() {
        assertFalse(MemoryPolicy.isStorable("пароль от банка 1234"))
        assertFalse(MemoryPolicy.isStorable("kartaning pin kodi"))
    }

    @Test
    fun `refuses credentials`() {
        assertFalse(MemoryPolicy.isStorable("my card pin is 4821"))
        assertFalse(MemoryPolicy.isStorable("password: hunter2"))
        assertFalse(MemoryPolicy.isStorable("card 4111 1111 1111 1111"))
        assertNotNull(MemoryPolicy.rejectionReason("my pin is 1234"))
    }
}
