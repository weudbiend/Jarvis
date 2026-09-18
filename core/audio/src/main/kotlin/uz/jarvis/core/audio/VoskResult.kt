package uz.jarvis.core.audio

/**
 * Pulls the words out of what Vosk hands back.
 *
 * Vosk answers in JSON: `{"text" : "джарвис"}` when an utterance is finished and
 * `{"partial" : "джа"}` while one is still being said. Only that one field is
 * ever wanted here, so this reads it directly rather than bringing a JSON parser
 * into the audio module — and being a plain function, it can be tested, which a
 * wake word that only ever runs on a phone otherwise cannot.
 */
internal object VoskResult {

    /** The finished transcript, or empty when there was none. */
    fun text(json: String): String = field(json, "text")

    /** What is being said so far, or empty. */
    fun partial(json: String): String = field(json, "partial")

    /**
     * The string value of [name], unescaped enough for words.
     *
     * Vosk emits the field with spaces around the colon and the value in double
     * quotes. Anything that does not look like that gives an empty answer, which
     * the caller treats the same as silence.
     */
    fun field(json: String, name: String): String {
        val key = "\"$name\""
        val keyAt = json.indexOf(key)
        if (keyAt < 0) return ""
        val colon = json.indexOf(':', startIndex = keyAt + key.length)
        if (colon < 0) return ""
        val open = json.indexOf('"', startIndex = colon + 1)
        if (open < 0) return ""

        val value = StringBuilder()
        var index = open + 1
        while (index < json.length) {
            val character = json[index]
            when {
                character == '"' -> return value.toString().trim()
                character == '\\' && index + 1 < json.length -> {
                    // Words do not contain escapes, but a stray one must not
                    // end the value in the middle.
                    value.append(json[index + 1])
                    index += 2
                }
                else -> {
                    value.append(character)
                    index++
                }
            }
        }
        return ""
    }
}
