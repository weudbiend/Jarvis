package uz.jarvis.core.accessibility

import android.accessibilityservice.AccessibilityService
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import uz.jarvis.core.common.Clock
import uz.jarvis.core.common.Logger
import uz.jarvis.core.common.NoOpLogger
import uz.jarvis.core.common.Text
import uz.jarvis.domain.ui.UiElement
import uz.jarvis.domain.ui.UiObserver
import uz.jarvis.domain.ui.UiSnapshot

/**
 * The one place that talks to the accessibility tree (README §6.1).
 *
 * Element resolution follows the documented preference order — resource id,
 * content description, visible text, semantic structure — and only falls back
 * to coordinates when nothing semantic matches.
 */
class AccessibilityController(
    private val appLabelResolver: (String) -> String? = { null },
    private val logger: Logger = NoOpLogger,
    private val clock: Clock = Clock.SYSTEM,
) : UiObserver {

    private val index = UiElementIndex()

    override val isConnected: Boolean
        get() = JarvisAccessibilityService.Connection.current() != null

    private val service: AccessibilityService?
        get() = JarvisAccessibilityService.Connection.current()

    // ---------------------------------------------------------------- reading

    override suspend fun snapshot(): UiSnapshot {
        val active = service ?: return UiSnapshot.unavailable("Accessibility service is not running")
        val root = readableRoot(active)
            ?: return UiSnapshot.unavailable("No window is currently readable")

        val collected = mutableListOf<Pair<UiElement, AccessibilityNodeInfo>>()
        collect(root, depth = 0, out = collected)
        index.publish(collected)

        val packageName = root.packageName?.toString()
        return UiSnapshot(
            packageName = packageName,
            appLabel = packageName?.let(appLabelResolver),
            screenTitle = collected.firstOrNull { (element, _) ->
                element.className?.contains("TextView") == true && !element.label.isNullOrBlank()
            }?.first?.label,
            elements = collected.map { it.first },
            capturedAtEpochMillis = clock.nowEpochMillis(),
        )
    }

    /**
     * The tree of whatever is on screen, or null when nothing can be read.
     *
     * `rootInActiveWindow` is documented as the active window and behaves like
     * a snapshot of a moving target: during a transition, and for a while after
     * a large app is launched, it is simply null. Treating that as "no window
     * is readable" is what stopped every multi-step request one step in — the
     * agent opened Telegram, could not see it, and had nothing to plan with.
     *
     * So it is asked more than once, and when it still will not answer the
     * service's window list is used instead. The list is the more reliable
     * source of the two; it is only second here because it costs more to walk.
     */
    private suspend fun readableRoot(active: AccessibilityService): AccessibilityNodeInfo? {
        repeat(ROOT_ATTEMPTS) { attempt ->
            active.rootInActiveWindow?.let { return it }
            rootFromWindows(active)?.let { return it }
            if (attempt < ROOT_ATTEMPTS - 1) delay(ROOT_RETRY_MILLIS)
        }
        return null
    }

    /**
     * The root of the focused window, or of the frontmost application window.
     *
     * Vendor builds keep overlays, the status bar and the navigation bar in this
     * list, and any of them can hold focus for a moment. An application window
     * is what the agent is trying to look at, so that is preferred over whatever
     * happens to be focused when nothing else is available.
     */
    private fun rootFromWindows(active: AccessibilityService): AccessibilityNodeInfo? {
        val windows = runCatching { active.windows }.getOrNull().orEmpty()
        if (windows.isEmpty()) return null

        val applications = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        return applications.firstOrNull { it.isFocused }?.root
            ?: applications.firstOrNull()?.root
            ?: windows.firstOrNull { it.isFocused }?.root
    }

    override suspend fun awaitScreenChange(timeoutMillis: Long): Boolean {
        if (!isConnected) return false
        return withTimeoutOrNull(timeoutMillis) {
            JarvisAccessibilityService.Connection.foregroundPackage.first()
            true
        } ?: false
    }

    /**
     * Walks the tree breadth-first, keeping only nodes that carry meaning:
     * something interactive, or something with a label. A full dump would be
     * both useless to the model and expensive (README §17).
     */
    private fun collect(
        root: AccessibilityNodeInfo,
        depth: Int,
        out: MutableList<Pair<UiElement, AccessibilityNodeInfo>>,
    ) {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.addLast(root to depth)

        while (queue.isNotEmpty() && out.size < MAX_ELEMENTS) {
            val (node, nodeDepth) = queue.removeFirst()
            if (nodeDepth > MAX_DEPTH) continue

            if (node.isVisibleToUser && isInteresting(node)) {
                out += toElement(node, out.size) to node
            }
            for (childIndex in 0 until node.childCount) {
                node.getChild(childIndex)?.let { child -> queue.addLast(child to nodeDepth + 1) }
            }
        }
    }

    private fun isInteresting(node: AccessibilityNodeInfo): Boolean {
        val hasLabel = !node.text.isNullOrBlank() || !node.contentDescription.isNullOrBlank()
        return node.isClickable || node.isLongClickable || node.isEditable || node.isScrollable || hasLabel
    }

    private fun toElement(node: AccessibilityNodeInfo, position: Int): UiElement {
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        return UiElement(
            id = UiElementIndex.idFor(position),
            resourceId = node.viewIdResourceName,
            contentDescription = node.contentDescription?.toString(),
            text = node.text?.toString(),
            className = node.className?.toString(),
            clickable = node.isClickable,
            longClickable = node.isLongClickable,
            editable = node.isEditable,
            scrollable = node.isScrollable,
            checked = if (node.isCheckable) node.isChecked else null,
            enabled = node.isEnabled,
            focused = node.isFocused,
            bounds = UiElement.Bounds(bounds.left, bounds.top, bounds.right, bounds.bottom),
        )
    }

    // ---------------------------------------------------------------- finding

    /**
     * Resolves what the model asked for.
     *
     * @param elementId handle from the most recent snapshot, when the model has one.
     * @param query free text to match against resource id, description or text.
     */
    suspend fun resolve(elementId: String?, query: String?): ResolveResult {
        if (elementId != null) {
            val node = index.node(elementId)
                ?: return ResolveResult.Stale("Element '$elementId' is from an older screen")
            return if (node.refresh()) ResolveResult.Found(node) else {
                ResolveResult.Stale("Element '$elementId' is no longer on screen")
            }
        }
        if (query.isNullOrBlank()) return ResolveResult.NotFound("No element or text was given")

        val active = service ?: return ResolveResult.NotFound("Accessibility service is not running")
        val root = readableRoot(active) ?: return ResolveResult.NotFound("No readable window")

        // 1. Exact resource id (the most stable handle Android offers).
        root.findAccessibilityNodeInfosByViewId(query).firstOrNull()?.let { node ->
            return ResolveResult.Found(node)
        }

        val candidates = mutableListOf<Pair<AccessibilityNodeInfo, Double>>()
        val queue = ArrayDeque<AccessibilityNodeInfo>().apply { addLast(root) }
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isVisibleToUser) {
                score(node, query)?.let { score -> candidates += node to score }
            }
            for (childIndex in 0 until node.childCount) {
                node.getChild(childIndex)?.let(queue::addLast)
            }
        }

        val best = candidates.maxByOrNull { it.second }
            ?: return ResolveResult.NotFound("Nothing on screen matches \"$query\"")
        if (best.second < MIN_MATCH_SCORE) {
            return ResolveResult.NotFound("Nothing on screen clearly matches \"$query\"")
        }
        return ResolveResult.Found(best.first)
    }

    /** Scores a node against a query using the README's preference order. */
    private fun score(node: AccessibilityNodeInfo, query: String): Double? {
        val resourceScore = node.viewIdResourceName
            ?.substringAfterLast('/')
            ?.let { Text.similarity(it, query) * RESOURCE_ID_WEIGHT }
        val descriptionScore = node.contentDescription
            ?.toString()
            ?.let { Text.similarity(it, query) * CONTENT_DESCRIPTION_WEIGHT }
        val textScore = node.text?.toString()?.let { Text.similarity(it, query) * TEXT_WEIGHT }
        val best = listOfNotNull(resourceScore, descriptionScore, textScore).maxOrNull() ?: return null
        // An actionable node beats a label with the same words.
        val actionableBonus = if (node.isClickable || node.isEditable) ACTIONABLE_BONUS else 0.0
        return best + actionableBonus
    }

    // ----------------------------------------------------------------- acting

    suspend fun click(node: AccessibilityNodeInfo): Boolean =
        performOnSelfOrAncestor(node, AccessibilityNodeInfo.ACTION_CLICK) { it.isClickable }

    suspend fun longClick(node: AccessibilityNodeInfo): Boolean =
        performOnSelfOrAncestor(node, AccessibilityNodeInfo.ACTION_LONG_CLICK) { it.isLongClickable }

    /**
     * Types into a field. Prefers the semantic SET_TEXT action; a node that
     * cannot take it is reported as a failure rather than faked with gestures.
     */
    fun setText(node: AccessibilityNodeInfo, text: String): Boolean {
        if (!node.isEditable) return false
        val arguments = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
    }

    /**
     * Presses the keyboard's action key on a text field — Search, Send, Go,
     * whichever the field declares.
     *
     * Typing into a search box does nothing on its own in most apps; the results
     * appear when the field is submitted. Without this the agent could type a
     * contact's name and then had no way to act on it, so every request that
     * needed a search stopped one step in.
     *
     * ACTION_IME_ENTER arrived in API 30. Below that, and on a field that
     * refuses it, this reports false rather than faking a key event — the agent
     * can then tap a visible search button instead, which is what it should do
     * anyway when there is one.
     */
    fun pressEnter(node: AccessibilityNodeInfo): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    /** Scrolls the nearest scrollable container. */
    fun scroll(direction: ScrollDirection): Boolean {
        val active = service ?: return false
        val root = active.rootInActiveWindow ?: rootFromWindows(active) ?: return false
        val scrollable = findScrollable(root) ?: return false
        val action = when (direction) {
            ScrollDirection.DOWN, ScrollDirection.RIGHT -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            ScrollDirection.UP, ScrollDirection.LEFT -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        return scrollable.performAction(action)
    }

    /**
     * Gesture swipe — the coordinate-based last resort of README §53, used when
     * no scrollable node exposes a scroll action.
     */
    fun swipe(
        fromX: Int,
        fromY: Int,
        toX: Int,
        toY: Int,
        durationMillis: Long = DEFAULT_GESTURE_MILLIS,
    ): Boolean {
        val active = service ?: return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val path = Path().apply {
            moveTo(fromX.toFloat(), fromY.toFloat())
            lineTo(toX.toFloat(), toY.toFloat())
        }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, durationMillis))
            .build()
        return active.dispatchGesture(gesture, null, null)
    }

    fun pressBack(): Boolean = globalAction(AccessibilityService.GLOBAL_ACTION_BACK)

    fun pressHome(): Boolean = globalAction(AccessibilityService.GLOBAL_ACTION_HOME)

    fun pressRecents(): Boolean = globalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)

    /** Screenshots need API 30+; older devices are told so honestly (README §39). */
    val canTakeScreenshot: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    fun globalAction(action: Int): Boolean {
        val active = service ?: return false
        return active.performGlobalAction(action)
    }

    private suspend fun performOnSelfOrAncestor(
        node: AccessibilityNodeInfo,
        action: Int,
        predicate: (AccessibilityNodeInfo) -> Boolean,
    ): Boolean {
        var current: AccessibilityNodeInfo? = node
        var hops = 0
        while (current != null && hops < MAX_ANCESTOR_HOPS) {
            if (predicate(current) && current.performAction(action)) {
                // Give the UI a moment before anyone observes the result.
                delay(POST_ACTION_SETTLE_MILLIS)
                return true
            }
            current = current.parent
            hops++
        }
        logger.debug(TAG, "No actionable node found for action=$action")
        return false
    }

    private fun findScrollable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>().apply { addLast(root) }
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isScrollable && node.isVisibleToUser) return node
            for (childIndex in 0 until node.childCount) {
                node.getChild(childIndex)?.let(queue::addLast)
            }
        }
        return null
    }

    sealed interface ResolveResult {
        data class Found(val node: AccessibilityNodeInfo) : ResolveResult
        data class Stale(val reason: String) : ResolveResult
        data class NotFound(val reason: String) : ResolveResult
    }

    enum class ScrollDirection { UP, DOWN, LEFT, RIGHT }

    private companion object {
        const val TAG = "AccessibilityController"
        const val MAX_ELEMENTS = 80
        const val MAX_DEPTH = 40
        const val MAX_ANCESTOR_HOPS = 5
        const val POST_ACTION_SETTLE_MILLIS = 350L

        /** How many times to ask for a readable window before giving up. */
        const val ROOT_ATTEMPTS = 4
        const val ROOT_RETRY_MILLIS = 250L
        const val DEFAULT_GESTURE_MILLIS = 250L
        const val MIN_MATCH_SCORE = 0.55
        const val RESOURCE_ID_WEIGHT = 1.0
        const val CONTENT_DESCRIPTION_WEIGHT = 0.95
        const val TEXT_WEIGHT = 0.9
        const val ACTIONABLE_BONUS = 0.1
    }
}
