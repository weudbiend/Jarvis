package uz.jarvis.core.common

/**
 * Finds the wake word inside something the user said, and returns whatever they
 * said after it.
 *
 * The command matters as much as the match. People do not say "Jarvis", wait for
 * a beep, and then say what they want — they say "Jarvis, open Telegram" in one
 * breath. A detector that reports only the moment of the wake word throws the
 * rest of that sentence away and has to ask for it again, which is how JARVIS
 * came to beep at people and then not hear them.
 *
 * Matching is fuzzy and transliterated ([Text.similarity]), so "джарвис",
 * "jarvis" and a recogniser's best guess at either all count.
 */
object WakeWordMatch {

    /** How close a word has to be to the wake word to count as one. */
    const val THRESHOLD = 0.78f

    data class Result(
        val confidence: Float,
        /** What followed the wake word, or empty when nothing did. */
        val command: String,
    )

    /**
     * Returns the match, or null when [transcript] does not open with the wake
     * word.
     *
     * Only the first few words are considered: a wake word in the middle of a
     * sentence is usually the user talking about JARVIS rather than to it.
     */
    fun find(transcript: String, wakeWord: String, threshold: Float = THRESHOLD): Result? {
        val words = transcript.trim().split(WHITESPACE).filter { it.isNotBlank() }
        if (words.isEmpty()) return null

        /*
         * Its own name always counts, whatever the setting says.
         *
         * A phone came back with the wake word set to "астра" — typed into the
         * settings field at some point and then forgotten. Everything after that
         * looked like two separate faults: saying "Джарвис" did nothing, and the
         * assistant woke up on its own whenever somebody nearby said a word that
         * sounded like "астра". Both were this one setting, and neither was
         * visible from the outside.
         *
         * An assistant that does not answer to its own name is broken in a way
         * nobody debugs, so the name is not negotiable — a custom wake word adds
         * a way to call it, it does not take this one away.
         */
        val names = buildList {
            add(CANONICAL)
            if (wakeWord.isNotBlank() && Text.similarity(wakeWord, CANONICAL) < SAME_NAME) add(wakeWord)
        }

        var best: Result? = null
        for (index in 0 until minOf(words.size, MAX_POSITION)) {
            val confidence = names.maxOf { name -> Text.similarity(words[index], name) }.toFloat()
            if (confidence < threshold) continue
            val command = words.drop(index + 1).joinToString(" ").trim()
            // A later position only wins if it is a clearly better match: the
            // earliest plausible wake word is the one that opens the sentence.
            if (best == null || confidence > best.confidence + MARGIN) {
                best = Result(confidence, command)
            }
        }
        return best
    }

    /**
     * How far into a sentence the wake word may be and still count.
     *
     * Two words, so "Jarvis, …" and "эй, джарвис …" are heard and "а что там
     * джарвис умеет" is not. It was three, which mostly bought mid-sentence
     * mentions — and a wake word that fires while the user is talking about it
     * to someone else is the one failure that makes people switch the feature
     * off.
     */
    private const val MAX_POSITION = 2

    /**
     * The name JARVIS always answers to. Latin, because [Text.similarity]
     * transliterates: "джарвис" and "jarvis" are the same string to it.
     */
    const val CANONICAL = "jarvis"

    /** Above this, a configured wake word is just the canonical one respelled. */
    private const val SAME_NAME = 0.9
    private const val MARGIN = 0.05f
    private val WHITESPACE = Regex("\\s+")
}
