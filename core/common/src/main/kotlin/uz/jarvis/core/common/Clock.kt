package uz.jarvis.core.common

/** Injectable clock so time-dependent logic (confirmation expiry) is testable. */
fun interface Clock {
    fun nowEpochMillis(): Long

    companion object {
        val SYSTEM = Clock { System.currentTimeMillis() }
    }
}
