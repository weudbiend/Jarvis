package uz.jarvis.core.accessibility

/**
 * Decides which of the system's windows is the screen the agent is working on.
 *
 * This exists because of a bug that made every multi-step request impossible.
 * JARVIS answers inside a small panel drawn over whatever app is in front, and
 * that panel is a window like any other — so `rootInActiveWindow` returned the
 * panel, `read_screen` reported five elements called "🎤" and "✕", and the agent
 * went looking for Telegram's message field in its own user interface. It
 * found nothing, concluded Telegram had not opened, and launched it again. The
 * user watched it open Telegram six times in a row.
 *
 * So the rule is: JARVIS never reads itself while there is somebody else's
 * window to read. A window belonging to us is the last resort, not the first
 * answer, and the panel specifically is never the answer at all — the thing the
 * user is looking at is behind it.
 *
 * Kept separate from [AccessibilityController], and free of Android types, so
 * the choice can be tested. The framework will not hand out an
 * `AccessibilityWindowInfo` outside a running accessibility service, which is
 * how this went unnoticed in the first place.
 */
object ForegroundWindow {

    /**
     * What the chooser needs to know about one window.
     *
     * [packageName] comes from the window's root node, because
     * `AccessibilityWindowInfo` does not carry the package itself — which is
     * also why the caller resolves roots first and passes them alongside.
     */
    data class Candidate(
        val index: Int,
        val isApplication: Boolean,
        val isActive: Boolean,
        val isFocused: Boolean,
        val packageName: String?,
    )

    /**
     * The window to read, or null when nothing but JARVIS is on screen.
     *
     * Null is deliberate and is not the same as "nothing is readable": it means
     * the only thing readable is our own panel, and the app underneath has not
     * appeared yet. The caller waits and asks again rather than reading us.
     */
    fun choose(candidates: List<Candidate>, selfPackage: String?): Candidate? {
        val theirs = candidates.filterNot { it.packageName != null && it.packageName == selfPackage }
        return best(theirs)
    }

    /**
     * Our own activity, when that is the only application window there is.
     *
     * When the user is simply talking to JARVIS in its own app, this is the
     * screen — reading it is correct and there is nothing to wait for. It is
     * separate from [choose] so that the caller can tell this case apart from
     * the panel-over-a-launching-app case, where waiting is exactly right.
     */
    fun ownApplication(candidates: List<Candidate>, selfPackage: String?): Candidate? =
        candidates.firstOrNull {
            it.isApplication && it.packageName != null && it.packageName == selfPackage
        }

    /**
     * An application window in preference to anything else, and the one the
     * system considers active in preference to the rest.
     *
     * Vendor builds keep the status bar, the navigation bar, wallpaper hosts and
     * assorted overlays in this list, and any of them can hold focus for a
     * moment. None of them is what a request is about.
     */
    private fun best(candidates: List<Candidate>): Candidate? {
        val applications = candidates.filter { it.isApplication }
        return applications.firstOrNull { it.isActive }
            ?: applications.firstOrNull { it.isFocused }
            ?: applications.firstOrNull()
            ?: candidates.firstOrNull { it.isActive }
            ?: candidates.firstOrNull { it.isFocused }
    }
}
