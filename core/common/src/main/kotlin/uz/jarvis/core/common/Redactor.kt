package uz.jarvis.core.common

/**
 * Strips things that must never be logged or sent to the backend:
 * API keys, tokens, passwords, OTP codes and card numbers (README §40, §24).
 *
 * This is a safety net, not a licence to log sensitive data — callers should
 * still avoid passing message bodies around in the first place (README §55).
 */
object Redactor {

    private const val MASK = "[redacted]"

    private val patterns: List<Regex> = listOf(
        // Bearer tokens and JWTs
        Regex("""(?i)bearer\s+[A-Za-z0-9\-._~+/]+=*"""),
        Regex("""eyJ[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]*"""),
        // Provider-style API keys
        Regex("""(?i)\bsk-[A-Za-z0-9\-_]{16,}"""),
        // key=value secrets
        Regex("""(?i)\b(api[_-]?key|token|password|passwd|secret|authorization)\b\s*[:=]\s*\S+"""),
        // Card numbers (13-19 digits, optionally grouped)
        Regex("""\b(?:\d[ -]?){13,19}\b"""),
    )

    // Two patterns because Java's \b is ASCII-only and would never fire on "код".
    private val otpPatterns = listOf(
        Regex("""(?i)\b(otp|code|kod)\b[^\d]{0,12}(\d{4,8})\b"""),
        Regex("""(?i)(код)[^\d]{0,12}(\d{4,8})"""),
    )

    fun redact(input: String): String {
        var output = input
        patterns.forEach { pattern -> output = pattern.replace(output, MASK) }
        otpPatterns.forEach { pattern ->
            output = pattern.replace(output) { match -> "${match.groupValues[1]} $MASK" }
        }
        return output
    }

    /** Redacts a map of tool arguments for the execution log. */
    fun redactArguments(arguments: Map<String, Any?>): Map<String, String> =
        arguments.mapValues { (key, value) ->
            when {
                value == null -> "null"
                isSensitiveKey(key) -> MASK
                else -> redact(value.toString()).take(MAX_LOGGED_VALUE_LENGTH)
            }
        }

    private fun isSensitiveKey(key: String): Boolean =
        SENSITIVE_KEYS.any { key.contains(it, ignoreCase = true) }

    private val SENSITIVE_KEYS = listOf(
        "password", "passcode", "pin", "cvv", "otp", "token", "secret", "apikey", "api_key",
    )

    private const val MAX_LOGGED_VALUE_LENGTH = 120
}
