package uz.jarvis.core.ai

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
 * model was told that nothing it did had worked, and said so: "Telegram opened,
 * but I can't confirm it worked correctly." The rule against fabricating
 * success had turned into a rule against ever reporting it.
 *
 * Verifying means looking. After the screen settles, the foreground window
 * either belongs to the app the action targeted or it does not, and the
 * observer knows which. The verdict carries the reason with it, so the model
 * can say what it sees instead of hedging.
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
    private val settleMillis: Long = DEFAULT_SETTLE_MILLIS,
) {

    /**
     * @param verified true only when the screen shows the effect. Never true on
     *   a guess — an unreadable screen is unverified, not verified.
     * @param evidence what was actually seen, phrased for the model. Always set,
     *   including on success: "Telegram is in the foreground" is the difference
     *   between an answer and a hedge.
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

        val changed = uiObserver.awaitScreenChange(settleMillis)
        val snapshot = uiObserver.snapshot()
        val foreground = snapshot.packageName
        val shown = snapshot.appLabel ?: foreground

        if (expectedPackage.isNullOrBlank()) {
            // A tap or a swipe has no target package: a screen that moved is all
            // the evidence there is, and it is enough to act on.
            return when {
                changed -> Verdict(true, "the screen changed, now showing ${shown ?: "an unnamed window"}", snapshot)
                snapshot.empty -> Verdict(false, "the screen has no readable content", snapshot)
                else -> Verdict(false, "the screen did not change, still showing ${shown ?: "the same window"}", snapshot)
            }
        }

        return when {
            foreground == null ->
                Verdict(false, "the foreground app could not be read", snapshot)

            samePackage(foreground, expectedPackage) ->
                Verdict(true, "${shown ?: expectedPackage} is in the foreground", snapshot)

            selfPackage != null && samePackage(foreground, selfPackage) ->
                Verdict(false, "JARVIS's own window is in front, so the app did not stay open", snapshot)

            else ->
                Verdict(false, "the foreground app is ${shown ?: foreground}, not $expectedPackage", snapshot)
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
    }
}
