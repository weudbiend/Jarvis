package uz.jarvis.core.security

import uz.jarvis.core.common.CrashLog
import uz.jarvis.core.common.RingBufferLogger
import uz.jarvis.domain.permission.PermissionStatus
import uz.jarvis.domain.tool.ToolExecutionRecord

/**
 * Builds the diagnostic report beta testers can send us (README §40).
 *
 * It deliberately contains tool names, timings, permission state and versions —
 * and never message bodies, tokens or credentials.
 */
class DiagnosticsExporter(
    private val logger: RingBufferLogger,
    private val appVersion: String,
    private val buildIdentifier: String,
    private val androidRelease: String,
    private val sdkInt: Int,
    private val deviceManufacturer: String,
    private val deviceModel: String,
    /**
     * One line about the wake word, supplied by whoever knows.
     *
     * Whether the wake word is listening silently or is still on the platform
     * recogniser is the difference between a phone that is quiet and a phone
     * that chimes all day, and it is invisible from the outside — so it belongs
     * in the report the user sends when the phone is still chiming.
     */
    private val wakeWordStatus: () -> String = { "unknown" },
    /**
     * Whether the phone has a session, and which server and prompt it is
     * talking to.
     *
     * A report full of tool calls says nothing about the one failure that stops
     * every request before it starts — "gateway: NotSignedIn", the phone not
     * being signed in — and nothing about whether the server is running the
     * prompt we think it is. Both are two lines, and both have cost days.
     */
    private val sessionStatus: () -> String = { "unknown" },
) {

    fun export(
        permissions: List<PermissionStatus>,
        executions: List<ToolExecutionRecord>,
    ): String = buildString {
        appendLine("JARVIS diagnostics")
        appendLine("app_version=$appVersion build=$buildIdentifier")
        appendLine("android=$androidRelease sdk=$sdkInt device=$deviceManufacturer $deviceModel")
        appendLine()

        appendLine("[session]")
        appendLine(sessionStatus())
        appendLine()

        appendLine("[permissions]")
        permissions.forEach { status ->
            appendLine("${status.capability.displayName}: ${status.state.name.lowercase()}")
        }
        appendLine()

        appendLine("[wake word]")
        appendLine(wakeWordStatus())
        appendLine()

        /*
         * Above the tools, because it explains them.
         *
         * "The service is not working correctly" with the switch still on is
         * either a crash in our process or the phone killing the app, and a
         * report full of tool calls cannot tell those apart. These two
         * sections can: a stack trace means it was us, and a run of connects
         * with nothing between them means it was the phone.
         */
        CrashLog.lastCrash()?.let { crash ->
            appendLine("[last crash]")
            appendLine(crash.trim())
            appendLine()
        }

        val life = CrashLog.life()
        if (life.isNotEmpty()) {
            appendLine("[service life]")
            life.forEach(::appendLine)
            appendLine()
        }

        appendLine("[recent tools]")
        executions.forEach { record ->
            appendLine(
                "${record.startedAtEpochMillis} ${record.toolName} " +
                    "args=${record.redactedArguments} " +
                    "result=${record.result::class.simpleName} " +
                    "${record.durationMillis}ms",
            )
        }
        appendLine()

        appendLine("[log]")
        logger.snapshot().forEach(::appendLine)
    }
}
