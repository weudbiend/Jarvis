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
)
