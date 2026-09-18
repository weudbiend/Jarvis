package uz.jarvis.core.accessibility

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForegroundWindowTest {

    private val us = "uz.jarvis"
    private val telegram = "org.telegram.messenger"

    private var next = 0

    private fun window(
        packageName: String?,
        application: Boolean = true,
        active: Boolean = false,
        focused: Boolean = false,
    ) = ForegroundWindow.Candidate(
        index = next++,
        isApplication = application,
        isActive = active,
        isFocused = focused,
        packageName = packageName,
    )

    @Test
    fun `the app behind our panel is what gets read`() {
        // The regression this is here for. The panel is focusable, so it becomes
        // the active window the moment the user touches it, and read_screen came
        // back with "🎤" and "✕" while the agent was looking for Telegram's
        // message field. It then decided Telegram had not opened and launched it
        // again — six times, in the log the user sent.
        val panel = window(us, application = false, active = true, focused = true)
        val telegramWindow = window(telegram)

        val chosen = ForegroundWindow.choose(listOf(panel, telegramWindow), us)

        assertEquals(telegramWindow, chosen)
    }

    @Test
    fun `our own app is not read while another app has a window`() {
        val ours = window(us)
        val theirs = window(telegram)

        assertEquals(theirs, ForegroundWindow.choose(listOf(ours, theirs), us))
    }

    @Test
    fun `the active application wins over one that merely exists`() {
        val recents = window("com.android.launcher")
        val front = window(telegram, active = true)

        assertEquals(front, ForegroundWindow.choose(listOf(recents, front), us))
    }

    @Test
    fun `the status bar does not count as the screen`() {
        val statusBar = window("com.android.systemui", application = false, focused = true)
        val app = window(telegram)

        assertEquals(app, ForegroundWindow.choose(listOf(statusBar, app), us))
    }

    @Test
    fun `a system window is better than nothing when no app has one`() {
        val dialog = window("com.android.systemui", application = false, active = true)

        assertEquals(dialog, ForegroundWindow.choose(listOf(dialog), us))
    }

    @Test
    fun `only our panel on screen means there is nothing to read yet`() {
        // Said another way: the app we just launched has not drawn. The caller
        // waits and asks again, which is the whole point of answering null here
        // rather than handing back our own buttons.
        val panel = window(us, application = false, active = true, focused = true)

        assertNull(ForegroundWindow.choose(listOf(panel), us))
        assertNull(ForegroundWindow.ownApplication(listOf(panel), us))
    }

    @Test
    fun `our own app is the screen when the user is in it`() {
        val ourActivity = window(us, active = true)

        assertNull(ForegroundWindow.choose(listOf(ourActivity), us))
        assertEquals(ourActivity, ForegroundWindow.ownApplication(listOf(ourActivity), us))
    }

    @Test
    fun `a window whose root could not be read is still a candidate`() {
        // getRoot() returns null often enough that discarding those windows
        // would bring back the "no window is currently readable" failure.
        val unknown = window(packageName = null, active = true)

        assertEquals(unknown, ForegroundWindow.choose(listOf(unknown), us))
    }
}
