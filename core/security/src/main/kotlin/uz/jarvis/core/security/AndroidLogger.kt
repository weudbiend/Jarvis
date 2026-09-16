package uz.jarvis.core.security

import android.util.Log
import uz.jarvis.core.common.Logger
import uz.jarvis.core.common.Redactor

/**
 * Logcat sink with redaction applied on the way out (README §40).
 *
 * Debug-level logging is opt-in so release builds stay quiet.
 */
class AndroidLogger(
    private val tagPrefix: String = "Jarvis",
    private val verbose: Boolean = false,
) : Logger {

    override fun debug(tag: String, message: String) {
        if (verbose) Log.d(tagged(tag), Redactor.redact(message))
    }

    override fun info(tag: String, message: String) {
        Log.i(tagged(tag), Redactor.redact(message))
    }

    override fun warn(tag: String, message: String, error: Throwable?) {
        Log.w(tagged(tag), Redactor.redact(message), error)
    }

    override fun error(tag: String, message: String, error: Throwable?) {
        Log.e(tagged(tag), Redactor.redact(message), error)
    }

    private fun tagged(tag: String): String = "$tagPrefix/$tag".take(MAX_TAG_LENGTH)

    private companion object {
        const val MAX_TAG_LENGTH = 23
    }
}
