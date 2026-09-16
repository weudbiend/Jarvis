package uz.jarvis.core.ai

import uz.jarvis.core.common.Redactor
import uz.jarvis.domain.tool.ToolExecutionRecord
import uz.jarvis.domain.tool.ToolResult

/**
 * The internal trace of one agent execution (master instruction §57):
 * request → plan → tool → observation → verification → final response.
 *
 * It is what the Diagnostics screen shows and what a beta report contains, so
 * every line goes through [Redactor] before it is stored.
 */
class AgentTrace(private val requestId: String, private val startedAtEpochMillis: Long) {

    private val entries = mutableListOf<Entry>()

    data class Entry(val atMillisSinceStart: Long, val stage: Stage, val detail: String)

    enum class Stage { REQUEST, LOCAL, PLAN, TOOL, OBSERVE, VERIFY, CONFIRM, RESPONSE, FAILURE }

    fun record(stage: Stage, detail: String, nowEpochMillis: Long) {
        entries += Entry(
            atMillisSinceStart = nowEpochMillis - startedAtEpochMillis,
            stage = stage,
            detail = Redactor.redact(detail).take(MAX_DETAIL_LENGTH),
        )
    }

    fun recordTool(record: ToolExecutionRecord, nowEpochMillis: Long) {
        val outcome = when (val result = record.result) {
            is ToolResult.Success -> if (result.verified) "ok" else "ok, unverified"
            is ToolResult.Failure -> "failed: ${result.code.name.lowercase()}"
            is ToolResult.NeedsConfirmation -> "awaiting confirmation"
        }
        record(
            stage = Stage.TOOL,
            detail = "${record.toolName} ${record.redactedArguments} -> $outcome (${record.durationMillis}ms)",
            nowEpochMillis = nowEpochMillis,
        )
    }

    fun entries(): List<Entry> = entries.toList()

    fun render(): String = buildString {
        appendLine("trace $requestId")
        entries.forEach { entry ->
            append('+').append(entry.atMillisSinceStart).append("ms ")
            append(entry.stage.name.lowercase()).append(": ").appendLine(entry.detail)
        }
    }.trimEnd()

    private companion object {
        const val MAX_DETAIL_LENGTH = 300
    }
}

/** Keeps the most recent traces for diagnostics. */
class AgentTraceRecorder(private val capacity: Int = 20) {

    private val traces = ArrayDeque<AgentTrace>(capacity)
    private val lock = Any()

    fun add(trace: AgentTrace) = synchronized(lock) {
        if (traces.size >= capacity) traces.removeFirst()
        traces.addLast(trace)
    }

    fun recent(): List<AgentTrace> = synchronized(lock) { traces.toList().asReversed() }

    fun clear() = synchronized(lock) { traces.clear() }
}
