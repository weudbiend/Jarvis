package uz.jarvis.domain.memory

/**
 * Long-term memory categories (README §26). Everything stored here is
 * user-visible and user-deletable (README §56).
 */
enum class MemoryKind {
    /** How the user wants to be addressed. */
    IDENTITY,

    /** Language, voice, verbosity and similar preferences. */
    PREFERENCE,

    /** A workflow the user repeats often. */
    ROUTINE,

    /** An explicit instruction: "always confirm before sending SMS". */
    INSTRUCTION,

    /** A plain fact the user asked JARVIS to remember. */
    FACT,
}

data class MemoryEntry(
    val id: String,
    val kind: MemoryKind,
    val content: String,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
    /** False until the user approved storing it (README §26). */
    val approved: Boolean = true,
    /** Kept on device only; never synchronised to the backend. */
    val localOnly: Boolean = false,
)

/** Short-term memory: the active conversation and the task in flight. */
data class ShortTermContext(
    val conversationId: String,
    val recentTurns: List<String>,
    val activeApp: String? = null,
    val activeTask: String? = null,
) {
    fun toPromptText(maxTurns: Int = 6): String = buildString {
        activeApp?.let { appendLine("active_app=$it") }
        activeTask?.let { appendLine("active_task=$it") }
        recentTurns.takeLast(maxTurns).forEach { appendLine(it) }
    }.trim()
}
