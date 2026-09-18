package uz.jarvis.core.voice

import android.content.Context
import uz.jarvis.domain.assistant.AssistantMessage
import uz.jarvis.domain.assistant.AssistantMessageRenderer
import uz.jarvis.domain.assistant.LocalMessageId

/**
 * Turns the agent's structured messages into text in the user's language
 * (master instruction §42).
 *
 * The `when` is exhaustive on purpose: adding a [LocalMessageId] without a
 * translation is a compile error, not a sentence that silently falls back to
 * English.
 */
class AndroidAssistantMessages(private val context: Context) : AssistantMessageRenderer {

    override fun render(message: AssistantMessage): String = when (message) {
        is AssistantMessage.Model -> message.text
        is AssistantMessage.Local -> context.getString(resourceFor(message.id), *message.arguments.toTypedArray())
    }

    private fun resourceFor(id: LocalMessageId): Int = when (id) {
        LocalMessageId.ACK_DONE -> R.string.assistant_ack_done
        LocalMessageId.ACK_BACK -> R.string.assistant_ack_back
        LocalMessageId.ACK_HOME -> R.string.assistant_ack_home
        LocalMessageId.CANCELLED -> R.string.assistant_cancelled
        LocalMessageId.CONFIRM_ACTION -> R.string.assistant_confirm_action
        LocalMessageId.CONFIRMATION_UNCLEAR -> R.string.assistant_confirmation_unclear
        LocalMessageId.OFFLINE_LIMITED -> R.string.assistant_offline_limited
        LocalMessageId.BACKEND_UNREACHABLE -> R.string.assistant_backend_unreachable
        LocalMessageId.NOT_SIGNED_IN -> R.string.assistant_not_signed_in
        LocalMessageId.QUOTA_REACHED -> R.string.assistant_quota_reached
        LocalMessageId.AI_UNAVAILABLE -> R.string.assistant_ai_unavailable
        LocalMessageId.SERVER_ERROR -> R.string.assistant_server_error
        LocalMessageId.RETRIES_EXHAUSTED -> R.string.assistant_retries_exhausted
        LocalMessageId.STEP_LIMIT_REACHED -> R.string.assistant_step_limit
        LocalMessageId.TIME_BUDGET_REACHED -> R.string.assistant_time_budget
        LocalMessageId.MISSING_PERMISSION -> R.string.assistant_missing_permission
        LocalMessageId.ACCESSIBILITY_UNAVAILABLE -> R.string.assistant_accessibility_unavailable
        LocalMessageId.ELEMENT_NOT_FOUND -> R.string.assistant_element_not_found
        LocalMessageId.APP_NOT_FOUND -> R.string.assistant_app_not_found
        LocalMessageId.AMBIGUOUS_TARGET -> R.string.assistant_ambiguous_target
        LocalMessageId.NETWORK_UNAVAILABLE -> R.string.assistant_network_unavailable
        LocalMessageId.TOOL_FAILED -> R.string.assistant_tool_failed
    }
}
