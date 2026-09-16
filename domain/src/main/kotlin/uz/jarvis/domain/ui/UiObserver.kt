package uz.jarvis.domain.ui

/**
 * The screen-observation layer (README §17). Implemented by the accessibility
 * module; the agent depends only on this interface.
 */
interface UiObserver {
    val isConnected: Boolean

    /** Current screen, compacted. Returns [UiSnapshot.unavailable] when the service is off. */
    suspend fun snapshot(): UiSnapshot

    /** Waits until the foreground window changes or [timeoutMillis] elapses. */
    suspend fun awaitScreenChange(timeoutMillis: Long): Boolean
}
