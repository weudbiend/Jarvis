package uz.jarvis.domain.tool

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** A tool invocation requested by the model. */
@Serializable
data class ToolCall(
    val id: String,
    val name: String,
    val arguments: JsonObject,
)

/** What the engine recorded about one execution — used by diagnostics (README §40). */
data class ToolExecutionRecord(
    val callId: String,
    val toolName: String,
    /** Argument values after redaction; never raw message bodies or secrets. */
    val redactedArguments: Map<String, String>,
    val result: ToolResult,
    val durationMillis: Long,
    val startedAtEpochMillis: Long,
)
