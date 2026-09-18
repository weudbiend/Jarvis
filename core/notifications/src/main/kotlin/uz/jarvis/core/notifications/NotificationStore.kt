package uz.jarvis.core.notifications

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import uz.jarvis.core.common.Clock
import uz.jarvis.domain.notification.NotificationEvent
import uz.jarvis.domain.notification.NotificationQuery
import uz.jarvis.domain.repository.NotificationRepository
import kotlinx.coroutines.flow.Flow

/**
 * Recent notifications, in memory only.
 *
 * README §7 says to store the minimum required, and README §55 says not to ship
 * history to the cloud — so this is a small ring buffer that dies with the
 * process, with a hard cap and an age limit.
 */
class NotificationStore(
    private val capacity: Int = DEFAULT_CAPACITY,
    private val maxAgeMillis: Long = DEFAULT_MAX_AGE_MILLIS,
    private val clock: Clock = Clock.SYSTEM,
    /** When false, nothing is retained at all (privacy setting, README §27). */
    private val retentionEnabled: () -> Boolean = { true },
) : NotificationRepository, JarvisNotificationListenerService.NotificationSink {

    private val events = MutableStateFlow<List<NotificationEvent>>(emptyList())

    override fun observeRecent(): Flow<List<NotificationEvent>> = events.asStateFlow()

    val recent: StateFlow<List<NotificationEvent>> = events.asStateFlow()

    override suspend fun query(query: NotificationQuery): List<NotificationEvent> =
        prune(events.value)
            .asSequence()
            .filter { event -> query.packageName == null || event.packageName == query.packageName }
            .filter { event ->
                val since = query.sinceEpochMillis
                since == null || event.postedAtEpochMillis >= since
            }
            .filter { event -> query.includeOngoing || !event.isOngoing }
            .sortedByDescending { it.postedAtEpochMillis }
            .take(query.limit)
            .toList()

    override suspend fun record(event: NotificationEvent) = onPosted(event)

    override suspend fun removeByKey(key: String) = onRemoved(key)

    override suspend fun clear() {
        events.value = emptyList()
    }

    override fun onPosted(event: NotificationEvent) {
        if (!retentionEnabled()) return
        events.value = prune(events.value.filterNot { it.key == event.key } + event).takeLast(capacity)
    }

    override fun onRemoved(key: String) {
        events.value = events.value.filterNot { it.key == key }
    }

    private fun prune(input: List<NotificationEvent>): List<NotificationEvent> {
        val cutoff = clock.nowEpochMillis() - maxAgeMillis
        return input.filter { it.postedAtEpochMillis >= cutoff }
    }

    companion object {
        const val DEFAULT_CAPACITY = 50
        val DEFAULT_MAX_AGE_MILLIS = 6L * 60 * 60 * 1000 // 6 hours
    }
}
