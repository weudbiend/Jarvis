package uz.jarvis.core.common

/**
 * Logging seam. Android's Log lives behind this so that pure-Kotlin modules
 * (tool engine, agent loop) stay testable on the JVM.
 *
 * Callers must never pass secrets: see [Redactor] and README §40 for the list
 * of things that must never reach a log.
 */
interface Logger {
    fun debug(tag: String, message: String)
    fun info(tag: String, message: String)
    fun warn(tag: String, message: String, error: Throwable? = null)
    fun error(tag: String, message: String, error: Throwable? = null)
}

/** Default for unit tests and for release builds that ship no debug logging. */
object NoOpLogger : Logger {
    override fun debug(tag: String, message: String) = Unit
    override fun info(tag: String, message: String) = Unit
    override fun warn(tag: String, message: String, error: Throwable?) = Unit
    override fun error(tag: String, message: String, error: Throwable?) = Unit
}

/** Keeps the last [capacity] lines in memory for the diagnostics screen (README §40). */
class RingBufferLogger(
    private val delegate: Logger = NoOpLogger,
    private val capacity: Int = 500,
    private val clock: () -> Long = System::currentTimeMillis,
) : Logger {

    private val lines = ArrayDeque<String>(capacity)
    private val lock = Any()

    override fun debug(tag: String, message: String) {
        record("D", tag, message)
        delegate.debug(tag, message)
    }

    override fun info(tag: String, message: String) {
        record("I", tag, message)
        delegate.info(tag, message)
    }

    override fun warn(tag: String, message: String, error: Throwable?) {
        record("W", tag, message + (error?.let { " (${it.javaClass.simpleName}: ${it.message})" } ?: ""))
        delegate.warn(tag, message, error)
    }

    override fun error(tag: String, message: String, error: Throwable?) {
        record("E", tag, message + (error?.let { " (${it.javaClass.simpleName}: ${it.message})" } ?: ""))
        delegate.error(tag, message, error)
    }

    fun snapshot(): List<String> = synchronized(lock) { lines.toList() }

    fun clear() = synchronized(lock) { lines.clear() }

    private fun record(level: String, tag: String, message: String) {
        val line = "${clock()} $level/$tag: ${Redactor.redact(message)}"
        synchronized(lock) {
            if (lines.size >= capacity) lines.removeFirst()
            lines.addLast(line)
        }
    }
}
