package uz.jarvis.core.notifications

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import uz.jarvis.domain.notification.NotificationEvent

/**
 * Receives notification events (README §7).
 *
 * It records only what Android actually provided — title, text, package and
 * time — and never invents content. Where the store keeps them and for how long
 * is [NotificationStore]'s business.
 */
class JarvisNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        Connection.setConnected(true)
    }

    override fun onListenerDisconnected() {
        Connection.setConnected(false)
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn ?: return
        Connection.sink?.onPosted(notification.toEvent(::appLabelOf))
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val key = sbn?.key ?: return
        Connection.sink?.onRemoved(key)
    }

    private fun appLabelOf(packageName: String): String? = try {
        val manager = packageManager
        manager.getApplicationLabel(manager.getApplicationInfo(packageName, 0)).toString()
    } catch (error: android.content.pm.PackageManager.NameNotFoundException) {
        null
    }

    /** Where events go, and whether the OS has granted notification access. */
    object Connection {
        @Volatile
        var sink: NotificationSink? = null

        private val connected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = connected.asStateFlow()

        internal fun setConnected(value: Boolean) {
            connected.value = value
        }
    }

    interface NotificationSink {
        fun onPosted(event: NotificationEvent)
        fun onRemoved(key: String)
    }
}

internal fun StatusBarNotification.toEvent(appLabel: (String) -> String?): NotificationEvent {
    val extras = notification.extras
    return NotificationEvent(
        key = key,
        packageName = packageName,
        appLabel = appLabel(packageName),
        title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
        text = (
            extras.getCharSequence(Notification.EXTRA_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            )?.toString(),
        postedAtEpochMillis = postTime,
        isOngoing = isOngoing,
        category = notification.category,
    )
}
