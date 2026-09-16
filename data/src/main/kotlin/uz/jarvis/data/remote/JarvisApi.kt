package uz.jarvis.data.remote

import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path

/** Versioned backend API (README §31 — "Use versioned APIs"). */
interface JarvisApi {

    @POST("api/v1/auth/register")
    suspend fun register(@Body request: AuthRequest): AuthResponse

    @POST("api/v1/auth/login")
    suspend fun login(@Body request: AuthRequest): AuthResponse

    @POST("api/v1/auth/logout")
    suspend fun logout()

    @DELETE("api/v1/account")
    suspend fun deleteAccount()

    @POST("api/v1/assistant/message")
    suspend fun assistantMessage(@Body request: AssistantMessageRequest): AssistantMessageResponse

    @POST("api/v1/assistant/vision")
    suspend fun vision(@Body request: VisionRequest): VisionResponse

    @POST("api/v1/assistant/search")
    suspend fun webSearch(@Body request: WebSearchRequest): WebSearchResponse

    @GET("api/v1/memory")
    suspend fun memory(): List<MemoryDto>

    @POST("api/v1/memory")
    suspend fun createMemory(@Body request: CreateMemoryRequest): MemoryDto

    @DELETE("api/v1/memory/{id}")
    suspend fun deleteMemory(@Path("id") id: String)

    @GET("api/v1/usage")
    suspend fun usage(): UsageSummaryDto

    @GET("api/v1/config")
    suspend fun config(): ConfigResponse

    @GET("api/v1/me")
    suspend fun me(): UserDto
}
