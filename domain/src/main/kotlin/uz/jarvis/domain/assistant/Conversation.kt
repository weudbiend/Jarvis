package uz.jarvis.domain.assistant

import uz.jarvis.domain.tool.ToolCall
import uz.jarvis.domain.tool.ToolResult

enum class MessageRole { USER, ASSISTANT, TOOL, SYSTEM }

/** One entry of the conversation (README §28). */
data class ConversationMessage(
    val id: String,
    val role: MessageRole,
    val content: String,
    val timestampEpochMillis: Long,
    val toolCall: ToolCall? = null,
    val toolResult: ToolResult? = null,
    /** True while the assistant is still producing this message. */
    val inProgress: Boolean = false,
)

/** How the user addressed JARVIS — used for TTS decisions and for diagnostics. */
enum class InputChannel { VOICE, TEXT }

data class AssistantRequest(
    val text: String,
    val channel: InputChannel,
    val conversationId: String,
    /**
     * The other things the recogniser thought it heard, best first, excluding
     * [text] itself.
     *
     * Speech recognition returns a ranked list and the top entry is often not
     * the right one — a Russian command comes back as an English word that
     * sounds like it. Throwing the rest away leaves the model guessing at a
     * transcript nobody said; keeping them lets it pick the reading that makes
     * sense as a command. Empty for typed input, which has no alternatives.
     */
    val alternatives: List<String> = emptyList(),
)
