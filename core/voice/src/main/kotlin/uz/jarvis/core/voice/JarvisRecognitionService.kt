package uz.jarvis.core.voice

import android.content.Intent
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.os.Bundle
import uz.jarvis.core.audio.RecognitionServices

/**
 * A `VoiceInteractionService` must name a recognition service, so JARVIS ships
 * one that delegates to a recogniser on the device.
 *
 * It used to delegate through `createSpeechRecognizer(context)`, on the
 * reasoning that JARVIS never claims the system's `voice_recognition_service`
 * setting. It does not claim it — but declaring this service puts JARVIS in the
 * list the user picks that setting from, and a user who picks it turns that call
 * into a bind straight back to this class. Speech then stopped working
 * completely, with no error anywhere: a delegation loop does not fail, it just
 * never answers.
 *
 * So the delegate is resolved by name, from services that are not ours.
 */
class JarvisRecognitionService : RecognitionService() {

    private var delegate: SpeechRecognizer? = null

    override fun onStartListening(recognizerIntent: Intent?, callback: Callback?) {
        val listener = callback ?: return
        val engine = RecognitionServices.external(this)
        if (engine == null || !SpeechRecognizer.isRecognitionAvailable(this)) {
            listener.error(SpeechRecognizer.ERROR_CLIENT)
            return
        }
        val recognizer = SpeechRecognizer.createSpeechRecognizer(this, engine).also { delegate = it }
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
