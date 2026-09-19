package uz.jarvis.core.ai

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import uz.jarvis.core.common.Clock
import uz.jarvis.domain.ui.UiElement
import uz.jarvis.domain.ui.UiObserver
import uz.jarvis.domain.ui.UiSnapshot

class InvocationScreenTest {

    private class Screen(
        var packageName: String? = "org.telegram.messenger",
        var connected: Boolean = true,
        var empty: Boolean = false,
    ) : UiObserver {
        override val isConnected: Boolean get() = connected
        override suspend fun snapshot(): UiSnapshot =
            if (empty) {
                UiSnapshot.unavailable("nothing readable")
            } else {
                UiSnapshot(
                    packageName = packageName,
                    appLabel = "Telegram",
                    screenTitle = "Чаты",
                    elements = listOf(UiElement(id = "e1", text = "Мама", clickable = true)),
                    capturedAtEpochMillis = 1L,
                )
            }

        override suspend fun awaitScreenChange(timeoutMillis: Long) = false
    }

    private class FakeClock(var now: Long = 0L) : Clock {
        override fun nowEpochMillis(): Long = now
    }

    @Test
    fun `the screen the user was on is what gets remembered`() = runTest {
        val remembered = InvocationScreen(Screen(), selfPackage = "uz.jarvis.app")

        remembered.capture()

        assertEquals("org.telegram.messenger", remembered.latest()?.packageName)
    }

    @Test
    fun `our own window is not what the request is about`() = runTest {
        // Calling JARVIS from inside JARVIS. Remembering our own screen would
        // crowd out a real one taken earlier, and it answers nothing.
        val ours = Screen(packageName = "uz.jarvis.app")
        val remembered = InvocationScreen(ours, selfPackage = "uz.jarvis.app")

        remembered.capture()

        assertNull(remembered.latest())
    }

    @Test
    fun `a screen from ten minutes ago describes nothing`() = runTest {
        val clock = FakeClock()
        val remembered = InvocationScreen(Screen(), selfPackage = "uz.jarvis.app", clock = clock)

        remembered.capture()
        clock.now = InvocationScreen.DEFAULT_FRESH_MILLIS + 1

        // A stale memory is worse than none: it is a confident wrong answer
        // about a phone that has since been put in a pocket.
        assertNull(remembered.latest())
    }

    @Test
    fun `nothing is remembered when there is nothing to read`() = runTest {
        val remembered = InvocationScreen(Screen(empty = true))
        remembered.capture()
        assertNull(remembered.latest())

        val off = InvocationScreen(Screen(connected = false))
        off.capture()
        assertNull(off.latest())
    }
}
