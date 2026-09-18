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
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import uz.jarvis.domain.audio.SpeechError
import uz.jarvis.domain.audio.SpeechEvent
import uz.jarvis.domain.audio.SpeechRecognizer
import uz.jarvis.core.common.Logger
import uz.jarvis.core.common.NoOpLogger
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
     * Whether to go straight to the on-device model instead of trying the
     * network one first.
     *
     * Off by default: the online models are markedly more accurate, and the
     * on-device ones fail expensively — instead of refusing they return a
     * confident word from the wrong language, which reaches the assistant as a
     * real request. But "prefer online" must not mean "online or nothing", so
     * [listen] falls back on its own when the network cannot carry it.
     */
    private val preferOffline: Boolean = false,
    /**
     * Where every session start and every failure is recorded.
     *
     * Not decoration. Each start of this recogniser is a chime on most phones,
     * and each failure is a microphone that closed before its owner finished
     * speaking — both of which are reported as "it keeps beeping" and "it turns
     * itself off", and neither of which anybody can tell apart afterwards
     * without a line saying which happened and why.
     */
    private val logger: Logger = NoOpLogger,
) : SpeechRecognizer {

    override val isAvailable: Boolean
        get() = PlatformRecognizer.isRecognitionAvailable(context) &&
            RecognitionServices.external(context) != null

    /**
     * One utterance, with the on-device model as the safety net.
     *
     * A recogniser that needs the network gives nothing at all on a bad
     * connection — and it does not fail quietly, it fails every few seconds,
     * for as long as the wake word is on, with the chime that opening a session
     * plays. On a phone at a few kilobytes a second that is the whole
     * experience: constant noise and never a word recognised. So a session lost
     * to the network is retried once against the model on the device, which is
     * worse at the job but present.
     *
     * Only network failures fall back. "I didn't catch that" means the
     * recogniser worked and heard nothing, and asking a second one the same
     * question would just cost another beep.
     */
    override fun listen(languageTag: String): Flow<SpeechEvent> = flow {
        var networkFailed = false
        session(languageTag, offline = preferOffline).collect { event ->
            val lostToNetwork = event is SpeechEvent.Error &&
                event.reason == SpeechError.NETWORK &&
                !preferOffline
            if (lostToNetwork) {
                // Swallow the failure rather than report it: the caller only
                // needs to know the outcome of the attempt that ran last.
                networkFailed = true
            } else {
                emit(event)
            }
        }
        if (networkFailed) {
            session(languageTag, offline = true).collect { emit(it) }
        }
    }

    private fun session(languageTag: String, offline: Boolean): Flow<SpeechEvent> = callbackFlow {
        if (!isAvailable) {
            trySend(SpeechEvent.Error(SpeechError.UNAVAILABLE, "No speech recogniser on this device"))
            close()
            return@callbackFlow
        }

        // Bound by name, never by the system default. The default can be
        // JARVIS itself — the user can pick it in settings — and binding to it
        // then means binding to ourselves, which produces no error and no
        // result, just silence.
        val engine = RecognitionServices.external(context)
        if (engine == null) {
            trySend(
                SpeechEvent.Error(
                    SpeechError.UNAVAILABLE,
                    "This phone has no speech recogniser other than JARVIS itself",
                ),
            )
            close()
            return@callbackFlow
        }

        val recognizer = PlatformRecognizer.createSpeechRecognizer(context, engine)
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
                logger.info(TAG, "Recognition ended: code=$error ${describe(error)}")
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
        logger.info(TAG, "Recognition session starting: $languageTag offline=$offline")
        recognizer.startListening(intentFor(languageTag, offline))

        awaitClose {
            // Cancelling the collector must release the microphone (README §12).
            recognizer.stopListening()
            recognizer.destroy()
        }
    }.flowOn(Dispatchers.Main)

    private fun intentFor(languageTag: String, offline: Boolean) =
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
            if (offline && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                // Keep the audio on the device — asked for, or fallen back to
                // because the network could not carry the session (README §34).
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
        const val TAG = "SpeechRecognizer"

        /** How many rankings to ask the platform for. */
        const val MAX_RESULTS = 5

        /** How many of them travel with the transcript. */
        const val MAX_ALTERNATIVES = 4

        /*
         * How long the microphone stays open around a person thinking.
         *
         * These were 1.5s, 1.2s and 0.8s, and the phone was closing the
         * microphone before its owner had started talking: JARVIS answers to its
         * name out loud, the user waits for it to finish, draws breath — and by
         * then the session had ended with "I didn't hear anything". "Голосовой
         * ввод всё равно выключается через 2 секунды, я не успеваю ему дать
         * команду" is this, measured.
         *
         * MINIMUM is the one that buys the time: the recogniser may not stop
         * recording before it, whatever the silence looks like. It is also the
         * one the phone demonstrably honours — with it at 3s every session in
         * the log lasted 3.2s and ended having heard nothing, because JARVIS
         * spends the first two seconds answering to its name and the user is
         * still drawing breath when the microphone closes. Five seconds is the
         * gap between the end of the greeting and a person who has decided what
         * to say. The cost is that a short command waits for the rest of the
         * five seconds before it is acted on.
         */
        const val COMPLETE_SILENCE_MILLIS = 2_500
        const val POSSIBLY_COMPLETE_SILENCE_MILLIS = 1_800
        const val MINIMUM_SPEECH_MILLIS = 5_000
    }
}
