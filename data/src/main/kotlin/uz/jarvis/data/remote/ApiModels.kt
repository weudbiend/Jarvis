package uz.jarvis.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Wire format between the APK and the JARVIS backend (README §31).
 *
 * The app never talks to the AI provider directly, so these types describe our
 * own versioned API, not the provider's.
 */

@Serializable
data class AuthRequest(val email: String, val password: String)

@Serializable
data class AuthResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_at") val expiresAt: Long,
    val user: UserDto,
)

@Serializable
data class UserDto(
    val id: String,
    val email: String,
    val plan: String = "beta",
    @SerialName("active_until") val activeUntil: Long? = null,
    val beta: Boolean = true,
)

@Serializable
data class AssistantMessageRequest(
    @SerialName("conversation_id") val conversationId: String,
    val message: String? = null,
    /** Other readings of the same utterance, best first. Empty for typed input. */
    @SerialName("transcript_alternatives") val transcriptAlternatives: List<String> = emptyList(),
    @SerialName("tool_results") val toolResults: List<ToolResultDto> = emptyList(),
    val tools: JsonArray,
    @SerialName("screen_context") val screenContext: String? = null,
    @SerialName("memory_context") val memoryContext: String? = null,
    @SerialName("conversation_context") val conversationContext: String? = null,
    @SerialName("device_context") val deviceContext: String? = null,
    val language: String,
    val tier: String,
    val step: Int = 0,
)

@Serializable
data class ToolResultDto(
    @SerialName("call_id") val callId: String,
    val tool: String,
    val ok: Boolean,
    val summary: String,
    val data: Map<String, String> = emptyMap(),
    val verified: Boolean = true,
)

@Serializable
data class AssistantMessageResponse(
    /** respond | tool_calls | ask_user | failed */
    val type: String,
    val text: String? = null,
    @SerialName("tool_calls") val toolCalls: List<ToolCallDto> = emptyList(),
    val recoverable: Boolean = true,
    val usage: UsageDto? = null,
)

@Serializable
data class ToolCallDto(
    val id: String,
    val name: String,
    val arguments: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class UsageDto(
    val model: String,
    @SerialName("input_tokens") val inputTokens: Int,
    @SerialName("output_tokens") val outputTokens: Int,
    @SerialName("estimated_cost_usd") val estimatedCostUsd: Double,
)

@Serializable
data class VisionRequest(
    val question: String? = null,
    /** Base64-encoded PNG. Sent only for the one question being asked. */
    @SerialName("image_base64") val imageBase64: String,
    val language: String,
)

@Serializable
data class VisionResponse(val description: String)

@Serializable
data class WebSearchRequest(val query: String, val language: String, val limit: Int = 5)

@Serializable
data class WebSearchResponse(val results: List<WebSearchResultDto> = emptyList())

@Serializable
data class WebSearchResultDto(val title: String, val url: String, val snippet: String)

@Serializable
data class MemoryDto(
    val id: String,
    val kind: String,
    val content: String,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("updated_at") val updatedAt: Long,
)

@Serializable
data class CreateMemoryRequest(val kind: String, val content: String)

@Serializable
data class UsageSummaryDto(
    @SerialName("period_start") val periodStart: Long,
    @SerialName("period_end") val periodEnd: Long,
    @SerialName("request_count") val requestCount: Int,
    @SerialName("input_tokens") val inputTokens: Int,
    @SerialName("output_tokens") val outputTokens: Int,
    @SerialName("estimated_cost_usd") val estimatedCostUsd: Double,
    @SerialName("quota_requests") val quotaRequests: Int? = null,
    @SerialName("quota_remaining") val quotaRemaining: Int? = null,
)

@Serializable
data class ConfigResponse(
    @SerialName("min_supported_version_code") val minSupportedVersionCode: Int = 1,
    @SerialName("latest_version_name") val latestVersionName: String? = null,
    @SerialName("download_url") val downloadUrl: String? = null,
    @SerialName("features") val features: Map<String, Boolean> = emptyMap(),
    /**
     * Which system prompt the server is running, as eight hex characters.
     *
     * Null from a server too old to report it — which is itself the answer to
     * the question this field exists for.
     */
    @SerialName("prompt") val prompt: String? = null,
)

@Serializable
data class ErrorResponse(val error: String, val code: String? = null)

/** One piece of a streamed answer. */
@Serializable
data class TextDelta(val delta: String)

/** A failure that arrived after the stream had already started. */
@Serializable
data class StreamError(val code: String, val message: String = "")
