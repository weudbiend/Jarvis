package uz.jarvis.domain.audio

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Speech-to-text behind an interface so the provider can be swapped
 * (README §10 — Android STT, a cloud provider, or something else later).
 */
interface SpeechRecognizer {
    val isAvailable: Boolean

    /**
     * Emits partial and final results for one utterance, then completes.
     * Cancelling the collecting coroutine stops the microphone.
     */
    fun listen(languageTag: String): Flow<SpeechEvent>
}

sealed interface SpeechEvent {
    data object ReadyForSpeech : SpeechEvent
    data class PartialTranscript(val text: String) : SpeechEvent
    /**
     * What the recogniser settled on, plus the readings it ranked below it.
     *
     * [alternatives] is what keeps a misheard command recoverable: the
     * recogniser routinely puts an English word on top of a Russian one that
     * sounds the same, and the reading that makes sense as a command is often
     * second or third in the list. Reporting only [text] throws that away.
     */
    data class FinalTranscript(
        val text: String,
        val alternatives: List<String> = emptyList(),
    ) : SpeechEvent
    data class RmsChanged(val rms: Float) : SpeechEvent
    data class Error(val reason: SpeechError, val message: String) : SpeechEvent
}

enum class SpeechError {
    NO_MATCH,
    SPEECH_TIMEOUT,
    PERMISSION_DENIED,
    NETWORK,
    RECOGNIZER_BUSY,
    UNAVAILABLE,
    UNKNOWN,
}

/**
 * Text-to-speech abstraction (README §11): interruptible, queued and
 * configurable, with the engine chosen at wiring time.
 */
interface TextToSpeechEngine {
    /**
     * Whether speech is coming out right now. A [StateFlow] rather than a plain
     * [Flow] because callers need the answer at an instant — deciding whether
     * "stop" is an interruption cannot wait for the next emission.
     */
    val isSpeaking: StateFlow<Boolean>

    suspend fun prepare(languageTag: String): Boolean

    /** Queues [text]; suspends until it has been spoken or interrupted. */
    suspend fun speak(text: String, flush: Boolean = false)

    /** Stops immediately — used when the user starts talking. */
    fun stop()

    fun setSpeechRate(rate: Float)
    fun setPitch(pitch: Float)
    fun availableVoices(languageTag: String): List<String>
    fun selectVoice(voiceName: String?)
    fun shutdown()
}

/**
 * Local wake-word detection (README §9). Raw audio must not be streamed to the
 * cloud just to spot the wake phrase, and the detector must be replaceable
 * without touching the rest of the voice stack.
 */
interface WakeWordDetector {
    val wakeWord: String
    val isAvailable: Boolean

    /** Emits once per detection while collected. */
    fun detections(): Flow<WakeWordDetection>
}

/**
 * A wake word that was heard, and whatever was said after it.
 *
 * [command] is the point of this type. People say "Jarvis, open Telegram" in
 * one breath, so a detector that reports only the moment of the wake word
 * throws the request away and has to ask for it again. A detector that cannot
 * supply it — a keyword model listening for one phrase, say — leaves it empty,
 * and the microphone opens for the command as before.
 */
data class WakeWordDetection(
    val atEpochMillis: Long,
    val confidence: Float,
    val command: String = "",
)
