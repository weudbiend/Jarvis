package uz.jarvis.core.voice

import android.content.Intent
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.os.Bundle

/**
 * A `VoiceInteractionService` must name a recognition service, so JARVIS ships
 * one that delegates to the device's default recogniser.
 *
 * JARVIS does not try to be the system's speech recogniser — that is a separate
 * setting (`voice_recognition_service`) that this app never claims — so the
 * delegate below resolves to the platform recogniser, not back to this class.
 */
class JarvisRecognitionService : RecognitionService() {

    private var delegate: SpeechRecognizer? = null

    override fun onStartListening(recognizerIntent: Intent?, callback: Callback?) {
        val listener = callback ?: return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            listener.error(SpeechRecognizer.ERROR_CLIENT)
            return
        }
        val recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { delegate = it }
        recognizer.setRecognitionListener(DelegatingListener(listener))
        recognizer.startListening(
            recognizerIntent ?: Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH),
        )
    }

    override fun onCancel(callback: Callback?) {
        delegate?.cancel()
        release()
    }

    override fun onStopListening(callback: Callback?) {
        delegate?.stopListening()
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    private fun release() {
        delegate?.destroy()
        delegate = null
    }

    private class DelegatingListener(private val callback: Callback) : android.speech.RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = callback.readyForSpeech(params ?: Bundle())
        override fun onBeginningOfSpeech() = callback.beginningOfSpeech()
        override fun onRmsChanged(rmsdB: Float) = callback.rmsChanged(rmsdB)
        override fun onBufferReceived(buffer: ByteArray?) = callback.bufferReceived(buffer ?: ByteArray(0))
        override fun onEndOfSpeech() = callback.endOfSpeech()
        override fun onError(error: Int) = callback.error(error)
        override fun onResults(results: Bundle?) = callback.results(results ?: Bundle())
        override fun onPartialResults(partialResults: Bundle?) =
            callback.partialResults(partialResults ?: Bundle())

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }
}
