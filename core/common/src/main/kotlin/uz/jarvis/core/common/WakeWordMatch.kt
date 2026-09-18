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
        if (words.isEmpty() || wakeWord.isBlank()) return null

        var best: Result? = null
        for (index in 0 until minOf(words.size, MAX_POSITION)) {
            val confidence = Text.similarity(words[index], wakeWord).toFloat()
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
    private const val MARGIN = 0.05f
    private val WHITESPACE = Regex("\\s+")
}
