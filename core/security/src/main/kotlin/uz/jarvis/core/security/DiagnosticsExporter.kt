package uz.jarvis.core.security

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
) {

    fun export(
        permissions: List<PermissionStatus>,
        executions: List<ToolExecutionRecord>,
    ): String = buildString {
        appendLine("JARVIS diagnostics")
        appendLine("app_version=$appVersion build=$buildIdentifier")
        appendLine("android=$androidRelease sdk=$sdkInt device=$deviceManufacturer $deviceModel")
        appendLine()

        appendLine("[permissions]")
        permissions.forEach { status ->
            appendLine("${status.capability.displayName}: ${status.state.name.lowercase()}")
        }
        appendLine()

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
