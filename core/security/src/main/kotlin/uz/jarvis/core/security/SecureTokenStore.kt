package uz.jarvis.core.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.KeyStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import uz.jarvis.core.common.Logger
import uz.jarvis.core.common.NoOpLogger

/**
 * Stores the session token from our backend, encrypted at rest.
 *
 * The APK holds no AI provider key — only a token for our own API (README §30),
 * and that token is kept in EncryptedSharedPreferences, backed by the Android
 * keystore.
 */
class SecureTokenStore(
    context: Context,
    private val logger: Logger = NoOpLogger,
) {

    /**
     * How the session is being kept, in words, for the diagnostics screen.
     *
     * This is not decoration. When the token is held in memory the phone is
     * signed out again the moment the process is recycled — which on this
     * hardware is constantly — and every request comes back "not signed in"
     * with a working account, a working network and a working server. That
     * failure was indistinguishable from a broken microphone from the outside.
     */
    var storage: String = "encrypted"
        private set

    private val preferences: SharedPreferences = openStorage(context, logger)

    private fun openStorage(context: Context, logger: Logger): SharedPreferences {
        runCatching { create(context) }.onSuccess { return it }.onFailure { error ->
            logger.warn(TAG, "Encrypted storage would not open; discarding it and trying once more", error)
        }

        /*
         * Second attempt, on a clean slate.
         *
         * A keystore entry and the file it encrypted can come apart — a
         * restore from backup, an update that changed the signing key, a
         * vendor keystore that lost the alias — and from then on every open
         * throws. The data behind it is one session token, which is
         * re-obtainable by signing in, so it is worth far less than the
         * ability to store the next one. Delete both and try again.
         */
        runCatching {
            context.deleteSharedPreferences(FILE_NAME)
            KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }.deleteEntry(MASTER_KEY_ALIAS)
            create(context)
        }.onSuccess {
            storage = "encrypted (rebuilt after a keystore failure — sign in again)"
            return it
        }.onFailure { error ->
            logger.error(TAG, "Encrypted storage unavailable; the session will not persist", error)
        }

        // A broken keystore must not brick the app, and it must not silently
        // downgrade to plaintext either. In memory it is, and the diagnostics
        // screen says so out loud.
        storage = "in memory only — the session is lost whenever the app is recycled"
        return InMemorySharedPreferences()
    }

    private fun create(context: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(context, MASTER_KEY_ALIAS)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    private val signedIn = MutableStateFlow(accessToken() != null)
    val isSignedIn: StateFlow<Boolean> = signedIn.asStateFlow()

    fun accessToken(): String? = preferences.getString(KEY_ACCESS_TOKEN, null)

    fun refreshToken(): String? = preferences.getString(KEY_REFRESH_TOKEN, null)

    fun expiresAtEpochMillis(): Long = preferences.getLong(KEY_EXPIRES_AT, 0L)

    fun save(accessToken: String, refreshToken: String?, expiresAtEpochMillis: Long) {
        preferences.edit()
            .putString(KEY_ACCESS_TOKEN, accessToken)
            .putString(KEY_REFRESH_TOKEN, refreshToken)
            .putLong(KEY_EXPIRES_AT, expiresAtEpochMillis)
            .apply()
        signedIn.value = true
    }

    fun clear() {
        preferences.edit().clear().apply()
        signedIn.value = false
    }

    /**
     * One line for the diagnostics screen: is there a session, and until when.
     *
     * "gateway: NotSignedIn" in a trace is the end of the story on the phone —
     * the request never left. Saying so where the user is already looking turns
     * it into something they can act on.
     */
    fun describe(nowEpochMillis: Long): String {
        val token = accessToken()
        if (token == null) return "not signed in — Settings → Account ($storage)"
        val expiry = expiresAtEpochMillis()
        val remaining = when {
            expiry <= 0L -> "no expiry recorded"
            expiry <= nowEpochMillis -> "EXPIRED — sign in again"
            else -> "${(expiry - nowEpochMillis) / 86_400_000L} days left"
        }
        return "signed in, $remaining ($storage)"
    }

    private companion object {
        const val TAG = "SecureTokenStore"
        const val FILE_NAME = "jarvis_session"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        val MASTER_KEY_ALIAS: String = MasterKey.DEFAULT_MASTER_KEY_ALIAS
        const val KEY_ACCESS_TOKEN = "access_token"
        const val KEY_REFRESH_TOKEN = "refresh_token"
        const val KEY_EXPIRES_AT = "expires_at"
    }
}

/** Last-resort fallback so a failing keystore degrades instead of crashing. */
private class InMemorySharedPreferences : SharedPreferences {
    private val values = mutableMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = values.toMutableMap()
    override fun getString(key: String?, defValue: String?): String? = values[key] as? String ?: defValue
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        @Suppress("UNCHECKED_CAST")
        (values[key] as? MutableSet<String>) ?: defValues

    override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
    override fun contains(key: String?): Boolean = values.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val staged = mutableMapOf<String, Any?>()
        private var clearRequested = false

        override fun putString(key: String, value: String?) = apply { staged[key] = value }
        override fun putStringSet(key: String, value: MutableSet<String>?) = apply { staged[key] = value }
        override fun putInt(key: String, value: Int) = apply { staged[key] = value }
        override fun putLong(key: String, value: Long) = apply { staged[key] = value }
        override fun putFloat(key: String, value: Float) = apply { staged[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { staged[key] = value }
        override fun remove(key: String) = apply { staged[key] = null }
        override fun clear() = apply { clearRequested = true }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (clearRequested) values.clear()
            staged.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
        }
    }
}
