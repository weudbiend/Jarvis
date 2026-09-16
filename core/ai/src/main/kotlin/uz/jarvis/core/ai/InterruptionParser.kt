package uz.jarvis.core.ai

/**
 * Recognises "stop" while JARVIS is talking or working (master instruction §67).
 *
 * The user must always be able to cut the assistant off, and that must not cost
 * a round trip to the model — so this is a local, deterministic check in the
 * three launch languages.
 */
object InterruptionParser {

    private val stopWords = setOf(
        // English
        "stop", "stop it", "cancel", "quiet", "shut up", "enough", "never mind",
        // Russian
        "стоп", "стой", "хватит", "отмена", "отмени", "тихо", "замолчи",
        // Uzbek
        "to'xta", "toxta", "to'xtat", "toxtat", "bo'ldi", "boldi", "bas", "jim",
    )

    fun isStopCommand(text: String): Boolean {
        val normalised = text.trim().lowercase().trim('.', '!', '?', ',')
        if (normalised.isEmpty()) return false
        // Only a bare stop counts: "stop the timer at 5" is a task, not an
        // interruption.
        return normalised in stopWords ||
            stopWords.any { word -> normalised == "jarvis $word" || normalised == "jarvis, $word" }
    }
}
