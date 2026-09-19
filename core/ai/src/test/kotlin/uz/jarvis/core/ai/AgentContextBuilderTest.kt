package uz.jarvis.core.ai

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.jarvis.domain.ui.UiElement
import uz.jarvis.domain.ui.UiObserver
import uz.jarvis.domain.ui.UiSnapshot

class AgentContextBuilderTest {

    private val self = "uz.jarvis.app"

    private fun screen(packageName: String?, label: String, element: String) = UiSnapshot(
        packageName = packageName,
        appLabel = label,
        screenTitle = label,
        elements = listOf(UiElement(id = "e1", text = element, clickable = true)),
        capturedAtEpochMillis = 1L,
    )

    private class Showing(private val showing: UiSnapshot, override val isConnected: Boolean = true) : UiObserver {
        override suspend fun snapshot() = showing
        override suspend fun awaitScreenChange(timeoutMillis: Long) = false
    }

    private fun builder(screenWhenCalled: UiSnapshot? = null) = AgentContextBuilder(
        memoryProvider = { emptyList() },
        shortTermProvider = { null },
        selfPackage = self,
        screenWhenCalled = { screenWhenCalled },
    )

    @Test
    fun `our panel being in front does not hide the screen behind it`() = runTest {
        /*
         * What the user asked for, in their words: at the moment the panel
         * opens, JARVIS should see the screen. Nearly every request is about
         * what the person is looking at — "нажми отправить", "что это" — and
         * answering "I can only see my own window" to somebody staring at their
         * chat is the least useful thing an assistant can say.
         */
        val ours = Showing(screen(self, "JARVIS", "Speak"))
        val context = builder(screenWhenCalled = screen("org.telegram.messenger", "Telegram", "Мама"))
            .screenContext(ours, ScreenDetail.FULL)

        assertNotNull(context)
        assertTrue(context!!, context.contains("Мама"))
        // And it is labelled as a moment ago, not as now: an id taken from it
        // may not exist any more, and a tool that cannot find one says so.
        assertTrue(context, context.contains("when they called you"))
    }

    @Test
    fun `an unreadable screen falls back to the one they called from`() = runTest {
        val nothing = Showing(UiSnapshot.unavailable("no window"))
        val context = builder(screenWhenCalled = screen("org.telegram.messenger", "Telegram", "Мама"))
            .screenContext(nothing, ScreenDetail.FULL)

        assertNotNull(context)
        assertTrue(context!!, context.contains("Мама"))
    }

    @Test
    fun `with nothing readable and nothing remembered there is still nothing to send`() = runTest {
        val nothing = Showing(UiSnapshot.unavailable("no window"))

        assertNull(builder().screenContext(nothing, ScreenDetail.FULL))
    }

    @Test
    fun `a readable app screen is sent as itself, with nothing appended`() = runTest {
        val telegram = Showing(screen("org.telegram.messenger", "Telegram", "Мама"))
        val context = builder(screenWhenCalled = screen("com.android.launcher", "Launcher", "Часы"))
            .screenContext(telegram, ScreenDetail.FULL)

        assertNotNull(context)
        assertTrue(context!!, context.contains("Мама"))
        assertTrue(context, !context.contains("Часы"))
    }
}
