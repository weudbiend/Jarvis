package uz.jarvis.core.tools

import uz.jarvis.domain.settings.ConfirmationLevel
import uz.jarvis.domain.tool.ToolSensitivity
import uz.jarvis.domain.tool.ToolSpec

/**
 * Decides whether an action needs an explicit yes before it runs.
 *
 * README §22 wants autonomy for harmless steps and README §23 wants
 * confirmation for consequential ones; CRITICAL tools are confirmed no matter
 * what the user configured.
 */
class ConfirmationPolicy(private val level: () -> ConfirmationLevel) {

    fun requiresConfirmation(spec: ToolSpec): Boolean {
        if (spec.alwaysRequiresConfirmation) return true
        return when (level()) {
            ConfirmationLevel.EVERYTHING -> !spec.readOnly
            ConfirmationLevel.ELEVATED_AND_ABOVE -> spec.sensitivity != ToolSensitivity.ROUTINE
            ConfirmationLevel.CRITICAL_ONLY -> spec.sensitivity == ToolSensitivity.CRITICAL
        }
    }

    /**
     * Describes what is about to happen, naming the action and its arguments.
     *
     * It deliberately stops short of asking the question: the voice and UI layers
     * wrap this in a localised "…. Confirm?" template, so the engine holds no
     * English prose (§42).
     */
    fun describe(spec: ToolSpec, arguments: Map<String, Any?>): String {
        val details = spec.parameters
            .mapNotNull { parameter ->
                arguments[parameter.name]?.let { value -> "${parameter.name}: $value" }
            }
            .joinToString(", ")
        return if (details.isBlank()) spec.description else "${spec.description} ($details)"
    }
}

/**
 * Interprets the user's answer to a confirmation prompt.
 *
 * Silence is not consent and neither is unrelated speech (README §23), so
 * anything that is not a recognised affirmative counts as "not confirmed".
 */
object ConfirmationParser {

    /**
     * What a UI button sends instead of a spoken word, so a tap never depends on
     * which language the parser happens to recognise.
     */
    const val CANONICAL_YES = "yes"
    const val CANONICAL_NO = "no"

    private val affirmative = setOf(
        // English
        "yes", "yeah", "yep", "confirm", "confirmed", "do it", "go ahead", "ok", "okay", "sure",
        // Russian
        "да", "подтверждаю", "подтверди", "давай", "хорошо",
        // Uzbek
        "ha", "tasdiqlayman", "tasdiqla", "mayli", "bo'ldi", "boldi",
    )

    private val negative = setOf(
        "no", "nope", "cancel", "stop", "don't", "dont", "abort",
        "нет", "отмена", "отмени", "стоп",
        "yo'q", "yoq", "bekor", "to'xta", "toxta",
    )

    fun parse(answer: String): ConfirmationAnswer {
        val normalised = answer.trim().lowercase().trim('.', '!', '?', ',')
        return when {
            normalised.isEmpty() -> ConfirmationAnswer.UNCLEAR
            affirmative.any { normalised == it || normalised.startsWith("$it ") } -> ConfirmationAnswer.CONFIRMED
            negative.any { normalised == it || normalised.startsWith("$it ") } -> ConfirmationAnswer.DECLINED
            else -> ConfirmationAnswer.UNCLEAR
        }
    }
}

enum class ConfirmationAnswer { CONFIRMED, DECLINED, UNCLEAR }
