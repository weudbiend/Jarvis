package uz.jarvis.domain.assistant

/**
 * Why a reasoning turn could not be answered.
 *
 * "Could not reach the server" was once said for every one of these, which is
 * true for exactly one of them and useless for the rest: a user who is simply
 * signed out was told to check their connection. The agent loop has no business
 * knowing about HTTP, so the gateway translates status codes into these and the
 * loop turns them into something a person can act on.
 */
sealed class AssistantGatewayFailure(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {

    /** No network, no DNS, no TLS — nothing answered. */
    class Unreachable(cause: Throwable) : AssistantGatewayFailure("backend unreachable", cause)

    /** 401: there is no session, or it has expired. */
    class NotSignedIn : AssistantGatewayFailure("not signed in")

    /** 429: rate limited, or the daily quota is spent. */
    class QuotaReached : AssistantGatewayFailure("quota reached")

    /** 502: the backend is healthy but its AI provider is not. */
    class AiUnavailable : AssistantGatewayFailure("ai provider unavailable")

    /** Any other 4xx or 5xx. */
    class ServerError(val code: Int) : AssistantGatewayFailure("server error $code")
}
