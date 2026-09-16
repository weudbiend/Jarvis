package uz.jarvis.core.accessibility

import android.view.accessibility.AccessibilityNodeInfo
import uz.jarvis.domain.ui.UiElement

/**
 * Gives every element of the last snapshot a short, stable handle ("e7") that
 * the model can refer to in a follow-up tool call.
 *
 * Node references go stale as soon as the screen changes, so every index
 * carries a generation: acting on an element from an older snapshot is refused
 * rather than clicking whatever now sits in that position.
 */
class UiElementIndex {

    private var generation = 0L
    private var nodes: Map<String, AccessibilityNodeInfo> = emptyMap()
    private val lock = Any()

    fun publish(entries: List<Pair<UiElement, AccessibilityNodeInfo>>): Long = synchronized(lock) {
        generation++
        nodes = entries.associate { (element, node) -> element.id to node }
        generation
    }

    fun node(elementId: String): AccessibilityNodeInfo? = synchronized(lock) { nodes[elementId] }

    fun currentGeneration(): Long = synchronized(lock) { generation }

    fun clear() = synchronized(lock) {
        nodes = emptyMap()
    }

    companion object {
        fun idFor(position: Int): String = "e$position"
    }
}
