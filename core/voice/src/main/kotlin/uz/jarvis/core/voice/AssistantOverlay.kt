package uz.jarvis.core.voice

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The small panel JARVIS answers in when it is not the app in front.
 *
 * Being called by name while Telegram is open and then being dragged into a
 * full-screen assistant is not an assistant, it is an app — and it loses the
 * thing the user was looking at, which is usually the thing the request is
 * about. This is a window over that app instead: a line of state, whatever was
 * heard or said, a field to type in, and nothing else.
 *
 * Deliberately built from plain views rather than Compose. A ComposeView
 * outside an Activity needs lifecycle, saved-state and view-model owners
 * attached to it by hand, and getting any of them wrong is a crash at the
 * moment the user is being answered. There is nothing here that needs Compose.
 */
class AssistantOverlay(private val context: Context) {

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager

    private var root: LinearLayout? = null
    private var status: TextView? = null
    private var transcript: TextView? = null
    private var input: EditText? = null

    /**
     * Whether the panel currently holds the keyboard.
     *
     * It starts out not holding it, and that is the important part — see
     * [layoutParams].
     */
    private var focusable = false

    /** Whether the system will let us draw at all. */
    val isPermitted: Boolean
        get() = Settings.canDrawOverlays(context)

    val isShowing: Boolean get() = root != null

    /**
     * Puts the panel on screen, or does nothing if it is already there.
     *
     * @param onSubmit text the user typed into the panel.
     * @param onMicrophone the user asked to speak instead.
     * @param onDismiss the user closed the panel.
     */
    fun show(
        onSubmit: (String) -> Unit,
        onMicrophone: () -> Unit,
        onDismiss: () -> Unit,
    ) {
        if (root != null) return
        val manager = windowManager ?: return
        if (!isPermitted) return

        val view = buildView(onSubmit, onMicrophone, onDismiss)
        focusable = false
        runCatching { manager.addView(view, layoutParams(focusable = false)) }
            .onSuccess { root = view }
    }

    /** Updates what the panel says. Safe to call when it is not showing. */
    fun render(state: VoiceSessionState, messages: OverlayCopy) {
        val heard = state.partialTranscript.takeIf { it.isNotBlank() }
        status?.text = when {
            state.microphone == uz.jarvis.core.audio.MicrophoneState.LISTENING -> messages.listening
            state.phase == VoicePhase.THINKING -> messages.thinking
            state.phase == VoicePhase.ACTING -> messages.acting
            else -> messages.ready
        }
        transcript?.text = heard ?: state.lastReply.orEmpty()
        transcript?.visibility = if (transcript?.text.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    fun hide() {
        val view = root ?: return
        root = null
        status = null
        transcript = null
        input = null
        focusable = false
        runCatching { windowManager?.removeView(view) }
    }

    private fun buildView(
        onSubmit: (String) -> Unit,
        onMicrophone: () -> Unit,
        onDismiss: () -> Unit,
    ): LinearLayout {
        val padding = dp(16)

        val statusLine = TextView(context).apply {
            setTextColor(ACCENT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        val transcriptLine = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            visibility = View.GONE
            setPadding(0, dp(6), 0, 0)
        }
        val field = EditText(context).apply {
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#80FFFFFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEND
            background = null
            setPadding(0, dp(8), 0, dp(8))
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    text.toString().trim().takeIf { it.isNotEmpty() }?.let(onSubmit)
                    setText("")
                    releaseFocus()
                    true
                } else {
                    false
                }
            }
            // The window cannot be focused until something asks for it, and the
            // touch that lands here is that something.
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) takeFocus()
                false
            }
        }

        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(
                Button(context).apply {
                    text = MIC_LABEL
                    setOnClickListener {
                        releaseFocus()
                        onMicrophone()
                    }
                },
            )
            addView(
                Button(context).apply {
                    text = CLOSE_LABEL
                    setOnClickListener { onDismiss() }
                },
            )
        }

        status = statusLine
        transcript = transcriptLine
        input = field

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(Color.parseColor("#F21B1B1F"))
            }
            addView(statusLine)
            addView(transcriptLine)
            addView(field)
            addView(buttons)
        }
    }

    /**
     * A window at the bottom of the screen that takes the keyboard only while
     * the user is typing in it.
     *
     * FLAG_NOT_FOCUSABLE is what makes the panel safe to show over somebody
     * else's app. Without it the panel is the focused, active window the whole
     * time it is up — so `rootInActiveWindow` is the panel, `read_screen` comes
     * back with our own microphone and close buttons, and the agent looks for
     * Telegram's message field in JARVIS's own interface. It also takes the
     * keyboard away from the app underneath, which breaks typing there even when
     * nobody is typing here.
     *
     * The flag is dropped for as long as the user is in the text field
     * ([takeFocus]) and put back afterwards ([releaseFocus]), because a window
     * that never takes focus can never be typed into.
     */
    private fun layoutParams(focusable: Boolean) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        },
        if (focusable) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        } else {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        },
        android.graphics.PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.BOTTOM
        y = dp(24)
    }

    /**
     * Lets the panel hold the keyboard, because the user has touched the field.
     *
     * Touch still reaches a window that cannot take focus, which is what makes
     * this possible: the tap arrives, the window is re-added focusable, and the
     * field then asks for the keyboard itself.
     */
    private fun takeFocus() {
        val view = root ?: return
        val editor = input ?: return
        if (focusable) return
        focusable = true
        runCatching { windowManager?.updateViewLayout(view, layoutParams(focusable = true)) }
        view.post {
            editor.requestFocus()
            runCatching { inputMethods()?.showSoftInput(editor, 0) }
        }
    }

    /** Hands the keyboard back to the app underneath. */
    private fun releaseFocus() {
        val view = root ?: return
        if (!focusable) return
        focusable = false
        input?.let { editor ->
            runCatching { inputMethods()?.hideSoftInputFromWindow(editor.windowToken, 0) }
            editor.clearFocus()
        }
        runCatching { windowManager?.updateViewLayout(view, layoutParams(focusable = false)) }
    }

    private fun inputMethods(): InputMethodManager? =
        context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private companion object {
        val ACCENT: Int = Color.parseColor("#4FC3F7")

        // Symbols rather than words: the panel has no room for a label, and
        // these need no translation.
        const val MIC_LABEL = "🎤"
        const val CLOSE_LABEL = "✕"
    }
}

/** The four words the panel can show, already in the user's language. */
data class OverlayCopy(
    val ready: String,
    val listening: String,
    val thinking: String,
    val acting: String,
)
