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
     * Similarity in 0..1: containment first, then normalised Levenshtein
     * distance. Good enough for "open telegramm" style speech-recognition noise
     * without pulling in a dependency.
     *
     * Containment comes first because of what a screen actually says. An
     * accessibility label is written to be read aloud, so one row of a chat
     * list arrives as "Группа. Pablo🦀. Без уведомлений. Получено в 15:49.
     * Искать" — seventy characters, of which the name is six. Edit distance
     * scores that pair at about 0.2, so asking to tap "Pablo🦀" was answered
     * with "nothing on screen clearly matches" while the row sat there being
     * read. Length is not evidence of anything: a name inside a sentence is
     * the name.
     *
     * The floor of three characters is what keeps this honest. "a" appears
     * inside nearly every label on a screen, and a query that short has to earn
     * its match the ordinary way.
     */
    fun similarity(candidate: String, query: String): Double {
        val a = normalise(candidate)
        val b = normalise(query)
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0

        if (b.length >= MIN_CONTAINED_LENGTH && a.contains(b)) {
            return if (a.startsWith(b)) CONTAINED_AT_START else CONTAINED
        }

        // Every word asked for, somewhere in the label: "Aziz Karimov" against
        // "Karimov Aziz, 3 new messages" is the person, in either order.
        val words = b.split(' ').filter { it.length >= MIN_CONTAINED_LENGTH }
        if (words.isNotEmpty() && words.all { word -> a.contains(word) }) return ALL_WORDS_PRESENT

        val distance = levenshtein(a, b)
        val base = 1.0 - distance.toDouble() / maxOf(a.length, b.length)
        val bonus = if (a.startsWith(b)) 0.25 else 0.0
        return (base + bonus).coerceIn(0.0, 1.0)
    }

    /** Shorter than this and a substring match means nothing. */
    private const val MIN_CONTAINED_LENGTH = 3

    /** The label begins with what was asked for: "Мама" in "Мама ❤️, 5 сообщений". */
    private const val CONTAINED_AT_START = 0.9

    /** The label says it somewhere: "Pablo🦀" inside a whole spoken sentence. */
    private const val CONTAINED = 0.85

    /** Every word is there, in some order, with other words between them. */
    private const val ALL_WORDS_PRESENT = 0.8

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
