package uz.jarvis.core.tools

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import uz.jarvis.core.common.Clock
import uz.jarvis.core.common.Logger
import uz.jarvis.core.common.NoOpLogger
import uz.jarvis.core.common.Redactor
import uz.jarvis.domain.tool.ToolArguments
import uz.jarvis.domain.tool.ToolCall
import uz.jarvis.domain.tool.ToolErrorCode
import uz.jarvis.domain.tool.ToolExecutionRecord
import uz.jarvis.domain.tool.ToolResult

/**
 * The single path from a model decision to a device action.
 *
 * Order of business for every call (README §19, §20, §23):
 *  1. the tool must exist;
 *  2. its capabilities must be granted;
 *  3. its arguments must validate;
 *  4. sensitive actions must be confirmed;
 *  5. execution is time-bounded and never throws into the agent loop;
 *  6. the outcome is recorded, with arguments redacted.
 */
class ToolExecutor(
    private val registry: ToolRegistry,
    private val capabilityGate: CapabilityGate,
    private val confirmationPolicy: ConfirmationPolicy,
    private val auditLog: ToolAuditLog = InMemoryToolAuditLog(),
    private val logger: Logger = NoOpLogger,
    private val clock: Clock = Clock.SYSTEM,
    private val defaultTimeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
) {

    /**
     * @param confirmed set when the user has already said yes to exactly this call.
     */
    suspend fun execute(call: ToolCall, confirmed: Boolean = false): ToolExecutionRecord {
        val startedAt = clock.nowEpochMillis()
        val tool = registry[call.name]
            ?: return record(
                call,
                emptyMap(),
                ToolResult.Failure(
                    code = ToolErrorCode.INVALID_ARGUMENTS,
                    message = "Unknown tool '${call.name}'",
                    recoverable = false,
                ),
                startedAt,
            )

        val spec = tool.spec

        val granted = capabilityGate.grantedCapabilities()
        val missing = registry.missingCapabilities(spec, granted)
        if (missing.isNotEmpty()) {
            return record(
                call,
                emptyMap(),
                ToolResult.Failure(
                    code = ToolErrorCode.MISSING_PERMISSION,
                    message = "Missing permission: ${missing.joinToString { it.displayName }}",
                    recoverable = false,
                    missingCapability = missing.first().name,
                ),
                startedAt,
            )
        }

        val validation = ToolValidator.validate(spec, call.arguments)
        if (validation is ValidationResult.Invalid) {
            return record(
                call,
                emptyMap(),
                ToolResult.Failure(
                    code = ToolErrorCode.INVALID_ARGUMENTS,
                    message = validation.message,
                    // The model can fix its own arguments, so this is worth retrying.
                    recoverable = true,
                ),
                startedAt,
            )
        }
        val arguments = (validation as ValidationResult.Valid).arguments

        if (!confirmed && confirmationPolicy.requiresConfirmation(spec)) {
            return record(
                call,
                arguments.asMap(),
                ToolResult.NeedsConfirmation(
                    action = confirmationPolicy.describe(spec, arguments.asMap()),
                    toolName = spec.name,
                    arguments = arguments.asMap(),
                ),
                startedAt,
            )
        }

        val result = runTool(spec.name, tool::execute, arguments)
        return record(call, arguments.asMap(), result, startedAt)
    }

    private suspend fun runTool(
        name: String,
        block: suspend (ToolArguments) -> ToolResult,
        arguments: ToolArguments,
    ): ToolResult = try {
        withTimeout(defaultTimeoutMillis) { block(arguments) }
    } catch (timeout: TimeoutCancellationException) {
        logger.warn(TAG, "Tool '$name' timed out after ${defaultTimeoutMillis}ms")
        ToolResult.Failure(
            code = ToolErrorCode.TIMEOUT,
            message = "'$name' did not finish in time",
            recoverable = true,
        )
    } catch (error: Throwable) {
        // Errors are handled explicitly and never swallowed (README §46 rules 9-10).
        logger.error(TAG, "Tool '$name' threw", error)
        ToolResult.Failure(
            code = ToolErrorCode.INTERNAL_ERROR,
            message = error.message ?: error.javaClass.simpleName,
            recoverable = false,
        )
    }

    private fun record(
        call: ToolCall,
        arguments: Map<String, Any?>,
        result: ToolResult,
        startedAt: Long,
    ): ToolExecutionRecord {
        val record = ToolExecutionRecord(
            callId = call.id,
            toolName = call.name,
            redactedArguments = Redactor.redactArguments(arguments),
            result = result,
            durationMillis = clock.nowEpochMillis() - startedAt,
            startedAtEpochMillis = startedAt,
        )
        auditLog.record(record)
        logger.debug(TAG, "tool=${record.toolName} args=${record.redactedArguments} result=$result")
        return record
    }

    fun emptyArguments(): JsonObject = JsonObject(emptyMap())

    companion object {
        private const val TAG = "ToolExecutor"
        const val DEFAULT_TIMEOUT_MILLIS = 20_000L
    }
}
