package uz.jarvis.core.memory

import uz.jarvis.domain.memory.ShortTermContext

/**
 * The working context of the current conversation (README §26 short-term memory).
 *
 * It keeps only the last few turns and the active app/task, because README §28
 * is explicit that the whole history must not be shipped to the model on every
 * request.
 */
class ShortTermMemory(private val maxTurns: Int = 8) {

    private val conversations = mutableMapOf<String, MutableList<String>>()
    private val activeApps = mutableMapOf<String, String>()
    private val activeTasks = mutableMapOf<String, String>()
    private val lock = Any()

    fun recordUserTurn(conversationId: String, text: String) = append(conversationId, "user: ${text.trim()}")

    fun recordAssistantTurn(conversationId: String, text: String) =
        append(conversationId, "jarvis: ${text.trim()}")

    /** "Find Aziz" only makes sense if we remember Telegram is open (README §28). */
    fun setActiveApp(conversationId: String, appLabel: String?) = synchronized(lock) {
        if (appLabel == null) activeApps.remove(conversationId) else activeApps[conversationId] = appLabel
    }

    fun setActiveTask(conversationId: String, task: String?) = synchronized(lock) {
        if (task == null) activeTasks.remove(conversationId) else activeTasks[conversationId] = task
    }

    fun context(conversationId: String): ShortTermContext? = synchronized(lock) {
        val turns = conversations[conversationId] ?: return null
        ShortTermContext(
            conversationId = conversationId,
            recentTurns = turns.toList(),
            activeApp = activeApps[conversationId],
            activeTask = activeTasks[conversationId],
        )
    }

    fun clear(conversationId: String) = synchronized(lock) {
        conversations.remove(conversationId)
        activeApps.remove(conversationId)
        activeTasks.remove(conversationId)
        Unit
    }

    fun clearAll() = synchronized(lock) {
        conversations.clear()
        activeApps.clear()
        activeTasks.clear()
    }

    private fun append(conversationId: String, line: String) = synchronized(lock) {
        val turns = conversations.getOrPut(conversationId) { mutableListOf() }
        turns += line
        while (turns.size > maxTurns) turns.removeAt(0)
        Unit
    }
}
