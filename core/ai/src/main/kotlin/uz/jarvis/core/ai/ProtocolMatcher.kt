package uz.jarvis.core.ai

import uz.jarvis.core.common.Text
import uz.jarvis.domain.automation.Protocol

/**
 * Decides whether what the user just said is one of their own commands.
 *
 * This runs on the phone, before anything is sent anywhere, and it is the
 * whole reason a protocol is free: a match here means no model, no network, no
 * tokens — the steps simply run. So the bar has to be high. Answering the
 * wrong protocol to a real request would be worse than paying for the request,
 * because the user asked for one thing and their phone did another.
 *
 * Hence: the name must actually be in the sentence, at the start of it, and
 * what is left over is the text the protocol asked for. "напиши маме что
 * опаздываю" runs "напиши маме" with "что опаздываю"; "напиши маме" runs it
 * with nothing; "а что если написать маме" matches nothing, because it is a
 * question about writing to somebody rather than an instruction to do it.
 */
class ProtocolMatcher(private val minimumSimilarity: Double = DEFAULT_MINIMUM) {

    data class Match(
        val protocol: Protocol,
        /** What the user said after the protocol's name, for its slot. */
        val spokenText: String,
    )

    /**
     * The protocol this utterance names, or null.
     *
     * @param protocols the user's own, in any order.
     */
    fun match(utterance: String, protocols: List<Protocol>): Match? {
        if (Text.normalise(utterance).isEmpty()) return null

        return protocols.asSequence()
            .mapNotNull { protocol -> against(utterance, protocol) }
            // The longest name that fits wins: "напиши маме срочно" is a
            // different protocol from "напиши маме", and the user who made
            // both meant the more specific one.
            .maxByOrNull { (_, _, matchedLength) -> matchedLength }
            ?.let { (protocol, spoken, _) -> Match(protocol, spoken) }
    }

    private fun against(utterance: String, protocol: Protocol): Triple<Protocol, String, Int>? {
        val name = Text.normalise(protocol.name)
        if (name.isEmpty()) return null

        /*
         * Compared in the flattened form, carried in the spoken one.
         *
         * Matching has to ignore case, punctuation and the alphabet the
         * recogniser chose — but what the protocol then types is the user's
         * own words, not the flattened ones. Taking the remainder off the
         * normalised sentence sent "chto opazdivayu" to somebody's mother,
         * which a test caught and a person would have had to live with.
         */
        val spokenWords = utterance.trim().split(WHITESPACE).filter { it.isNotBlank() }
        val nameWordCount = name.split(' ').size
        if (Text.normalise(utterance) == name) return Triple(protocol, "", name.length)
        if (spokenWords.size < nameWordCount) return null

        /*
         * The name has to open the sentence.
         *
         * A protocol is an instruction, and an instruction starts with itself.
         * Matching it anywhere in the sentence would have "напомни мне
         * запустить протокол «отправь маме»" send a message instead of
         * setting a reminder, which is the kind of surprise that makes people
         * stop trusting the thing.
         *
         * The comparison allows for a recogniser that loses endings — "напиши
         * маму" for "напиши маме" — and no more: it is made against the whole
         * name, so a short name cannot match a long instruction by accident.
         */
        val opening = Text.normalise(spokenWords.take(nameWordCount).joinToString(" "))
        if (opening != name && Text.similarity(opening, name) < minimumSimilarity) return null

        return Triple(protocol, spokenWords.drop(nameWordCount).joinToString(" ").trim(), name.length)
    }

    companion object {
        private val WHITESPACE = Regex("\\s+")

        /**
         * How close the opening of the sentence has to be to the name.
         *
         * High, on purpose. Running the wrong protocol is worse than paying a
         * model to work out what was meant: one costs a fraction of a cent,
         * the other sends a message the user never asked for.
         */
        const val DEFAULT_MINIMUM = 0.85
    }
}
