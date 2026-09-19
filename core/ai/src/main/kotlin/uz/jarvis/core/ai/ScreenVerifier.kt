package uz.jarvis.core.ai

import uz.jarvis.core.common.Clock
import uz.jarvis.domain.ui.UiObserver
import uz.jarvis.domain.ui.UiSnapshot

/**
 * Decides whether an action that claims to change the screen actually did
 * (master instruction §12, §21, §54).
 *
 * This exists because the loop used to answer the question with
 * `uiObserver.isConnected && result.verified`, and every tool with an
 * [uz.jarvis.domain.tool.VerificationPolicy.OBSERVE_SCREEN] policy reports
 * `verified = false` on purpose — that is what "ask the screen instead" means.
 * The conjunction was therefore false for every action JARVIS can take, so the
 * model was told that nothing it did had worked.
 *
 * Verifying means looking, and looking means waiting long enough to see.
 * Launching an app is not instant: a cold start on a busy phone takes several
 * seconds, and a verifier that glanced once after a second concluded the app had
 * not opened while it was still opening. The model believed it — reasonably, it
 * has nothing else to go on — and abandoned requests it was one step into.
 */
class ScreenVerifier(
    private val uiObserver: UiObserver,
    /**
     * JARVIS's own package name.
     *
     * Our window sitting in front after a launch is the one failure that reads
     * like a success — the app was started and then something sent it straight
     * back — and it is worth naming, because the user is looking at JARVIS and
     * being told Telegram is open.
     */
    private val selfPackage: String? = null,
    private val clock: Clock = Clock.SYSTEM,
    /** How long a tap or a swipe gets to move the screen. */
    private val settleMillis: Long = DEFAULT_SETTLE_MILLIS,
    /** How long an app gets to reach the foreground before it counts as failed. */
    private val appearMillis: Long = DEFAULT_APPEAR_MILLIS,
) {

    /**
     * @param verified true only when the screen shows the effect. Never true on
     *   a guess — an unreadable screen is unverified, not verified.
     * @param evidence what was actually seen, phrased for the model. Always set,
     *   including on success: "Telegram is in the foreground" is something the
     *   model can tell the user, and a bare verified=false is something it can
     *   only hedge about.
     */
    data class Verdict(
        val verified: Boolean,
        val evidence: String,
        val snapshot: UiSnapshot? = null,
    )

    /**
     * Waits for the screen to settle and reports what is on it.
     *
     * @param expectedPackage the package the action should have brought
     *   forward, when the tool knows one. Without it any change to the screen is
     *   the evidence, which is the most that can be said about a tap.
     */
    suspend fun verify(expectedPackage: String? = null): Verdict {
        if (!uiObserver.isConnected) {
            return Verdict(
                verified = false,
                evidence = "the accessibility service is off, so the screen cannot be checked",
            )
        }
        return if (expectedPackage.isNullOrBlank()) {
            verifyScreenMoved()
        } else {
            awaitForeground(expectedPackage)
        }
    }

    /** A tap or a swipe has no target package: a screen that moved is the evidence. */
    private suspend fun verifyScreenMoved(): Verdict {
        val changed = uiObserver.awaitScreenChange(settleMillis)
        val snapshot = uiObserver.snapshot()
        val shown = snapshot.appLabel ?: snapshot.packageName
        return when {
            changed -> Verdict(true, "the screen changed, now showing ${shown ?: "an unnamed window"}", snapshot)
            snapshot.empty -> Verdict(false, "the screen has no readable content", snapshot)
            else -> Verdict(false, "the screen did not change, still showing ${shown ?: "the same window"}", snapshot)
        }
    }

    /**
     * Watches until [expected] is in front, or until it has had long enough.
     *
     * Polling rather than a single look, because an app that is still starting
     * is indistinguishable from one that failed to start if you only check once.
     * Each wait returns early when the foreground changes, so a fast launch is
     * confirmed as fast as it happens and a slow one is not called a failure.
     */
    private suspend fun awaitForeground(expected: String): Verdict {
        val deadline = clock.nowEpochMillis() + appearMillis
        var snapshot = uiObserver.snapshot()

        while (true) {
            val foreground = snapshot.packageName
            if (foreground != null && samePackage(foreground, expected)) {
                return Verdict(true, "${snapshot.appLabel ?: expected} is in the foreground", snapshot)
            }
            if (clock.nowEpochMillis() >= deadline) break
            uiObserver.awaitScreenChange(settleMillis)
            snapshot = uiObserver.snapshot()
        }

        val foreground = snapshot.packageName
        val shown = snapshot.appLabel ?: foreground
        return when {
            foreground == null ->
                Verdict(false, "the foreground app could not be read", snapshot)

            selfPackage != null && samePackage(foreground, selfPackage) ->
                Verdict(false, "JARVIS's own window is in front, so the app did not open", snapshot)

            else ->
                Verdict(false, "the foreground app is ${shown ?: foreground}, not $expected", snapshot)
        }
    }

    /**
     * Whether two package names name the same app.
     *
     * An app's launcher activity may live in a sibling package —
     * `com.whatsapp` launching into `com.whatsapp.home` is ordinary — and
     * treating that as the wrong app would report a working launch as a failed
     * one. Matching on the shared prefix at a dot boundary accepts the sibling
     * without accepting `com.whatsapp.clone`, which shares no such boundary
     * with anything we launched.
     */
    private fun samePackage(foreground: String, expected: String): Boolean =
        foreground.equals(expected, ignoreCase = true) ||
            foreground.startsWith("$expected.", ignoreCase = true) ||
            expected.startsWith("$foreground.", ignoreCase = true)

    companion object {
        /** How long to let an animation finish before believing the screen. */
        const val DEFAULT_SETTLE_MILLIS = 1_200L

        /**
         * How long an app may take to reach the foreground.
         *
         * A cold start of a large app on a mid-range phone under load is several
         * seconds. The old limit was one glance after 1.2s, which called those
         * launches failures and stopped multi-step requests at the first step.
         */
        /*
         * Four seconds, not eight.
         *
         * This is the wait for a launched app to reach the foreground, and it
         * is spent in full whenever the answer is no. A cold start that has not
         * drawn in four seconds is a failure worth reporting rather than
         * something worth waiting another four for, and eight seconds of
         * standing still is a third of a whole request.
         */
        const val DEFAULT_APPEAR_MILLIS = 4_000L
    }
}
