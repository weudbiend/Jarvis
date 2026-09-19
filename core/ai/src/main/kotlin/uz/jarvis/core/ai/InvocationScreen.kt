package uz.jarvis.core.ai

import uz.jarvis.core.common.Clock
import uz.jarvis.core.common.Logger
import uz.jarvis.core.common.NoOpLogger
import uz.jarvis.domain.ui.UiObserver
import uz.jarvis.domain.ui.UiSnapshot

/**
 * What was on the screen at the moment the user called JARVIS.
 *
 * A request is nearly always about what the person is looking at. "Нажми
 * отправить", "что это", "переведи это" mean nothing without that screen — and
 * by the time the turn reaches the model, the panel is up, the microphone has
 * run, and on a bad day the only window anybody can read is JARVIS's own. The
 * answer then is "I can't see your screen", to somebody who is staring at it.
 *
 * So the screen is taken at the start: when the wake word fires, when the
 * microphone button is pressed, when a line is typed into the panel. It is used
 * only where there is nothing better — when the live read comes back as our own
 * window or comes back empty — and it is labelled as what it is, a moment ago
 * rather than now.
 *
 * It expires, because a screen from ten minutes ago is not evidence about
 * anything. A stale memory is worse than no memory: it is a confident wrong
 * answer.
 */
class InvocationScreen(
    private val uiObserver: UiObserver,
    /** Whose window is ours, and therefore never worth remembering. */
    private val selfPackage: String? = null,
    private val clock: Clock = Clock.SYSTEM,
    private val freshForMillis: Long = DEFAULT_FRESH_MILLIS,
    private val logger: Logger = NoOpLogger,
) {

    @Volatile
    private var remembered: UiSnapshot? = null

    @Volatile
    private var capturedAtEpochMillis = 0L

    /** Takes the screen now, if there is one worth taking. */
    suspend fun capture() {
        if (!uiObserver.isConnected) return
        val snapshot = runCatching { uiObserver.snapshot() }.getOrNull() ?: return
        if (snapshot.empty) return
        if (selfPackage != null && snapshot.packageName == selfPackage) {
            // The user called JARVIS from inside JARVIS. Our own screen is not
            // what the request is about, and remembering it would crowd out a
            // real one taken earlier.
            return
        }
        remembered = snapshot
        capturedAtEpochMillis = clock.nowEpochMillis()
        logger.debug(TAG, "Screen remembered: ${snapshot.appLabel ?: snapshot.packageName}")
    }

    /** The remembered screen, or null when there is none or it is too old. */
    fun latest(): UiSnapshot? {
        val snapshot = remembered ?: return null
        if (clock.nowEpochMillis() - capturedAtEpochMillis > freshForMillis) return null
        return snapshot
    }

    companion object {
        private const val TAG = "InvocationScreen"

        /**
         * How long the screen at invocation is still worth quoting.
         *
         * Long enough for a request that takes a while to reach the step that
         * needs it; short enough that it cannot describe a phone the user has
         * since put in their pocket.
         */
        const val DEFAULT_FRESH_MILLIS = 2 * 60 * 1000L
    }
}
