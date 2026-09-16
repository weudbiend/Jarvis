package uz.jarvis.domain.notification

/**
 * A notification as Android exposed it.
 *
 * README §7: store the minimum needed, never invent content. Fields that the
 * OS did not provide stay null rather than being guessed.
 */
data class NotificationEvent(
    val key: String,
    val packageName: String,
    val appLabel: String?,
    val title: String?,
    val text: String?,
    val postedAtEpochMillis: Long,
    val isOngoing: Boolean = false,
    val category: String? = null,
) {
    /** A one-line rendering safe to speak back to the user. */
    fun toSpokenLine(): String = buildString {
        append(appLabel ?: packageName)
        title?.let { append(": ").append(it) }
        text?.let { append(" — ").append(it) }
    }
}

/** Filters used when the agent asks for notification context. */
data class NotificationQuery(
    val packageName: String? = null,
    val sinceEpochMillis: Long? = null,
    val limit: Int = 10,
    val includeOngoing: Boolean = false,
)
