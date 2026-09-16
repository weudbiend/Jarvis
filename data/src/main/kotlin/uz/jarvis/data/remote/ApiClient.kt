package uz.jarvis.data.remote

import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import retrofit2.Retrofit
import uz.jarvis.core.security.SecureTokenStore
import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit

/**
 * Builds the HTTP stack.
 *
 * HTTPS only (README §30), a bearer token from encrypted storage, and timeouts
 * short enough that a dead backend fails fast instead of hanging a voice turn.
 */
object ApiClient {

    val json: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    fun create(
        baseUrl: String,
        tokenStore: SecureTokenStore,
        debugLogging: Boolean = false,
        onUnauthorized: () -> Unit = {},
    ): JarvisApi {
        require(baseUrl.startsWith("https://") || baseUrl.startsWith("http://10.") || baseUrl.startsWith("http://localhost")) {
            "The backend URL must use HTTPS outside local development"
        }

        val client = OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .addInterceptor(AuthInterceptor(tokenStore, onUnauthorized))
            .apply {
                if (debugLogging) {
                    addInterceptor(
                        okhttp3.logging.HttpLoggingInterceptor().apply {
                            // Headers only: bodies can contain user speech (README §40).
                            level = okhttp3.logging.HttpLoggingInterceptor.Level.BASIC
                        },
                    )
                }
            }
            .build()

        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(JarvisApi::class.java)
    }

    private const val CONNECT_TIMEOUT_SECONDS = 10L
    private const val READ_TIMEOUT_SECONDS = 45L
}

private class AuthInterceptor(
    private val tokenStore: SecureTokenStore,
    private val onUnauthorized: () -> Unit,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val token = tokenStore.accessToken()
        val request = chain.request().newBuilder()
            .apply { if (token != null) header("Authorization", "Bearer $token") }
            .header("Accept", "application/json")
            .build()

        val response = chain.proceed(request)
        if (response.code == HTTP_UNAUTHORIZED) {
            // The session is gone; drop the token instead of retrying blindly.
            tokenStore.clear()
            onUnauthorized()
        }
        return response
    }

    private companion object {
        const val HTTP_UNAUTHORIZED = 401
    }
}
