package uz.jarvis.data.repository

import kotlinx.coroutines.flow.Flow
import uz.jarvis.core.security.SecureTokenStore
import uz.jarvis.data.remote.AuthRequest
import uz.jarvis.data.remote.AuthResponse
import uz.jarvis.data.remote.JarvisApi
import uz.jarvis.domain.repository.AuthRepository
import uz.jarvis.domain.repository.UsageRepository
import uz.jarvis.domain.usage.AccountStatus
import uz.jarvis.domain.usage.UsageSummary
import java.io.IOException

/**
 * Account and session (README §31).
 *
 * The token lives in [SecureTokenStore]; nothing here writes credentials to
 * ordinary storage or to logs.
 */
class AuthRepositoryImpl(
    private val api: JarvisApi,
    private val tokenStore: SecureTokenStore,
    private val onSignedOut: suspend () -> Unit = {},
) : AuthRepository {

    override fun observeSignedIn(): Flow<Boolean> = tokenStore.isSignedIn

    override suspend fun register(email: String, password: String): Result<Unit> =
        authenticate { api.register(AuthRequest(email, password)) }

    override suspend fun login(email: String, password: String): Result<Unit> =
        authenticate { api.login(AuthRequest(email, password)) }

    override suspend fun logout() {
        runCatching { api.logout() }
        tokenStore.clear()
        onSignedOut()
    }

    override suspend fun deleteAccount(): Result<Unit> = try {
        api.deleteAccount()
        tokenStore.clear()
        onSignedOut()
        Result.success(Unit)
    } catch (error: IOException) {
        Result.failure(error)
    } catch (error: retrofit2.HttpException) {
        Result.failure(error)
    }

    override suspend fun accountStatus(): Result<AccountStatus> = try {
        val user = api.me()
        Result.success(
            AccountStatus(
                email = user.email,
                plan = user.plan,
                activeUntilEpochMillis = user.activeUntil,
                beta = user.beta,
            ),
        )
    } catch (error: IOException) {
        Result.failure(error)
    } catch (error: retrofit2.HttpException) {
        Result.failure(error)
    }

    private suspend fun authenticate(block: suspend () -> AuthResponse): Result<Unit> = try {
        val response = block()
        tokenStore.save(response.accessToken, response.refreshToken, response.expiresAt)
        Result.success(Unit)
    } catch (error: IOException) {
        Result.failure(IOException("Could not reach the JARVIS backend", error))
    } catch (error: retrofit2.HttpException) {
        Result.failure(
            IllegalStateException(
                when (error.code()) {
                    401 -> "Wrong email or password"
                    409 -> "That email is already registered"
                    else -> "Sign-in failed (HTTP ${error.code()})"
                },
            ),
        )
    }
}

class UsageRepositoryImpl(private val api: JarvisApi) : UsageRepository {

    override suspend fun summary(): Result<UsageSummary> = try {
        val dto = api.usage()
        Result.success(
            UsageSummary(
                periodStartEpochMillis = dto.periodStart,
                periodEndEpochMillis = dto.periodEnd,
                requestCount = dto.requestCount,
                inputTokens = dto.inputTokens,
                outputTokens = dto.outputTokens,
                estimatedCostUsd = dto.estimatedCostUsd,
                quotaRequests = dto.quotaRequests,
                quotaRemaining = dto.quotaRemaining,
            ),
        )
    } catch (error: IOException) {
        Result.failure(error)
    } catch (error: retrofit2.HttpException) {
        Result.failure(error)
    }
}
