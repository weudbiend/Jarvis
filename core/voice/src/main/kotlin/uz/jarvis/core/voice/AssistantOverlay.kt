package uz.jarvis.core.voice

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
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
        runCatching { manager.addView(view, layoutParams()) }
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
                    true
                } else {
                    false
                }
            }
        }

        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(
                Button(context).apply {
                    text = MIC_LABEL
                    setOnClickListener { onMicrophone() }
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
     * A window at the bottom of the screen that does not steal focus from the
     * app behind it — until the user taps the field, which is what
     * FLAG_ALT_FOCUSABLE_IM leaves possible.
     */
    private fun layoutParams() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        },
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        android.graphics.PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.BOTTOM
        y = dp(24)
    }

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
