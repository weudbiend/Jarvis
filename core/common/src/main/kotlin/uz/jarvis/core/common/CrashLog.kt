package uz.jarvis.core.common

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Why the process died last time, and what the service was doing when it did.
 *
 * Android runs the accessibility service inside the app's own process. If
 * anything in that process throws on the main thread — a screen, a view model,
 * a callback — the process dies, the system sees the service's binder break,
 * and the phone's settings page says the service is not working correctly with
 * its switch still reading as on. From the outside that is indistinguishable
 * from the phone having killed the app to save memory, which is a thing MIUI
 * does enthusiastically and is nobody's bug.
 *
 * Telling those two apart has cost days of guessing, so it is no longer
 * guessed at: an uncaught exception is written to disk before the process
 * goes, the service writes a line when it connects and when it is taken away,
 * and the diagnostics report reads both back. A crash names the file and line
 * that did it. A kill leaves the last line saying the service was alive and no
 * crash at all — which is the answer "the phone killed us", in evidence.
 *
 * It costs one small file write on events that happen a handful of times a
 * day, and nothing at all in between.
 */
object CrashLog {

    private const val CRASH_FILE = "last-crash.txt"
    private const val LIFE_FILE = "service-life.txt"

    /** Enough to see a pattern, few enough to read on a phone. */
    private const val MAX_NOTES = 40

    @Volatile
    private var directory: File? = null

    @Volatile
    private var clock: () -> String = { "" }

    /**
     * Starts recording. Called as early as possible and does nothing heavy:
     * this runs on the main thread before the accessibility service is allowed
     * to connect, so it may not open a database, a keystore or a network.
     */
    fun install(directory: File, timestamp: () -> String) {
        this.directory = directory
        this.clock = timestamp
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { write(thread, error) }
            // Always hand back to whoever was there: swallowing this would turn
            // a crash into a frozen app, which is worse.
            previous?.uncaughtException(thread, error)
        }
    }

    /** One line about the service's life, kept across process restarts. */
    fun note(text: String) {
        val file = directory?.let { File(it, LIFE_FILE) } ?: return
        runCatching {
            synchronized(this) {
                val kept = file.takeIf { it.exists() }?.readLines().orEmpty()
                val lines = (kept + "${clock()} $text").takeLast(MAX_NOTES)
                file.writeText(lines.joinToString("\n"))
            }
        }
    }

    /** The last crash, if there was one, as it will be read by a person. */
    fun lastCrash(): String? {
        val file = directory?.let { File(it, CRASH_FILE) } ?: return null
        return runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** What the service has been doing, oldest first. */
    fun life(): List<String> {
        val file = directory?.let { File(it, LIFE_FILE) } ?: return emptyList()
        return runCatching { file.takeIf { it.exists() }?.readLines() }.getOrNull().orEmpty()
    }

    /** One line for a screen that has no room for a stack trace. */
    fun summary(): String = when (val crash = lastCrash()) {
        null -> "no crash recorded"
        else -> crash.lineSequence().take(2).joinToString(" — ").take(SUMMARY_LENGTH)
    }

    /** Thrown away once the user has been told about it. */
    fun clear() {
        directory?.let { runCatching { File(it, CRASH_FILE).delete() } }
    }

    private fun write(thread: Thread, error: Throwable) {
        val file = directory?.let { File(it, CRASH_FILE) } ?: return
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        file.writeText(
            buildString {
                appendLine("${clock()} crash on thread ${thread.name}")
                appendLine(trace.take(MAX_TRACE))
            },
        )
        note("crash: ${error.javaClass.simpleName} on ${thread.name}")
    }

    /** A stack trace, not a heap dump. */
    private const val MAX_TRACE = 4_000

    private const val SUMMARY_LENGTH = 200
}
