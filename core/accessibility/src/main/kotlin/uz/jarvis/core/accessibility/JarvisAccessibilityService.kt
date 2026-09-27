package uz.jarvis.core.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The eyes and hands of JARVIS (README §6.1).
 *
 * The service itself stays thin on purpose: it publishes its connection state
 * and window events, and everything else — reading the tree, matching elements,
 * clicking, typing, scrolling — lives in [AccessibilityController], so that
 * accessibility logic is not scattered across the app.
 */
class JarvisAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        Connection.attach(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val type = event?.eventType ?: return

        // Taps and typing are only of interest while a command is being
        // recorded, and the recorder drops them the rest of the time.
        ActionRecorder.onEvent(event)

        when (type) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            -> {
                Connection.publishWindowChange(event.packageName?.toString())
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        Connection.detach()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        Connection.detach()
        super.onDestroy()
    }

    /**
     * The live handle on the service.
     *
     * Android owns the service's lifecycle, so the rest of the app can only
     * ever ask "is it connected right now?" — and must cope with "no"
     * (README §29).
     */
    object Connection {
        @Volatile
        private var service: JarvisAccessibilityService? = null

        private val connected = MutableStateFlow(false)
        private val windowChanges = MutableSharedFlow<String?>(extraBufferCapacity = 16)

        val isConnected: StateFlow<Boolean> = connected.asStateFlow()

        /** Emits the package name of the newly focused window. */
        val foregroundPackage: SharedFlow<String?> = windowChanges.asSharedFlow()

        internal fun attach(instance: JarvisAccessibilityService) {
            service = instance
            connected.value = true
        }

        internal fun detach() {
            service = null
            connected.value = false
        }

        internal fun publishWindowChange(packageName: String?) {
            windowChanges.tryEmit(packageName)
        }

        fun current(): AccessibilityService? = service
    }
}
