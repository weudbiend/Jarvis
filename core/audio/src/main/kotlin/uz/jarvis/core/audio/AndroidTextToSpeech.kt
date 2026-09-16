package uz.jarvis.core.audio

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import uz.jarvis.domain.audio.TextToSpeechEngine
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Text-to-speech on Android's engine (README §11).
 *
 * Speech is interruptible: [stop] cancels immediately, which is what the voice
 * session calls the moment the user starts talking.
 */
class AndroidTextToSpeech(context: Context) : TextToSpeechEngine {

    private val speaking = MutableStateFlow(false)
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val ready = CompletableDeferred<Boolean>()
    private var utteranceCounter = 0L

    private val engine = TextToSpeech(context.applicationContext) { status ->
        ready.complete(status == TextToSpeech.SUCCESS)
    }.apply {
        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                speaking.value = true
            }

            override fun onDone(utteranceId: String?) {
                finish(utteranceId)
            }

            @Deprecated("Deprecated in Java", ReplaceWith("onError(utteranceId, errorCode)"))
            override fun onError(utteranceId: String?) {
                finish(utteranceId)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                finish(utteranceId)
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                finish(utteranceId)
            }
        })
    }

    override val isSpeaking: StateFlow<Boolean> = speaking.asStateFlow()

    override suspend fun prepare(languageTag: String): Boolean {
        if (!ready.await()) return false
        val locale = Locale.forLanguageTag(languageTag)
        return when (engine.setLanguage(locale)) {
            TextToSpeech.LANG_MISSING_DATA, TextToSpeech.LANG_NOT_SUPPORTED -> {
                // Fall back rather than going silent (README §29).
                engine.setLanguage(Locale.ENGLISH) >= TextToSpeech.LANG_AVAILABLE
            }

            else -> true
        }
    }

    override suspend fun speak(text: String, flush: Boolean) {
        if (text.isBlank() || !ready.await()) return
        val utteranceId = "jarvis-${utteranceCounter++}"
        val completion = CompletableDeferred<Unit>()
        pending[utteranceId] = completion
        val queueMode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val result = engine.speak(text, queueMode, Bundle(), utteranceId)
        if (result != TextToSpeech.SUCCESS) {
            pending.remove(utteranceId)
            return
        }
        completion.await()
    }

    override fun stop() {
        engine.stop()
        speaking.value = false
        pending.keys.toList().forEach(::finish)
    }

    override fun setSpeechRate(rate: Float) {
        engine.setSpeechRate(rate.coerceIn(MIN_RATE, MAX_RATE))
    }

    override fun setPitch(pitch: Float) {
        engine.setPitch(pitch.coerceIn(MIN_PITCH, MAX_PITCH))
    }

    override fun availableVoices(languageTag: String): List<String> {
        val locale = Locale.forLanguageTag(languageTag)
        return engine.voices
            .orEmpty()
            .filter { voice: Voice -> voice.locale.language == locale.language }
            .map { voice -> voice.name }
            .sorted()
    }

    override fun selectVoice(voiceName: String?) {
        if (voiceName == null) return
        engine.voices.orEmpty().firstOrNull { it.name == voiceName }?.let(engine::setVoice)
    }

    override fun shutdown() {
        stop()
        engine.shutdown()
    }

    private fun finish(utteranceId: String?) {
        val id = utteranceId ?: return
        pending.remove(id)?.complete(Unit)
        if (pending.isEmpty()) speaking.value = false
    }

    private companion object {
        const val MIN_RATE = 0.5f
        const val MAX_RATE = 2.0f
        const val MIN_PITCH = 0.5f
        const val MAX_PITCH = 2.0f
    }
}
