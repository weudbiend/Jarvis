package uz.jarvis.domain.assistant

/**
 * What JARVIS says back.
 *
 * Two sources, deliberately separated (§42 of the master instruction: user-facing
 * strings must not be hardcoded across Kotlin):
 *
 * - [Model] text already comes back in the user's language, because the backend
 *   tells the model which language to answer in.
 * - [Local] messages are the ones the app composes itself — cancellations,
 *   failures, confirmation prompts. They carry an id, not prose, and the Android
 *   layer renders them from string resources.
 */
sealed interface AssistantMessage {

    data class Model(val text: String) : AssistantMessage

    data class Local(
        val id: LocalMessageId,
        val arguments: List<String> = emptyList(),
    ) : AssistantMessage

    companion object {
        fun local(id: LocalMessageId, vararg arguments: String) = Local(id, arguments.toList())
    }
}

/**
 * Every sentence JARVIS can produce without the model.
 *
 * Adding one means adding a translation in each localised `strings.xml`; that is
 * the point — a missing translation becomes a compile-time resource error rather
 * than English leaking into an Uzbek conversation.
 */
enum class LocalMessageId {
    /**
     * JARVIS heard its name and nothing after it, so it answers and opens the
     * microphone for whatever comes next.
     *
     * Rendered from a set of variants rather than one sentence. This is the line
     * the user hears most often in a day, and hearing the same six words every
     * single time is the most robotic thing the assistant does.
     */
    WAKE_ACKNOWLEDGED,

    /**
     * The wake word gave the microphone back after failing repeatedly.
     *
     * Said rather than swallowed: a gate that dies quietly leaves the user
     * calling a name that nobody is listening for any more.
     */
    WAKE_WORD_STOPPED,

    /**
     * The microphone was open and produced neither words nor an error.
     *
     * It reads as "the recogniser gave up silently", which is different from
     * "you said nothing" only in whose fault it is — and the user needs the
     * same thing either way: to know they were not heard, and to say it again.
     */
    NOT_UNDERSTOOD,

    /** A deterministic local action finished. */
    ACK_DONE,

    /** Went back. */
    ACK_BACK,

    /** Returned to the home screen. */
    ACK_HOME,

    /** The user declined a confirmation. */
    CANCELLED,

    /** Sensitive action awaiting an explicit yes. Argument: what will happen. */
    CONFIRM_ACTION,

    /** The answer to a confirmation was neither yes nor no. Argument: the action. */
    CONFIRMATION_UNCLEAR,

    /** No network: only local tools are available. */
    OFFLINE_LIMITED,

    /** The backend could not be reached at all: no network, DNS or TLS. */
    BACKEND_UNREACHABLE,

    /** The backend answered 401: this device has no valid session. */
    NOT_SIGNED_IN,

    /** The backend answered 429: too many requests, or the daily quota is spent. */
    QUOTA_REACHED,

    /** The backend answered 502: it is up, but its AI provider is not. */
    AI_UNAVAILABLE,

    /** The backend answered 5xx. Argument: the status code. */
    SERVER_ERROR,

    /** The backend answered 400: it is older than this app and rejects its requests. */
    SERVER_TOO_OLD,

    /** Several tool calls failed in a row. */
    RETRIES_EXHAUSTED,

    /** The step limit was hit before the task finished. Argument: step count. */
    STEP_LIMIT_REACHED,

    /** The overall time budget for one request ran out. */
    TIME_BUDGET_REACHED,

    /** A capability is missing. Argument: capability name. */
    MISSING_PERMISSION,

    /** A protocol of the user's own ran to the end. Takes its name. */
    PROTOCOL_DONE,

    /** A protocol stopped part way. Takes its name and the step number. */
    PROTOCOL_STEP_FAILED,

    /** A protocol was saved under a name. Takes the name. */
    PROTOCOL_SAVED,

    /** The accessibility service is not running. */
    ACCESSIBILITY_UNAVAILABLE,

    /** It is running, and Android is handing it no screen content at all. */
    ACCESSIBILITY_BLIND,

    /** Nothing on screen matched. */
    ELEMENT_NOT_FOUND,

    /** The requested app is not installed. Argument: the failure detail. */
    APP_NOT_FOUND,

    /** Several things matched and the user must choose. Argument: the candidates. */
    AMBIGUOUS_TARGET,

    /** The device has no usable network. */
    NETWORK_UNAVAILABLE,

    /** Anything else a tool reported. Argument: the tool's own message. */
    TOOL_FAILED,
}

/**
 * Renders an [AssistantMessage] as text in the user's language.
 *
 * Implemented on Android against string resources; the agent layer stays free of
 * both Android and of English prose.
 */
fun interface AssistantMessageRenderer {
    fun render(message: AssistantMessage): String
}
