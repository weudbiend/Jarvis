package uz.jarvis.core.accessibility

import android.accessibilityservice.AccessibilityService
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    /**
     * JARVIS's own package, so that the agent never reads JARVIS.
     *
     * The answer panel is drawn over the app the user is looking at, and it is
     * a window like any other — without this the tree that comes back is the
     * panel's own text field and buttons instead of the app underneath it.
     * See [ForegroundWindow].
     */
    private val selfPackage: String? = null,
) : UiObserver {

    private val index = UiElementIndex()

    override val isConnected: Boolean
        get() = JarvisAccessibilityService.Connection.current() != null

    private val service: AccessibilityService?
        get() = JarvisAccessibilityService.Connection.current()

    // ---------------------------------------------------------------- reading

    /**
     * How many reads in a row have come back with nothing.
     *
     * A service that is bound and hands over no content is a real state on
     * this hardware, and it is invisible from the settings screen: the switch
     * says "granted", the service object exists, and every look at the screen
     * answers nothing. The agent then drives blind — it opens an app, cannot
     * see it, opens it again — which is exactly what a phone full of "he has no
     * brains" looks like from the outside.
     */
    @Volatile
    private var blindReads: Int = 0

    private val blindState = MutableStateFlow(false)

    /**
     * True when the service is bound but has stopped handing over the screen.
     *
     * A flow, because the screens that need to say so are watching: being told
     * "turn it off and on again" is the difference between a phone that works
     * and an evening spent on a settings page that already says "granted".
     */
    val isBlind: StateFlow<Boolean> = blindState.asStateFlow()

    override suspend fun snapshot(): UiSnapshot {
        val active = service ?: return UiSnapshot.unavailable(SERVICE_NOT_RUNNING)
        val root = readableRoot(active) ?: run {
            blindReads++
            val blind = blindReads >= BLIND_AFTER
            blindState.value = blind
            logger.warn(TAG, "Nothing readable (${blindReads}x): ${describeWindows(active)}")
            return UiSnapshot.unavailable(if (blind) SERVICE_IS_BLIND else "No window is currently readable")
        }
        blindReads = 0
        blindState.value = false

        val collected = mutableListOf<Pair<UiElement, AccessibilityNodeInfo>>()
        collect(root, depth = 0, out = collected)
        index.publish(collected)

        val packageName = root.packageName?.toString()
        return UiSnapshot(
            packageName = packageName,
            appLabel = packageName?.let(appLabelResolver),
            screenTitle = titleOf(active, collected),
            elements = collected.map { it.first },
            capturedAtEpochMillis = clock.nowEpochMillis(),
        )
    }

    /**
     * The name of the screen, or null when there is nothing trustworthy to call it.
     *
     * This used to be "the first text on the screen with words in it", and that
     * is how a Telegram search screen showing the user's own chats came back
     * titled "Глобальный поиск" — the heading of a section further down. The
     * model read that as "the wrong tab is open", tapped the tab again, got the
     * same title, and went round twenty times with the chat it wanted listed
     * three lines above.
     *
     * A title is a heading, or it is at the top of the screen and not something
     * you press. Anything else is a label in the page, and a wrong name is worse
     * than none: the model believes it.
     */
    private fun titleOf(
        active: AccessibilityService,
        collected: List<Pair<UiElement, AccessibilityNodeInfo>>,
    ): String? {
        val heading = collected.firstOrNull { (_, node) ->
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && node.isHeading
        }
        if (heading != null) return heading.first.label

        val topOfScreen = active.resources.displayMetrics.heightPixels * TITLE_BAND / 100
        return collected.firstOrNull { (element, _) ->
            val top = element.bounds?.top ?: return@firstOrNull false
            top in 0..topOfScreen && !element.clickable && !element.editable &&
                !element.label.isNullOrBlank()
        }?.first?.label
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
     *
     * Neither source is trusted when it points at JARVIS. The answer panel sits
     * over the app the user is looking at and takes the active window with it
     * when the user touches its text field, so "the active window" is us and
     * the screen the request is about is the one behind. [ForegroundWindow] picks
     * somebody else's window wherever there is one.
     */
    private suspend fun readableRoot(active: AccessibilityService): AccessibilityNodeInfo? {
        repeat(ROOT_ATTEMPTS) { attempt ->
            readableRootNow(active)?.let { return it }
            if (attempt < ROOT_ATTEMPTS - 1) delay(ROOT_RETRY_MILLIS)
        }
        // Nothing but JARVIS is readable after a second of asking. Reading our
        // own screen, and saying it is ours, beats reporting the screen
        // unreadable: the model knows what its own window in front means, and
        // "I cannot see anything" ends the request.
        return active.rootInActiveWindow
    }

    /**
     * One look at the screen, without waiting for an app that may be starting.
     */
    private fun readableRootNow(active: AccessibilityService): AccessibilityNodeInfo? {
        active.rootInActiveWindow?.takeIf { !isOurs(it) }?.let { return it }
        return rootFromWindows(active)
    }

    /**
     * The root of the frontmost window that is not ours, or of our own app when
     * that is genuinely the screen.
     *
     * The distinction matters. Our activity being the only application window
     * means the user is in JARVIS and that is the screen — read it. Only our
     * *panel* being there means the app we just launched has not drawn yet, and
     * the honest answer is "nothing to read yet" so that the caller waits
     * instead of describing our own buttons back to the user.
     */
    private fun rootFromWindows(active: AccessibilityService): AccessibilityNodeInfo? {
        val windows = runCatching { active.windows }.getOrNull().orEmpty()
        if (windows.isEmpty()) return null

        /*
         * Only windows we can actually read are candidates.
         *
         * getRoot() returns null routinely — the status bar, a window mid
         * transition, one the system will not hand over. Such a window was
         * still being offered as the answer, and picking it meant returning
         * nothing: "No window is currently readable" while Telegram was open
         * and readable one place further down the list. Every screen read in a
         * request failed that way, so nothing after the first step could work.
         *
         * The root is fetched once per window anyway, because the package name
         * lives on it and not on the window, and because it is what we return.
         */
        val roots = windows.map { window -> runCatching { window.root }.getOrNull() }
        val candidates = windows.mapIndexedNotNull { position, window ->
            val root = roots[position] ?: return@mapIndexedNotNull null
            ForegroundWindow.Candidate(
                index = position,
                isApplication = window.type == AccessibilityWindowInfo.TYPE_APPLICATION,
                isActive = window.isActive,
                isFocused = window.isFocused,
                packageName = root.packageName?.toString(),
            )
        }

        val chosen = ForegroundWindow.choose(candidates, selfPackage)
            ?: ForegroundWindow.ownApplication(candidates, selfPackage)
            ?: return null
        return roots[chosen.index]
    }

    /**
     * What the service actually returned, for the log.
     *
     * Two rounds of this were spent guessing between "the window list is empty"
     * and "the windows are there but will not open", which have different
     * causes and different fixes. The phone can simply say which it is.
     */
    private fun describeWindows(active: AccessibilityService): String {
        val activeRoot = runCatching { active.rootInActiveWindow }.getOrNull()
        val windows = runCatching { active.windows }.getOrNull()
            ?: return "windows unavailable, rootInActiveWindow=${activeRoot?.packageName ?: "null"}"
        if (windows.isEmpty()) {
            return "no windows at all, rootInActiveWindow=${activeRoot?.packageName ?: "null"}"
        }
        val described = windows.joinToString("; ") { window ->
            val root = runCatching { window.root }.getOrNull()
            val type = when (window.type) {
                AccessibilityWindowInfo.TYPE_APPLICATION -> "app"
                AccessibilityWindowInfo.TYPE_SYSTEM -> "system"
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> "keyboard"
                else -> "type${window.type}"
            }
            val marks = buildString {
                if (window.isActive) append("+active")
                if (window.isFocused) append("+focused")
            }
            "$type$marks ${root?.packageName ?: "root=null"}"
        }
        return "${windows.size} windows [$described], rootInActiveWindow=${activeRoot?.packageName ?: "null"}"
    }

    private fun isOurs(node: AccessibilityNodeInfo): Boolean =
        selfPackage != null && node.packageName?.toString() == selfPackage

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
            selected = node.isSelected,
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

        val active = service ?: return ResolveResult.NotFound(SERVICE_NOT_RUNNING)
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
        performOnSelfOrAncestor(node, AccessibilityNodeInfo.ACTION_CLICK) { it.isClickable } ||
            tap(node, LONG_PRESS_MILLIS / 6)

    suspend fun longClick(node: AccessibilityNodeInfo): Boolean =
        performOnSelfOrAncestor(node, AccessibilityNodeInfo.ACTION_LONG_CLICK) { it.isLongClickable } ||
            tap(node, LONG_PRESS_MILLIS)

    /**
     * Touches the middle of a node, the way a finger would.
     *
     * This is what makes half the apps on a phone usable at all. A great many
     * lists are drawn by one custom view per row with the touch handling in the
     * list above it, so the row itself is not marked clickable and neither is
     * anything above it that ACTION_CLICK would reach. Telegram's chat list is
     * one: asked to open the chat with "Мама", JARVIS found the row, sent
     * ACTION_CLICK, got "no actionable node found" five ancestors up, tried
     * twice more and gave up — three times in one request, with the right row
     * under its hand the whole time.
     *
     * So when the semantic action has no owner, the gesture is dispatched at the
     * row's own coordinates. README §53 calls coordinates the last resort, and
     * that is exactly what this is: only after ACTION_CLICK has failed.
     */
    private suspend fun tap(node: AccessibilityNodeInfo, durationMillis: Long): Boolean {
        val active = service ?: return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false

        val bounds = Rect().also { node.getBoundsInScreen(it) }
        if (bounds.isEmpty) {
            logger.debug(TAG, "Nothing to tap: the element has no bounds on screen")
            return false
        }
        val metrics = active.resources.displayMetrics
        // A row can hang off the edge of the screen; its centre then is not a
        // point a finger could reach, and the gesture is rejected outright.
        val x = bounds.exactCenterX().coerceIn(1f, (metrics.widthPixels - 1).toFloat())
        val y = bounds.exactCenterY().coerceIn(1f, (metrics.heightPixels - 1).toFloat())

        val path = Path().apply { moveTo(x, y) }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(
                android.accessibilityservice.GestureDescription.StrokeDescription(
                    path,
                    0,
                    durationMillis,
                ),
            )
            .build()
        val dispatched = runCatching { active.dispatchGesture(gesture, null, null) }.getOrDefault(false)
        logger.debug(TAG, "Tapped at ${x.toInt()},${y.toInt()} dispatched=$dispatched")
        if (dispatched) delay(durationMillis + POST_ACTION_SETTLE_MILLIS)
        return dispatched
    }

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

    /**
     * Scrolls the nearest scrollable container, and waits for it to arrive.
     *
     * The wait is the point. Without it a caller that scrolls and then reads is
     * reading the screen it just left: scroll_to_text got through twelve scrolls
     * of a chat list in four hundred milliseconds, saw the same rows every time,
     * and reported that "мама" was not in a list whose second row was Мама.
     */
    suspend fun scroll(direction: ScrollDirection): Boolean {
        val active = service ?: return false
        val root = readableRootNow(active) ?: return false
        val scrollable = findScrollable(root) ?: return false
        val action = when (direction) {
            ScrollDirection.DOWN, ScrollDirection.RIGHT -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            ScrollDirection.UP, ScrollDirection.LEFT -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        if (!scrollable.performAction(action)) return false
        delay(SCROLL_SETTLE_MILLIS)
        return true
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

        /**
         * What to say when the service is not there.
         *
         * "Not running" and "not granted" are different problems with different
         * remedies, and the phone that sent this in had the switch on: Android
         * had stopped the service after an app update, which several vendors do
         * and none of them mention. The assistant used to report that as "the
         * user has not given me access to the screen", which sends somebody to a
         * settings page that already says what they want it to say.
         */
        const val SERVICE_NOT_RUNNING = "JARVIS cannot see or touch the screen: its accessibility service is not running. If the switch is already on in Android settings, Android has stopped the service — this happens after an app update on some phones — and the user must turn it off and on again in Settings, Accessibility, JARVIS. Say that; do not report it as a permission the user has not granted."
        /**
         * The service is bound, and hands over nothing.
         *
         * A phone came back with every read failing and every permission
         * showing as granted: the switch was on, the service object existed,
         * and not one window would open. The agent opened Telegram, could not
         * see it, opened it again, and spent the whole request that way — which
         * from the outside is an assistant with no judgement rather than an
         * assistant with no eyes. It is worth its own sentence, and the remedy
         * is the same one Android never mentions.
         */
        const val SERVICE_IS_BLIND = "The accessibility service is running but Android is handing over no screen content at all — every window comes back empty. Nothing on the screen can be read or tapped until the user turns JARVIS off and on again in Settings, Accessibility (on some phones this happens after every app update). Tell them that in one sentence, and do not keep trying."

        /** Reads in a row with nothing in them before we call it blindness. */
        const val BLIND_AFTER = 2

        const val MAX_ELEMENTS = 80
        const val MAX_DEPTH = 40
        const val MAX_ANCESTOR_HOPS = 5
        const val POST_ACTION_SETTLE_MILLIS = 250L

        /** How long a list takes to finish moving before it is worth reading. */
        const val SCROLL_SETTLE_MILLIS = 350L

        /** How far down the screen something can be and still be its title, in percent. */
        const val TITLE_BAND = 15

        /** Long enough to register as a press and hold. */
        const val LONG_PRESS_MILLIS = 600L

        /** How many times to ask for a readable window before giving up. */
        const val ROOT_ATTEMPTS = 4
        const val ROOT_RETRY_MILLIS = 180L
        const val DEFAULT_GESTURE_MILLIS = 250L
        const val MIN_MATCH_SCORE = 0.55
        const val RESOURCE_ID_WEIGHT = 1.0
        const val CONTENT_DESCRIPTION_WEIGHT = 0.95
        const val TEXT_WEIGHT = 0.9
        const val ACTIONABLE_BONUS = 0.1
    }
}
