package uz.jarvis.core.ai

import uz.jarvis.domain.assistant.ModelTier

/**
 * Picks the tier that can do the job (README §32).
 *
 * The rule used to be "short means easy": anything under a dozen words got the
 * cheap model. Length turned out to predict nothing. "открой телеграм и напиши
 * Азизу что я опаздываю" is seven words and needs a plan; "привет" is one word
 * and needs none. What the rule reliably did was hand every real command — they
 * are nearly all short — to the weakest model available, and a command
 * understood wrongly costs another turn, another round of tool calls, and the
 * user's confidence, which is worth more than the token difference.
 *
 * So the default is inverted. Anything that might be a request to do something
 * gets the reasoning model. The cheap model keeps what it is actually good at:
 * greetings, thanks, and the other short social turns that have no consequences
 * if answered plainly.
 */
class ModelRouter {

    fun route(
        userMessage: String?,
        handledLocally: Boolean,
        involvesScreenshot: Boolean,
        stepIndex: Int,
        /** True when the recogniser offered more than one reading of the utterance. */
        transcriptAmbiguous: Boolean = false,
        /**
         * True once something in this turn has gone wrong.
         *
         * Being cheap is for steps that are going to plan. The moment one does
         * not — a tap that found nothing, a screen that is not what was
         * expected — the turn needs judgement again, and it keeps it for the
         * rest of the turn rather than flipping back and forth.
         */
        recovering: Boolean = false,
    ): ModelTier = when {
        handledLocally -> ModelTier.LOCAL
        involvesScreenshot -> ModelTier.VISION
        /*
         * Carrying out a plan is not the same work as making one.
         *
         * The first step is the hard one: it has to understand a sentence that
         * came through a speech recogniser and decide what the whole turn will
         * do. Everything after it is "here is the screen, here is the plan,
         * take the next step" — mechanical, and the fast model does it. A ten
         * step request is then one expensive call and nine cheap ones instead
         * of ten expensive ones, which is most of the difference between a
         * toy's running cost and a tool's.
         *
         * The escape hatch is [recovering]: the moment a step fails, judgement
         * is needed and the rest of the turn gets it.
         */
        stepIndex > 0 && recovering -> ModelTier.REASONING
        stepIndex > 0 -> ModelTier.FAST
        userMessage == null -> ModelTier.REASONING
        // Choosing between readings of a misheard sentence is judgement, not
        // lookup, and it is the step that decides what the whole turn does.
        transcriptAmbiguous -> ModelTier.REASONING
        isSmallTalk(userMessage) -> ModelTier.FAST
        else -> ModelTier.REASONING
    }

    /**
     * Whether this is a social turn rather than a request.
     *
     * Deliberately a closed list of whole phrases. Anything unrecognised is
     * treated as a possible command and routed to the model that can work out
     * what it means — being wrong here should cost tokens, not comprehension.
     */
    private fun isSmallTalk(message: String): Boolean {
        val normalised = message.trim().lowercase().trim('.', '!', '?', ',', '…')
        if (normalised.isEmpty()) return false
        return normalised in SMALL_TALK ||
            SMALL_TALK.any { phrase ->
                normalised == "jarvis $phrase" ||
                    normalised == "jarvis, $phrase" ||
                    normalised == "джарвис $phrase" ||
                    normalised == "джарвис, $phrase"
            }
    }

    private companion object {

        /** Greetings, thanks and acknowledgements in the three launch languages. */
        val SMALL_TALK = setOf(
            // English
            "hi", "hello", "hey", "good morning", "good afternoon", "good evening",
            "thanks", "thank you", "ok", "okay", "cool", "nice", "bye", "goodbye",
            "how are you", "who are you", "what's up",
            // Russian
            "привет", "здравствуй", "здравствуйте", "добрый день", "доброе утро",
            "добрый вечер", "спасибо", "спасибо большое", "ок", "окей", "хорошо",
            "ясно", "понятно", "пока", "до свидания", "как дела", "кто ты",
            // Uzbek
            "salom", "assalomu alaykum", "xayrli tong", "xayrli kun", "xayrli kech",
            "rahmat", "katta rahmat", "mayli", "yaxshi", "xayr", "qalaysan",
            "qalaysiz", "sen kimsan", "siz kimsiz",
        )
    }
}
