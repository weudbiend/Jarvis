package uz.jarvis.core.ai

import uz.jarvis.domain.memory.MemoryEntry
import uz.jarvis.domain.memory.ShortTermContext
import uz.jarvis.domain.settings.AssistantSettings
import uz.jarvis.domain.ui.UiObserver

/**
 * Builds the compact context the model receives.
 *
 * README §17, §28 and §55 all point the same way: send the minimum that makes
 * the next decision possible — not the whole screen, not the whole history, and
 * not memory the user never approved.
 */
class AgentContextBuilder(
    private val memoryProvider: suspend () -> List<MemoryEntry>,
    private val shortTermProvider: suspend (String) -> ShortTermContext?,
    private val maxMemoryEntries: Int = 12,
    private val maxScreenElements: Int = 40,
) {

    suspend fun memoryContext(settings: AssistantSettings): String? {
        val entries = memoryProvider()
            .filter { it.approved }
            .takeLast(maxMemoryEntries)
        if (entries.isEmpty()) return null
        return buildString {
            append("language=").append(settings.language.tag)
            append(" style=").append(settings.style.name.lowercase())
            append(" verbosity=").append(settings.verbosity.name.lowercase())
            appendLine()
            entries.forEach { entry ->
                append("- [").append(entry.kind.name.lowercase()).append("] ")
                appendLine(entry.content.take(200))
            }
        }.trim()
    }

    suspend fun conversationContext(conversationId: String): String? =
        shortTermProvider(conversationId)?.toPromptText()?.takeIf { it.isNotBlank() }

    suspend fun screenContext(uiObserver: UiObserver): String? {
        if (!uiObserver.isConnected) return null
        val snapshot = uiObserver.snapshot()
        if (snapshot.empty) return null
        return snapshot.toPromptText(maxElements = maxScreenElements)
    }
}
