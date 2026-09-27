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
        val said = Text.normalise(utterance)
        if (said.isEmpty()) return null

        return protocols.asSequence()
            .mapNotNull { protocol -> against(said, protocol) }
            // The longest name that fits wins: "напиши маме срочно" is a
            // different protocol from "напиши маме", and the user who made
            // both meant the more specific one.
            .maxByOrNull { (_, _, matchedLength) -> matchedLength }
            ?.let { (protocol, spoken, _) -> Match(protocol, spoken) }
    }

    private fun against(said: String, protocol: Protocol): Triple<Protocol, String, Int>? {
        val name = Text.normalise(protocol.name)
        if (name.isEmpty()) return null

        if (said == name) return Triple(protocol, "", name.length)

        /*
         * The name has to open the sentence.
         *
         * A protocol is an instruction, and an instruction starts with itself.
         * Matching it anywhere in the sentence would have "напомни мне
         * запустить протокол «отправь маме»" send a message instead of
         * setting a reminder, which is the kind of surprise that makes people
         * stop trusting the thing.
         */
        if (said.startsWith("$name ")) {
            return Triple(protocol, said.removePrefix("$name ").trim(), name.length)
        }

        /*
         * A little forgiveness for the recogniser, and no more.
         *
         * The name arrives through speech recognition, which loses endings and
         * hears "напиши маму" for "напиши маме". Comparing the first words of
         * what was said against the name catches that without letting a
         * different sentence through: the comparison is over the whole name,
         * so a short name cannot match a long instruction by accident.
         */
        val words = said.split(' ')
        val nameWords = name.split(' ').size
        if (words.size < nameWords) return null
        val opening = words.take(nameWords).joinToString(" ")
        if (Text.similarity(opening, name) < minimumSimilarity) return null
        return Triple(protocol, words.drop(nameWords).joinToString(" "), name.length)
    }

    companion object {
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
