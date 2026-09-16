package uz.jarvis.core.voice

import android.service.voice.VoiceInteractionService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * System-level assistant integration (README §8).
 *
 * Being the device's digital assistant is what lets the user summon JARVIS the
 * way they summon any other assistant. The service itself only reports that it
 * is ready; the actual conversation is run by [VoiceSessionController].
 */
class JarvisVoiceInteractionService : VoiceInteractionService() {

    override fun onReady() {
        super.onReady()
        State.setReady(true)
    }

    override fun onShutdown() {
        State.setReady(false)
        super.onShutdown()
    }

    object State {
        private val ready = MutableStateFlow(false)
        val isReady: StateFlow<Boolean> = ready.asStateFlow()

        internal fun setReady(value: Boolean) {
            ready.value = value
        }
    }
}
