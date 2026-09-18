package uz.jarvis.core.common

/** Small text helpers shared by matching logic (app names, contacts, UI labels). */
object Text {

    fun normalise(input: String): String =
        transliterate(input.trim().lowercase())
            .replace(NON_ALPHANUMERIC, " ")
            .replace(MULTI_SPACE, " ")
            .trim()

    /**
     * Cyrillic written as Latin, so text from one script can be compared with
     * text in the other.
     *
     * Every match in this app crosses that line. The speech recogniser returns
     * Russian in Cyrillic — "джарвис", "телеграм" — while the wake word is
     * "jarvis" and the app label is "Telegram". Compared letter by letter those
     * have nothing in common and score zero, so the wake word never fired and an
     * app asked for by its Russian name was never found. Uzbek makes it worse:
     * the same word is written in both scripts depending on the keyboard.
     *
     * This is a matching aid, not a transliteration standard: "ц" becoming "ts"
     * is close enough for Levenshtein distance, which is all it feeds.
     */
    fun transliterate(input: String): String {
        if (input.none { CYRILLIC_TO_LATIN.containsKey(it) }) return input
        val builder = StringBuilder(input.length + 4)
        for (character in input) {
            val replacement = CYRILLIC_TO_LATIN[character]
            if (replacement != null) builder.append(replacement) else builder.append(character)
        }
        return builder.toString()
    }

    /**
     * Similarity in 0..1 based on normalised Levenshtein distance, with a bonus
     * for prefix and containment matches. Good enough for "open telegramm"
     * style speech-recognition noise without pulling in a dependency.
     */
    fun similarity(candidate: String, query: String): Double {
        val a = normalise(candidate)
        val b = normalise(query)
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        val distance = levenshtein(a, b)
        val base = 1.0 - distance.toDouble() / maxOf(a.length, b.length)
        val bonus = when {
            a.startsWith(b) -> 0.25
            a.contains(b) -> 0.15
            else -> 0.0
        }
        return (base + bonus).coerceIn(0.0, 1.0)
    }

    private val CYRILLIC_TO_LATIN: Map<Char, String> = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e",
        'ё' to "e", 'ж' to "j", 'з' to "z", 'и' to "i", 'й' to "y", 'к' to "k",
        'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r",
        'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "h", 'ц' to "ts",
        'ч' to "ch", 'ш' to "sh", 'щ' to "sh", 'ъ' to "", 'ы' to "i", 'ь' to "",
        'э' to "e", 'ю' to "yu", 'я' to "ya",
        // Uzbek Cyrillic letters that Russian does not have.
        'ў' to "o", 'қ' to "q", 'ғ' to "g", 'ҳ' to "h",
    )

    private fun levenshtein(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val substitution = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(current[j - 1] + 1, previous[j] + 1, substitution)
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }

    private val NON_ALPHANUMERIC = Regex("[^\\p{L}\\p{N}]+")
    private val MULTI_SPACE = Regex("\\s{2,}")
}
