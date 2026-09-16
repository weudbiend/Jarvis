package uz.jarvis.core.memory

import uz.jarvis.domain.memory.MemoryEntry
import uz.jarvis.domain.memory.MemoryKind

/**
 * What JARVIS is allowed to remember.
 *
 * README §26 and §30: memory is for preferences and user-approved facts, never
 * for secrets. Anything that looks like a credential is rejected outright
 * rather than stored and hidden.
 */
object MemoryPolicy {

    // Java's \b only knows ASCII word characters, so the Cyrillic terms are
    // matched without a word boundary.
    private val forbiddenPatterns = listOf(
        Regex("""(?i)\b(pin|cvv|cvc|otp|password|passcode|parol)\b"""),
        Regex("""(?i)(пароль|парол|код подтверждения)"""),
        Regex("""\b(?:\d[ -]?){13,19}\b"""),
        Regex("""(?i)\bsk-[A-Za-z0-9\-_]{16,}"""),
    )

    fun isStorable(content: String): Boolean =
        content.isNotBlank() && forbiddenPatterns.none { it.containsMatchIn(content) }

    fun rejectionReason(content: String): String? = when {
        content.isBlank() -> "There was nothing to remember."
        !isStorable(content) -> "I won't store credentials, PINs or one-time codes."
        else -> null
    }

    /**
     * Keeps memory small and relevant: newest first, capped per kind so a flood
     * of one category cannot push everything else out of the context.
     */
    fun select(entries: List<MemoryEntry>, maxPerKind: Int = 5, maxTotal: Int = 15): List<MemoryEntry> =
        entries.asSequence()
            .filter { it.approved }
            .sortedByDescending { it.updatedAtEpochMillis }
            .groupBy(MemoryEntry::kind)
            .flatMap { (_, group) -> group.take(maxPerKind) }
            .sortedWith(compareBy({ kindPriority(it.kind) }, { -it.updatedAtEpochMillis }))
            .take(maxTotal)

    private fun kindPriority(kind: MemoryKind): Int = when (kind) {
        MemoryKind.INSTRUCTION -> 0
        MemoryKind.IDENTITY -> 1
        MemoryKind.PREFERENCE -> 2
        MemoryKind.ROUTINE -> 3
        MemoryKind.FACT -> 4
    }
}
