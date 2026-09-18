package uz.jarvis.core.ai

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.jarvis.domain.ui.UiElement
import uz.jarvis.domain.ui.UiObserver
import uz.jarvis.domain.ui.UiSnapshot

class ScreenVerifierTest {

    private class FakeUi(
        override val isConnected: Boolean = true,
        private val packageName: String? = null,
        private val appLabel: String? = null,
        private val changed: Boolean = true,
        private val elements: List<UiElement> = listOf(UiElement(id = "e1", text = "Chats")),
    ) : UiObserver {
        override suspend fun snapshot() = UiSnapshot(
            packageName = packageName,
            appLabel = appLabel,
            screenTitle = null,
            elements = elements,
            capturedAtEpochMillis = 1L,
        )

        override suspend fun awaitScreenChange(timeoutMillis: Long) = changed
    }

    /** Shows JARVIS until the nth snapshot, then the launched app. */
    private class SlowToStart(
        private val appearsOnLook: Int,
        private val packageName: String,
        private val appLabel: String,
    ) : UiObserver {
        var looks = 0
            private set

        override val isConnected = true

        override suspend fun snapshot(): UiSnapshot {
            looks++
            val started = looks >= appearsOnLook
            return UiSnapshot(
                packageName = if (started) packageName else "uz.jarvis.app",
                appLabel = if (started) appLabel else "JARVIS",
                screenTitle = null,
                elements = listOf(UiElement(id = "e1", text = "Chats")),
                capturedAtEpochMillis = looks.toLong(),
            )
        }

        override suspend fun awaitScreenChange(timeoutMillis: Long) = true
    }

    private val telegram = "org.telegram.messenger"

    @Test
    fun `an app in the foreground is verified`() = runTest {
        val verifier = ScreenVerifier(FakeUi(packageName = telegram, appLabel = "Telegram"))

        val verdict = verifier.verify(telegram)

        // The regression this guards: the loop used to AND this with a flag the
        // tool always sets to false, so no launch could ever be verified and
        // every one was reported to the user as "I can't confirm it worked".
        assertTrue(verdict.verified)
        assertEquals("Telegram is in the foreground", verdict.evidence)
    }

    @Test
    fun `a launcher activity in a sibling package still counts`() = runTest {
        val verifier = ScreenVerifier(FakeUi(packageName = "com.whatsapp.home", appLabel = "WhatsApp"))

        assertTrue(verifier.verify("com.whatsapp").verified)
    }

    @Test
    fun `a different app in front is not verified, and the model is told which`() = runTest {
        val verifier = ScreenVerifier(
            FakeUi(packageName = "com.android.chrome", appLabel = "Chrome"),
            appearMillis = 0,
        )

        val verdict = verifier.verify(telegram)

        assertFalse(verdict.verified)
        assertTrue(verdict.evidence, verdict.evidence.contains("Chrome"))
    }

    @Test
    fun `our own window in front means the app did not stay open`() = runTest {
        val verifier = ScreenVerifier(
            uiObserver = FakeUi(packageName = "uz.jarvis.app", appLabel = "JARVIS"),
            selfPackage = "uz.jarvis.app",
            appearMillis = 0,
        )

        val verdict = verifier.verify(telegram)

        assertFalse(verdict.verified)
        assertTrue(verdict.evidence, verdict.evidence.contains("JARVIS's own window"))
    }

    @Test
    fun `a screen nobody can read is unverified rather than assumed`() = runTest {
        val verdict = ScreenVerifier(FakeUi(isConnected = false), appearMillis = 0).verify(telegram)

        assertFalse(verdict.verified)
        assertTrue(verdict.evidence, verdict.evidence.contains("accessibility service is off"))
    }

    @Test
    fun `an app that is still starting is waited for, not called a failure`() = runTest {
        // A cold start on a loaded phone takes seconds. Checking once after a
        // second reported those launches as failures, and the model — with
        // nothing else to go on — abandoned the request one step in.
        val ui = SlowToStart(appearsOnLook = 3, packageName = telegram, appLabel = "Telegram")
        val verifier = ScreenVerifier(ui)

        val verdict = verifier.verify(telegram)

        assertTrue(verdict.evidence, verdict.verified)
        assertTrue("expected more than one look, took ${ui.looks}", ui.looks >= 3)
    }

    @Test
    fun `a tap is verified by the screen moving`() = runTest {
        // A tap names no package, so a screen that changed is all the evidence
        // there is — and it is enough to plan the next step on.
        val verifier = ScreenVerifier(FakeUi(packageName = telegram, appLabel = "Telegram", changed = true))

        assertTrue(verifier.verify().verified)
    }

    @Test
    fun `a tap that changed nothing is not verified`() = runTest {
        val verifier = ScreenVerifier(FakeUi(packageName = telegram, appLabel = "Telegram", changed = false))

        val verdict = verifier.verify()

        assertFalse(verdict.verified)
        assertTrue(verdict.evidence, verdict.evidence.contains("did not change"))
    }
}
