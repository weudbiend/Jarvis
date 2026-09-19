package uz.jarvis.feature.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import uz.jarvis.core.voice.VoiceSessionController
import uz.jarvis.core.voice.VoiceSessionState
import uz.jarvis.domain.assistant.ConversationMessage
import uz.jarvis.domain.permission.DeviceCapability
import uz.jarvis.domain.permission.PermissionState
import uz.jarvis.domain.permission.PermissionStatus
import uz.jarvis.domain.repository.ConversationRepository

/**
 * State for the assistant surface.
 *
 * The screen is voice-first (README §37): the chat transcript is there for
 * reference, but the primary control is the microphone.
 */
class AssistantViewModel(
    private val voiceSession: VoiceSessionController,
    private val conversations: ConversationRepository,
    permissions: StateFlow<List<PermissionStatus>>,
    /**
     * Whether there is a session with the backend at all.
     *
     * Without one every request dies before it leaves the phone — the trace
     * says "gateway: NotSignedIn" and the user hears a failure that looks
     * exactly like a broken microphone. It is worth a line on the screen.
     */
    signedIn: StateFlow<Boolean>,
    /**
     * True when the accessibility service is bound and handing over nothing.
     *
     * The switch says granted, the service is running, and every look at the
     * screen comes back empty — so the assistant opens an app, cannot see it,
     * and opens it again. From the outside that is an assistant with no
     * judgement, and the remedy is not a permission: it is off and on again.
     */
    screenBlind: StateFlow<Boolean>,
    private val conversationId: String = "default",
) : ViewModel() {

    val state: StateFlow<AssistantUiState> = combine(
        voiceSession.state,
        conversations.observe(conversationId),
        permissions,
        signedIn,
        screenBlind,
    ) { session, messages, permissionStatuses, hasSession, blind ->
        AssistantUiState(
            session = session,
            messages = messages,
            signedIn = hasSession,
            screenBlind = blind,
            missingCriticalCapabilities = permissionStatuses
                .filter { !it.isGranted && !it.requirement.optional }
                .map { it.capability },
            accessibilityReady = permissionStatuses
                .firstOrNull { it.capability == DeviceCapability.ACCESSIBILITY }
                ?.isGranted == true,
            // A switch that is on with a service that is not running is not a
            // permission the user has withheld, and telling them to grant it
            // sends them to a settings page that already says yes. It needs
            // turning off and on again, which is a different sentence.
            stoppedCapabilities = permissionStatuses
                .filter { it.state == PermissionState.ENABLED_BUT_NOT_RUNNING }
                .map { it.capability },
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = AssistantUiState(),
    )

    fun onMicrophoneTapped() {
        val session = voiceSession.state.value
        if (session.isListening) voiceSession.stopListening() else voiceSession.startListening()
    }

    fun onSend(text: String) = voiceSession.submitText(text)

    fun onConfirm() = voiceSession.confirmPending()

    fun onDecline() = voiceSession.declinePending()

    fun onCancel() = voiceSession.cancelCurrentTurn()

    fun onClearConversation() {
        viewModelScope.launch { conversations.clear(conversationId) }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

data class AssistantUiState(
    val session: VoiceSessionState = VoiceSessionState(),
    val messages: List<ConversationMessage> = emptyList(),
    val missingCriticalCapabilities: List<DeviceCapability> = emptyList(),
    val accessibilityReady: Boolean = false,
    /** Switched on, but Android is not running them. */
    val stoppedCapabilities: List<DeviceCapability> = emptyList(),
    /** False when nothing can be asked of the backend until the user signs in. */
    val signedIn: Boolean = true,
    /** True when the service is on but Android hands it no screen at all. */
    val screenBlind: Boolean = false,
)
