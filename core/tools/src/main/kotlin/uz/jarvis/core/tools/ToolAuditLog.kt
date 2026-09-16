package uz.jarvis.core.tools

import uz.jarvis.domain.tool.ToolExecutionRecord

/**
 * Every execution is observable (README §46 rule 12) and available to the
 * diagnostics screen (README §40). Arguments arrive already redacted.
 */
interface ToolAuditLog {
    fun record(record: ToolExecutionRecord)
    fun recent(limit: Int = 100): List<ToolExecutionRecord>
    fun clear()
}

class InMemoryToolAuditLog(private val capacity: Int = 200) : ToolAuditLog {

    private val records = ArrayDeque<ToolExecutionRecord>(capacity)
    private val lock = Any()

    override fun record(record: ToolExecutionRecord) = synchronized(lock) {
        if (records.size >= capacity) records.removeFirst()
        records.addLast(record)
    }

    override fun recent(limit: Int): List<ToolExecutionRecord> = synchronized(lock) {
        records.toList().takeLast(limit).asReversed()
    }

    override fun clear() = synchronized(lock) { records.clear() }
}
