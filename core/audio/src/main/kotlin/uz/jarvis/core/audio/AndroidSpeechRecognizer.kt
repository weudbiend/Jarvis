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
import uz.jarvis.domain.settings.AssistantLanguage

/**
 * Speech-to-text on the platform recognizer (README §10).
 *
 * The rest of the app depends on [SpeechRecognizer], not on this class, so a
 * cloud provider can replace it without touching the voice pipeline.
 */
class AndroidSpeechRecognizer(
    private val context: Context,
    /**
     * Whether to ask the platform to recognise without the network.
     *
     * Off by default, and that is a deliberate reversal. The on-device models
     * are noticeably weaker than the online ones, and their failure mode is the
     * expensive one: instead of refusing, they return a confident word from the
     * wrong language — a Russian command comes back as "accreditation". That
     * reaches the assistant as a real request and gets answered as one. Privacy
     * is a setting the user can turn on (README §34); silently trading accuracy
     * for it is not.
     */
    private val preferOffline: Boolean = false,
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
                // The recogniser returns its guesses ranked, and the top one is
                // not reliably the right one. Everything below it is reported
                // too, so the model can choose the reading that is actually a
                // command instead of being handed one word and no way back.
                val heard = results
                    ?.getStringArrayList(PlatformRecognizer.RESULTS_RECOGNITION)
                    ?.filter { it.isNotBlank() }
                    ?.distinct()
                    .orEmpty()
                if (heard.isEmpty()) {
                    trySend(SpeechEvent.Error(SpeechError.NO_MATCH, "I didn't catch that"))
                } else {
                    trySend(
                        SpeechEvent.FinalTranscript(
                            text = heard.first(),
                            alternatives = heard.drop(1).take(MAX_ALTERNATIVES),
                        ),
                    )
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
            // Naming the language twice is not redundant. EXTRA_LANGUAGE is a
            // hint some recognisers ignore in favour of the system locale,
            // which is how a Russian sentence ends up transcribed as English
            // words. The preference below is the one that is honoured.
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
            // Android 14 recognises several languages in one utterance and
            // switches between them. JARVIS ships in three, and the user speaks
            // all of them — a Russian speaker asking for an English channel name
            // is an ordinary request, not an edge case. High precision rather
            // than balanced: the switch should happen when the recogniser is
            // sure, because a wrong switch is exactly the failure this is meant
            // to fix.
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                putExtra(
                    RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH,
                    RecognizerIntent.LANGUAGE_SWITCH_HIGH_PRECISION,
                )
                putStringArrayListExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES,
                    ArrayList(supportedLanguageTags(languageTag)),
                )
            }
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, MAX_RESULTS)
            // People pause mid-sentence while deciding what to ask for. The
            // defaults cut them off after roughly a second, which arrives as a
            // truncated command — half a request the model then has to guess at.
            putExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
                COMPLETE_SILENCE_MILLIS,
            )
            putExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                POSSIBLY_COMPLETE_SILENCE_MILLIS,
            )
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, MINIMUM_SPEECH_MILLIS)
            if (preferOffline && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                // Keep audio on the device when the user asked for that (README §34).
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

    /**
     * The languages this utterance may be in, the spoken one first.
     *
     * Every language JARVIS ships in is allowed, because the user switches
     * between them mid-conversation and a recogniser locked to one of them has
     * to force what it hears into that language — which is how a Russian
     * command came back as the English word that sounded closest.
     */
    private fun supportedLanguageTags(preferred: String): List<String> =
        (listOf(preferred) + AssistantLanguage.entries.map { it.tag }).distinct()

    private companion object {
        /** How many rankings to ask the platform for. */
        const val MAX_RESULTS = 5

        /** How many of them travel with the transcript. */
        const val MAX_ALTERNATIVES = 4

        const val COMPLETE_SILENCE_MILLIS = 1_500
        const val POSSIBLY_COMPLETE_SILENCE_MILLIS = 1_200
        const val MINIMUM_SPEECH_MILLIS = 800
    }
}
