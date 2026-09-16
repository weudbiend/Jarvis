package uz.jarvis.core.audio

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer as PlatformRecognizer
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import uz.jarvis.domain.audio.SpeechError
import uz.jarvis.domain.audio.SpeechEvent
import uz.jarvis.domain.audio.SpeechRecognizer

/**
 * Speech-to-text on the platform recognizer (README §10).
 *
 * The rest of the app depends on [SpeechRecognizer], not on this class, so a
 * cloud provider can replace it without touching the voice pipeline.
 */
class AndroidSpeechRecognizer(
    private val context: Context,
    private val preferOffline: Boolean = true,
) : SpeechRecognizer {

    override val isAvailable: Boolean
        get() = PlatformRecognizer.isRecognitionAvailable(context)

    override fun listen(languageTag: String): Flow<SpeechEvent> = callbackFlow {
        if (!isAvailable) {
            trySend(SpeechEvent.Error(SpeechError.UNAVAILABLE, "No speech recogniser on this device"))
            close()
            return@callbackFlow
        }

        val recognizer = PlatformRecognizer.createSpeechRecognizer(context)
        val listener = object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                trySend(SpeechEvent.ReadyForSpeech)
            }

            override fun onBeginningOfSpeech() = Unit

            override fun onRmsChanged(rmsdB: Float) {
                trySend(SpeechEvent.RmsChanged(rmsdB))
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() = Unit

            override fun onError(error: Int) {
                trySend(SpeechEvent.Error(error.toSpeechError(), describe(error)))
                close()
            }

            override fun onResults(results: Bundle?) {
                val text = results
                    ?.getStringArrayList(PlatformRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    .orEmpty()
                if (text.isBlank()) {
                    trySend(SpeechEvent.Error(SpeechError.NO_MATCH, "I didn't catch that"))
                } else {
                    trySend(SpeechEvent.FinalTranscript(text))
                }
                close()
            }

            override fun onPartialResults(partialResults: Bundle?) {
                partialResults
                    ?.getStringArrayList(PlatformRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?.let { trySend(SpeechEvent.PartialTranscript(it)) }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        }

        recognizer.setRecognitionListener(listener)
        recognizer.startListening(intentFor(languageTag))

        awaitClose {
            // Cancelling the collector must release the microphone (README §12).
            recognizer.stopListening()
            recognizer.destroy()
        }
    }.flowOn(Dispatchers.Main)

    private fun intentFor(languageTag: String) =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            if (preferOffline && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                // Keep audio on the device when the model is installed (README §34).
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
        }

    private fun describe(error: Int): String = when (error) {
        PlatformRecognizer.ERROR_AUDIO -> "Microphone error"
        PlatformRecognizer.ERROR_CLIENT -> "Recogniser client error"
        PlatformRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is missing"
        PlatformRecognizer.ERROR_NETWORK -> "Network error"
        PlatformRecognizer.ERROR_NETWORK_TIMEOUT -> "Network timed out"
        PlatformRecognizer.ERROR_NO_MATCH -> "I didn't catch that"
        PlatformRecognizer.ERROR_RECOGNIZER_BUSY -> "The recogniser is busy"
        PlatformRecognizer.ERROR_SERVER -> "Recognition server error"
        PlatformRecognizer.ERROR_SPEECH_TIMEOUT -> "I didn't hear anything"
        else -> "Speech recognition failed"
    }

    private fun Int.toSpeechError(): SpeechError = when (this) {
        PlatformRecognizer.ERROR_NO_MATCH -> SpeechError.NO_MATCH
        PlatformRecognizer.ERROR_SPEECH_TIMEOUT -> SpeechError.SPEECH_TIMEOUT
        PlatformRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechError.PERMISSION_DENIED
        PlatformRecognizer.ERROR_NETWORK, PlatformRecognizer.ERROR_NETWORK_TIMEOUT -> SpeechError.NETWORK
        PlatformRecognizer.ERROR_RECOGNIZER_BUSY -> SpeechError.RECOGNIZER_BUSY
        else -> SpeechError.UNKNOWN
    }
}
