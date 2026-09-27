package uz.jarvis.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class CrashLogTest {

    private fun freshRecorder() {
        CrashLog.install(Files.createTempDirectory("crashlog").toFile()) { "12:00:00" }
    }

    @Test
    fun `notes are kept in order, and the oldest are the ones dropped`() {
        freshRecorder()
        repeat(60) { CrashLog.note("line $it") }

        val life = CrashLog.life()
        assertEquals(40, life.size)
        // What happened just before the phone stopped working is the part
        // worth keeping.
        assertTrue(life.first().endsWith("line 20"))
        assertTrue(life.last().endsWith("line 59"))
        assertTrue(life.last().startsWith("12:00:00"))
    }

    @Test
    fun `a phone that has not crashed says so rather than inventing one`() {
        freshRecorder()

        assertNull(CrashLog.lastCrash())
        assertEquals("no crash recorded", CrashLog.summary())
    }

    @Test
    fun `clearing a crash leaves the record of the service's life alone`() {
        freshRecorder()
        CrashLog.note("accessibility connected")

        CrashLog.clear()

        assertEquals(1, CrashLog.life().size)
    }
}
