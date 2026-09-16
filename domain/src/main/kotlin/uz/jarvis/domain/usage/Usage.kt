package uz.jarvis.domain.usage

/** Per-request accounting mirrored from the backend (README §33). */
data class UsageRecord(
    val id: String,
    val model: String,
    val inputTokens: Int,
    val outputTokens: Int,
    val estimatedCostUsd: Double,
    val timestampEpochMillis: Long,
)

data class UsageSummary(
    val periodStartEpochMillis: Long,
    val periodEndEpochMillis: Long,
    val requestCount: Int,
    val inputTokens: Int,
    val outputTokens: Int,
    val estimatedCostUsd: Double,
    val quotaRequests: Int?,
    val quotaRemaining: Int?,
)

/** Subscription state, surfaced on the Account screen (README §37). */
data class AccountStatus(
    val email: String?,
    val plan: String,
    val activeUntilEpochMillis: Long?,
    val beta: Boolean,
)
