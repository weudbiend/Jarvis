package uz.jarvis.core.accessibility

import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import uz.jarvis.domain.automation.ProtocolStep

/**
 * Writes a command down by watching the user do it.
 *
 * Building an automation by hand means knowing, in advance, what will be on
 * each screen at each moment — and nobody knows that, including the person
 * whose phone it is. A command built by guessing failed on its third step
 * because Telegram has no search field until the magnifier is tapped, and
 * there was no way to know that from a form. The way out is not a prettier
 * form. It is to stop asking.
 *
 * So: press record, do the thing yourself, come back. Every tap and every
 * word typed arrives as a step, in the order it happened, aimed at what was
 * actually there. The magnifier records itself.
 *
 * What is recorded is deliberately coarse. A tap becomes "tap the thing that
 * says X", not "tap the pixel at 412,308": the first survives an app update
 * and a different phone, and the second does not. A node with nothing to
 * identify it by is dropped rather than guessed at, because a step nobody can
 * read is a step nobody can fix.
 */
object ActionRecorder {

    private val _steps = MutableStateFlow<List<ProtocolStep>>(emptyList())

    /** What has been recorded so far, in order. */
    val steps: StateFlow<List<ProtocolStep>> = _steps.asStateFlow()

    private val _recording = MutableStateFlow(false)
    val recording: StateFlow<Boolean> = _recording.asStateFlow()

    /**
     * True once the user has actually left JARVIS.
     *
     * Recording ends when they come back, and without this it would end on
     * the way out: the window that is in front when recording starts is ours.
     */
    @Volatile
    private var left = false

    @Volatile
    private var selfPackage: String? = null

    @Volatile
    private var appLabel: (String) -> String? = { null }

    /** The app the last recorded step was in, so a step is not added for every screen. */
    @Volatile
    private var currentPackage: String? = null

    /** The node the last typing went into, so a word is not a step per letter. */
    @Volatile
    private var typingInto: String? = null

    fun start(selfPackage: String?, appLabel: (String) -> String?) {
        this.selfPackage = selfPackage
        this.appLabel = appLabel
        left = false
        currentPackage = null
        typingInto = null
        _steps.value = emptyList()
        _recording.value = true
    }

    /** Stops and hands back what was recorded. */
    fun stop(): List<ProtocolStep> {
        _recording.value = false
        return _steps.value
    }

    /** Throws away a recording nobody wants to keep. */
    fun discard() {
        _recording.value = false
        _steps.value = emptyList()
    }

    /**
     * One accessibility event, turned into a step or ignored.
     *
     * Called from the service on its own thread, which is why everything here
     * is a volatile field and a value written whole rather than a list built
     * in place.
     */
    fun onEvent(event: AccessibilityEvent) {
        if (!_recording.value) return
        val package_ = event.packageName?.toString()

        if (package_ != null && package_ == selfPackage) {
            // Back in JARVIS. On the way out this is us being left; on the way
            // in it is the user saying they are done.
            if (left && event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) stop()
            return
        }
        if (package_ != null) left = true

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> recordApp(package_)
            AccessibilityEvent.TYPE_VIEW_CLICKED -> recordClick(event)
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> recordTyping(event)
            else -> Unit
        }
    }

    /**
     * Moving to another app is a step; moving between screens inside it is not.
     *
     * The user opens Telegram once; everything after that is Telegram showing
     * them different things, and a step for each of those would be a recording
     * nobody could read.
     */
    private fun recordApp(package_: String?) {
        if (package_ == null || package_ == currentPackage) return
        currentPackage = package_
        typingInto = null
        val label = appLabel(package_) ?: return
        add(ProtocolStep("open_app", mapOf("app_name" to label)))
    }

    private fun recordClick(event: AccessibilityEvent) {
        typingInto = null
        val target = identify(event) ?: return
        add(ProtocolStep("click_element", mapOf("text" to target)))
    }

    /**
     * A word typed is one step, not one step per letter.
     *
     * Text-changed events arrive on every keystroke, so the last one for a
     * given field replaces the ones before it.
     */
    private fun recordTyping(event: AccessibilityEvent) {
        val typed = event.text?.joinToString(" ")?.trim().orEmpty()
        if (typed.isEmpty()) return
        val field = identify(event) ?: FIELD_IN_FOCUS
        val step = ProtocolStep("type_text", mapOf("text" to typed))

        val steps = _steps.value
        if (typingInto == field && steps.isNotEmpty() && steps.last().tool == "type_text") {
            _steps.value = steps.dropLast(1) + step
        } else {
            typingInto = field
            _steps.value = steps + step
        }
    }

    /**
     * What to call the thing that was touched.
     *
     * In the order a person would recognise it: what is written on it, what it
     * is described as for a screen reader — which is how an icon with no text
     * says it is the search button — and only then the name the developer gave
     * it. Anything with none of those is not recorded at all.
     */
    private fun identify(event: AccessibilityEvent): String? {
        val written = event.text?.joinToString(" ")?.trim()?.takeIf { it.isNotEmpty() }
        if (written != null) return written.take(MAX_TARGET_LENGTH)

        val described = event.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        if (described != null) return described.take(MAX_TARGET_LENGTH)

        val node = runCatching { event.source }.getOrNull() ?: return null
        val nodeText = node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            ?: node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            ?: node.viewIdResourceName?.substringAfterLast('/')?.takeIf { it.isNotEmpty() }
        return nodeText?.take(MAX_TARGET_LENGTH)
    }

    private fun add(step: ProtocolStep) {
        val steps = _steps.value
        if (steps.size >= MAX_STEPS) return
        // The same tap twice in a row is the app redrawing, not the user
        // pressing twice.
        if (steps.lastOrNull() == step) return
        _steps.value = steps + step
    }

    /** What a recorded step means by "the field that is already open". */
    private const val FIELD_IN_FOCUS = ""

    /** A label is a handle, not a paragraph. */
    private const val MAX_TARGET_LENGTH = 60

    /**
     * A recording this long is somebody who forgot to come back.
     *
     * It stops growing rather than stopping, so what they did is still there
     * when they return.
     */
    private const val MAX_STEPS = 60
}
