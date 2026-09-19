package uz.jarvis.core.ai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import uz.jarvis.core.common.Text

/**
 * A condition the model attaches to a step of its own plan.
 *
 * This exists to answer one question: how does a single answer cope with a
 * screen nobody has seen yet? "Open Telegram, find Мама, write to her" is a
 * plan anybody can write in advance — except that Telegram may open inside
 * somebody else's chat, and then the first thing to do is go back. Reacting to
 * that costs a whole extra call to the provider; deciding it in advance costs
 * nothing, and the model is perfectly capable of saying so:
 *
 *     press_back            { "unless_screen_has": "Чаты" }
 *     click_element         { "text": "Мама" }
 *
 * The device checks the condition against the screen in front of it at the
 * moment the step comes round, and skips the step when it does not hold. No
 * model call, no round trip — and the condition was written by the model for
 * this request rather than by us for every request, which is the difference
 * between an assistant that plans and a macro that repeats.
 *
 * Two keys, both optional, on any tool call:
 *  - `when_screen_has`: run this step only if the screen says this;
 *  - `unless_screen_has`: skip this step if the screen says this.
 *
 * They are matched against everything the screen reads out — its app, its
 * title and the label of every element on it — and are deliberately forgiving
 * about case and punctuation, because the model is quoting from memory of a
 * screen it saw one step ago.
 */
data class StepGuard(
    /** Run only when the screen contains this. */
    val required: String?,
    /** Skip when the screen contains this. */
    val forbidden: String?,
) {

    /** Whether the step should run against this screen. */
    fun allows(screenText: String): Boolean {
        val screen = Text.normalise(screenText)
        required?.let { if (!screen.contains(Text.normalise(it))) return false }
        forbidden?.let { if (screen.contains(Text.normalise(it))) return false }
        return true
    }

    /** Why the step was skipped, for the model to read. */
    fun explain(): String = when {
        required != null && forbidden != null ->
            "the screen does not say \"$required\", or it says \"$forbidden\""
        required != null -> "the screen does not say \"$required\""
        else -> "the screen already says \"$forbidden\""
    }

    companion object {
        const val REQUIRED = "when_screen_has"
        const val FORBIDDEN = "unless_screen_has"

        /** The guard on this call, or null when it carries none. */
        fun from(arguments: JsonObject): StepGuard? {
            val required = arguments.string(REQUIRED)
            val forbidden = arguments.string(FORBIDDEN)
            if (required == null && forbidden == null) return null
            return StepGuard(required, forbidden)
        }

        /**
         * The call's own arguments, without the guard.
         *
         * The tools know nothing about conditions — they take a target and act
         * — and handing one an argument it has never heard of is how a valid
         * plan turns into "invalid arguments".
         */
        fun strip(arguments: JsonObject): JsonObject =
            JsonObject(arguments.filterKeys { it != REQUIRED && it != FORBIDDEN })

        private fun JsonObject.string(key: String): String? =
            (this[key] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }
    }
}
