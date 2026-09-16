package uz.jarvis.core.ai

import uz.jarvis.domain.assistant.ModelTier

/**
 * Picks the cheapest tier that can do the job (README §32).
 *
 * The decision is intentionally boring and explainable: local commands never
 * leave the device, screenshots force a vision model, and long or multi-clause
 * requests get the reasoning model.
 */
class ModelRouter(
    private val complexWordCount: Int = 12,
) {

    fun route(
        userMessage: String?,
        handledLocally: Boolean,
        involvesScreenshot: Boolean,
        stepIndex: Int,
    ): ModelTier = when {
        handledLocally -> ModelTier.LOCAL
        involvesScreenshot -> ModelTier.VISION
        // Once a plan is running, keep the reasoning model: it holds the thread.
        stepIndex > 0 -> ModelTier.REASONING
        userMessage == null -> ModelTier.REASONING
        isComplex(userMessage) -> ModelTier.REASONING
        else -> ModelTier.FAST
    }

    private fun isComplex(message: String): Boolean {
        val words = message.trim().split(WHITESPACE)
        if (words.size >= complexWordCount) return true
        return CHAINING_HINTS.any { hint -> message.contains(hint, ignoreCase = true) }
    }

    private companion object {
        val WHITESPACE = Regex("\\s+")

        /** Words that usually mean "more than one step", across the three launch languages. */
        val CHAINING_HINTS = listOf(
            "and then", "after that", "then", "compare", "summarize", "summarise", "find out", "why",
            "затем", "потом", "сравни", "найди и", "почему",
            "keyin", "so'ng", "solishtir", "nega",
        )
    }
}
