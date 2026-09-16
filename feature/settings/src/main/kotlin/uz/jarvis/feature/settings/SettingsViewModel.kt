package uz.jarvis.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import uz.jarvis.domain.audio.TextToSpeechEngine
import uz.jarvis.domain.repository.AuthRepository
import uz.jarvis.domain.repository.ConversationRepository
import uz.jarvis.domain.repository.MemoryRepository
import uz.jarvis.domain.repository.SettingsRepository
import uz.jarvis.domain.repository.UsageRepository
import uz.jarvis.domain.settings.AssistantSettings
import uz.jarvis.domain.usage.AccountStatus
import uz.jarvis.domain.usage.UsageSummary

/** Backs the settings, usage, account and privacy screens. */
class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val usageRepository: UsageRepository,
    private val authRepository: AuthRepository,
    private val memoryRepository: MemoryRepository,
    private val conversationRepository: ConversationRepository,
    private val textToSpeech: TextToSpeechEngine,
) : ViewModel() {

    val settings: StateFlow<AssistantSettings> = settingsRepository.observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), AssistantSettings())

    val signedIn: StateFlow<Boolean> = authRepository.observeSignedIn()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), false)

    private val _account = MutableStateFlow<AccountStatus?>(null)
    val account: StateFlow<AccountStatus?> = _account.asStateFlow()

    private val _usage = MutableStateFlow<UsageSummary?>(null)
    val usage: StateFlow<UsageSummary?> = _usage.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    fun availableVoices(): List<String> = textToSpeech.availableVoices(settings.value.language.tag)

    fun update(transform: (AssistantSettings) -> AssistantSettings) {
        viewModelScope.launch {
            val before = settingsRepository.current()
            settingsRepository.update(transform)
            val updated = settingsRepository.current()

            // Apply immediately so the user hears the change (README §11).
            textToSpeech.setSpeechRate(updated.voice.speechRate)
            textToSpeech.setPitch(updated.voice.pitch)
            textToSpeech.selectVoice(updated.voice.voiceName)

            // Turning sync on has to do something visible: push what is already
            // stored, rather than only applying to future entries.
            if (!before.privacy.syncMemoryToCloud && updated.privacy.syncMemoryToCloud) {
                memoryRepository.syncPending()
            }
        }
    }

    fun refreshUsage() {
        viewModelScope.launch {
            usageRepository.summary()
                .onSuccess { summary ->
                    _usage.value = summary
                    _error.value = null
                }
                .onFailure { error -> _error.value = error.message ?: "Could not load usage" }
        }
    }

    fun refreshAccount() {
        viewModelScope.launch {
            authRepository.accountStatus()
                .onSuccess { status -> _account.value = status }
                .onFailure { error -> _error.value = error.message }
        }
    }

    fun login(email: String, password: String) = authenticate { authRepository.login(email, password) }

    fun register(email: String, password: String) = authenticate { authRepository.register(email, password) }

    fun logout() {
        viewModelScope.launch {
            authRepository.logout()
            _account.value = null
            _usage.value = null
        }
    }

    fun clearConversations() {
        viewModelScope.launch { conversationRepository.clearAll() }
    }

    fun forgetAllMemory() {
        viewModelScope.launch { memoryRepository.forgetAll() }
    }

    fun deleteAccount() {
        viewModelScope.launch {
            _busy.value = true
            authRepository.deleteAccount()
                .onSuccess {
                    // Local data goes too — the account is gone (README §56).
                    memoryRepository.forgetAll()
                    conversationRepository.clearAll()
                    _account.value = null
                }
                .onFailure { error -> _error.value = error.message ?: "Could not delete the account" }
            _busy.value = false
        }
    }

    private fun authenticate(block: suspend () -> Result<Unit>) {
        viewModelScope.launch {
            _busy.value = true
            _error.value = null
            block().onFailure { error -> _error.value = error.message ?: "Sign-in failed" }
                .onSuccess { refreshAccount() }
            _busy.value = false
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
