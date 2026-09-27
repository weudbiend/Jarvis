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
 * English. It returns the finished string rather than a resource id because not
 * every message is one string — the wake greeting is a set of them.
 */
class AndroidAssistantMessages(private val context: Context) : AssistantMessageRenderer {

    override fun render(message: AssistantMessage): String = when (message) {
        is AssistantMessage.Model -> message.text
        is AssistantMessage.Local -> render(message.id, message.arguments.toTypedArray())
    }

    private fun render(id: LocalMessageId, arguments: Array<String>): String = when (id) {
        // Not one fixed sentence: this is the line the user hears most often,
        // and an assistant that answers its name with the same six words every
        // time sounds like a doorbell.
        LocalMessageId.WAKE_ACKNOWLEDGED -> oneOf(R.array.assistant_wake_acknowledged)

        LocalMessageId.WAKE_WORD_STOPPED -> string(R.string.assistant_wake_word_stopped, arguments)
        LocalMessageId.NOT_UNDERSTOOD -> string(R.string.assistant_not_understood, arguments)
        LocalMessageId.ACK_DONE -> string(R.string.assistant_ack_done, arguments)
        LocalMessageId.ACK_BACK -> string(R.string.assistant_ack_back, arguments)
        LocalMessageId.ACK_HOME -> string(R.string.assistant_ack_home, arguments)
        LocalMessageId.CANCELLED -> string(R.string.assistant_cancelled, arguments)
        LocalMessageId.CONFIRM_ACTION -> string(R.string.assistant_confirm_action, arguments)
        LocalMessageId.CONFIRMATION_UNCLEAR -> string(R.string.assistant_confirmation_unclear, arguments)
        LocalMessageId.OFFLINE_LIMITED -> string(R.string.assistant_offline_limited, arguments)
        LocalMessageId.BACKEND_UNREACHABLE -> string(R.string.assistant_backend_unreachable, arguments)
        LocalMessageId.NOT_SIGNED_IN -> string(R.string.assistant_not_signed_in, arguments)
        LocalMessageId.QUOTA_REACHED -> string(R.string.assistant_quota_reached, arguments)
        LocalMessageId.AI_UNAVAILABLE -> string(R.string.assistant_ai_unavailable, arguments)
        LocalMessageId.SERVER_ERROR -> string(R.string.assistant_server_error, arguments)
        LocalMessageId.SERVER_TOO_OLD -> string(R.string.assistant_server_too_old, arguments)
        LocalMessageId.RETRIES_EXHAUSTED -> string(R.string.assistant_retries_exhausted, arguments)
        LocalMessageId.STEP_LIMIT_REACHED -> string(R.string.assistant_step_limit, arguments)
        LocalMessageId.TIME_BUDGET_REACHED -> string(R.string.assistant_time_budget, arguments)
        LocalMessageId.MISSING_PERMISSION -> string(R.string.assistant_missing_permission, arguments)
        LocalMessageId.PROTOCOL_DONE -> string(R.string.assistant_protocol_done, arguments)
        LocalMessageId.PROTOCOL_STEP_FAILED -> context.getString(
            R.string.assistant_protocol_step_failed,
            arguments.getOrElse(0) { "" },
            arguments.getOrElse(1) { "" },
            reasonFor(arguments.getOrElse(2) { "" }),
        )
        LocalMessageId.PROTOCOL_SAVED -> string(R.string.assistant_protocol_saved, arguments)
        LocalMessageId.ACCESSIBILITY_UNAVAILABLE -> string(R.string.assistant_accessibility_unavailable, arguments)
        LocalMessageId.ACCESSIBILITY_BLIND -> string(R.string.assistant_accessibility_blind, arguments)
        LocalMessageId.ELEMENT_NOT_FOUND -> string(R.string.assistant_element_not_found, arguments)
        LocalMessageId.APP_NOT_FOUND -> string(R.string.assistant_app_not_found, arguments)
        LocalMessageId.AMBIGUOUS_TARGET -> string(R.string.assistant_ambiguous_target, arguments)
        LocalMessageId.NETWORK_UNAVAILABLE -> string(R.string.assistant_network_unavailable, arguments)
        LocalMessageId.TOOL_FAILED -> string(R.string.assistant_tool_failed, arguments)
    }

    /**
     * Why a step of a saved command did not work, in words for its author.
     *
     * The tool's own message is written for the model and in English; the
     * error code behind it is a small closed set, and every one of them has a
     * sentence that says what to change.
     */
    private fun reasonFor(reason: String): String {
        // The agent sends either a bare code or "CODE:CAPABILITY", so a
        // missing permission can say which one.
        val code = reason.substringBefore(':')
        val capability = reason.substringAfter(':', missingDelimiterValue = "")
        return context.getString(
            when (code) {
                "TARGET_NOT_FOUND" -> R.string.reason_target_not_found
                "SERVICE_UNAVAILABLE", "SERVICE_BLIND" -> R.string.reason_service
                // Accessibility is the one permission Android keeps switching
                // off by itself, so it gets the sentence that says what to do
                // rather than the one that says something is wrong.
                "MISSING_PERMISSION" -> if (capability == "ACCESSIBILITY") {
                    R.string.reason_permission_accessibility
                } else {
                    R.string.reason_permission
                }
                "APP_NOT_INSTALLED" -> R.string.reason_app_missing
                "INVALID_ARGUMENTS" -> R.string.reason_arguments
                "NETWORK_UNAVAILABLE" -> R.string.reason_network
                "TIMEOUT" -> R.string.reason_timeout
                else -> R.string.reason_unknown
            },
        )
    }

    private fun string(resource: Int, arguments: Array<String>): String =
        context.getString(resource, *arguments)

    /** One of the translated variants, chosen fresh each time. */
    private fun oneOf(arrayResource: Int): String {
        val variants = context.resources.getStringArray(arrayResource)
        return if (variants.isEmpty()) "" else variants.random()
    }
}
