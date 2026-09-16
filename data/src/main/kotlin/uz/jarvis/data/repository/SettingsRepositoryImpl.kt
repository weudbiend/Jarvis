package uz.jarvis.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import uz.jarvis.domain.repository.SettingsRepository
import uz.jarvis.domain.settings.AssistantLanguage
import uz.jarvis.domain.settings.AssistantSettings
import uz.jarvis.domain.settings.ConfirmationLevel
import uz.jarvis.domain.settings.PrivacySettings
import uz.jarvis.domain.settings.ResponseStyle
import uz.jarvis.domain.settings.Verbosity
import uz.jarvis.domain.settings.VoiceSettings

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "jarvis_settings")

/** Personalization storage (README §27) — plain preferences, no secrets. */
class SettingsRepositoryImpl(private val context: Context) : SettingsRepository {

    override fun observe(): Flow<AssistantSettings> =
        context.settingsDataStore.data.map(::toSettings)

    override suspend fun current(): AssistantSettings = toSettings(context.settingsDataStore.data.first())

    override suspend fun update(transform: (AssistantSettings) -> AssistantSettings) {
        context.settingsDataStore.edit { preferences ->
            val updated = transform(toSettings(preferences))
            preferences[Keys.LANGUAGE] = updated.language.tag
            preferences[Keys.STYLE] = updated.style.name
            preferences[Keys.VERBOSITY] = updated.verbosity.name
            preferences[Keys.CONFIRMATION] = updated.confirmationLevel.name
            preferences[Keys.AUTONOMOUS] = updated.autonomousMode
            preferences[Keys.WAKE_WORD] = updated.voice.wakeWord
            preferences[Keys.WAKE_WORD_ENABLED] = updated.voice.wakeWordEnabled
            preferences[Keys.SPEECH_RATE] = updated.voice.speechRate
            preferences[Keys.PITCH] = updated.voice.pitch
            preferences[Keys.INTERRUPT] = updated.voice.interruptOnUserSpeech
            updated.voice.voiceName?.let { preferences[Keys.VOICE_NAME] = it }
            preferences[Keys.MINIMISE_CLOUD] = updated.privacy.minimiseDataSentToCloud
            preferences[Keys.STORE_NOTIFICATIONS] = updated.privacy.storeNotificationHistory
            preferences[Keys.SYNC_MEMORY] = updated.privacy.syncMemoryToCloud
            preferences[Keys.DIAGNOSTICS] = updated.privacy.diagnosticsEnabled
        }
    }

    private fun toSettings(preferences: Preferences) = AssistantSettings(
        language = AssistantLanguage.fromTag(preferences[Keys.LANGUAGE]),
        style = preferences[Keys.STYLE]?.let { name ->
            runCatching { ResponseStyle.valueOf(name) }.getOrNull()
        } ?: ResponseStyle.FRIENDLY,
        verbosity = preferences[Keys.VERBOSITY]?.let { name ->
            runCatching { Verbosity.valueOf(name) }.getOrNull()
        } ?: Verbosity.NORMAL,
        confirmationLevel = preferences[Keys.CONFIRMATION]?.let { name ->
            runCatching { ConfirmationLevel.valueOf(name) }.getOrNull()
        } ?: ConfirmationLevel.ELEVATED_AND_ABOVE,
        autonomousMode = preferences[Keys.AUTONOMOUS] ?: true,
        voice = VoiceSettings(
            wakeWord = preferences[Keys.WAKE_WORD] ?: "jarvis",
            wakeWordEnabled = preferences[Keys.WAKE_WORD_ENABLED] ?: true,
            speechRate = preferences[Keys.SPEECH_RATE] ?: 1.0f,
            pitch = preferences[Keys.PITCH] ?: 1.0f,
            voiceName = preferences[Keys.VOICE_NAME],
            interruptOnUserSpeech = preferences[Keys.INTERRUPT] ?: true,
        ),
        privacy = PrivacySettings(
            minimiseDataSentToCloud = preferences[Keys.MINIMISE_CLOUD] ?: true,
            storeNotificationHistory = preferences[Keys.STORE_NOTIFICATIONS] ?: true,
            syncMemoryToCloud = preferences[Keys.SYNC_MEMORY] ?: false,
            diagnosticsEnabled = preferences[Keys.DIAGNOSTICS] ?: true,
        ),
    )

    private object Keys {
        val LANGUAGE = stringPreferencesKey("language")
        val STYLE = stringPreferencesKey("style")
        val VERBOSITY = stringPreferencesKey("verbosity")
        val CONFIRMATION = stringPreferencesKey("confirmation_level")
        val AUTONOMOUS = booleanPreferencesKey("autonomous")
        val WAKE_WORD = stringPreferencesKey("wake_word")
        val WAKE_WORD_ENABLED = booleanPreferencesKey("wake_word_enabled")
        val SPEECH_RATE = floatPreferencesKey("speech_rate")
        val PITCH = floatPreferencesKey("pitch")
        val VOICE_NAME = stringPreferencesKey("voice_name")
        val INTERRUPT = booleanPreferencesKey("interrupt_on_speech")
        val MINIMISE_CLOUD = booleanPreferencesKey("minimise_cloud")
        val STORE_NOTIFICATIONS = booleanPreferencesKey("store_notifications")
        val SYNC_MEMORY = booleanPreferencesKey("sync_memory")
        val DIAGNOSTICS = booleanPreferencesKey("diagnostics")
    }
}
