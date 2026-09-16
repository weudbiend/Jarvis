package uz.jarvis.domain.tool

/**
 * A single capability exposed to the AI.
 *
 * The model never touches Android APIs directly; it selects a tool and the
 * engine executes it (README §20). Implementations live in the platform module
 * that owns the capability — accessibility tools in :core:accessibility,
 * notification tools in :core:notifications, and so on — so that Android logic
 * stays where it belongs (README §6.1, §46 rule 4).
 */
interface Tool {
    val spec: ToolSpec

    /** Execute with already-validated arguments. Must not throw for expected failures. */
    suspend fun execute(arguments: ToolArguments): ToolResult
}

/** Convenience base class for tools without parameters. */
abstract class SimpleTool(override val spec: ToolSpec) : Tool
