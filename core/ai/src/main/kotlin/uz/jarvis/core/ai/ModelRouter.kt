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
         * Kept for the caller's sake now that every step of a request reasons
         * anyway: a turn that has hit a problem must never be downgraded,
         * whatever else changes here.
         */
        @Suppress("UNUSED_PARAMETER") recovering: Boolean = false,
    ): ModelTier = when {
        handledLocally -> ModelTier.LOCAL
        involvesScreenshot -> ModelTier.VISION
        /*
         * Every step of a request gets the model that can think.
         *
         * The cheap model used to carry out the plan while the good one made
         * it, on the theory that execution is mechanical. It is not. "Telegram
         * opened on somebody else's chat, so go back first" is the step, not
         * the plan — and the phone that spent a whole request opening Telegram
         * over and over was being driven by the model that does what it is
         * told and does not stop to wonder why the screen is wrong.
         *
         * This is affordable now precisely because there are so few steps: a
         * request that used to be twelve cheap calls is two or three, and the
         * difference between the two models across those is about a cent. An
         * assistant that thinks is worth more than a cent.
         */
        stepIndex > 0 -> ModelTier.REASONING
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
