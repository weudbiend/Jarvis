package uz.jarvis.core.common

/** Small text helpers shared by matching logic (app names, contacts, UI labels). */
object Text {

    fun normalise(input: String): String =
        input.trim().lowercase().replace(NON_ALPHANUMERIC, " ").replace(MULTI_SPACE, " ").trim()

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
