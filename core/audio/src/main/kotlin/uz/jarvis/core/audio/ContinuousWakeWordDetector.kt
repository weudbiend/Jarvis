package uz.jarvis.core.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import uz.jarvis.core.common.Clock
import uz.jarvis.core.common.Logger
import uz.jarvis.core.common.NoOpLogger
import uz.jarvis.core.common.WakeWordMatch
import uz.jarvis.domain.audio.SpeechError
import uz.jarvis.domain.audio.SpeechEvent
import uz.jarvis.domain.audio.SpeechRecognizer
import uz.jarvis.domain.audio.WakeWordDetection
import uz.jarvis.domain.audio.WakeWordDetector

/**
 * Listens for the wake word, and hands over the command said with it
 * (README §9).
 *
 * The recogniser runs in a loop: one session, then the next. That is the whole
 * design, and it is deliberate — the obvious alternative is to watch the
 * microphone's volume and only start recognising once someone is clearly
 * speaking, which saves battery and does not work. By the time the recogniser
 * has started, the wake word has already been said; it hears whatever comes
 * after it and never matches. Worse, it then has to open a second session to
 * ask for the command the user already gave, so JARVIS beeped at people and
 * then did not hear them.
 *
 * Here the wake word and the command arrive in the same transcript — "Jarvis,
 * open Telegram" is one sentence to the recogniser, and
 * [WakeWordDetection.command] carries the part after the name. Nothing has to
 * be said twice.
 *
 * The cost is honest: the recogniser runs whenever the wake word is switched
 * on, which uses more battery than a keyword model in the phone's audio chip
 * would. That is what the assistants shipped by the phone's maker use, and it
 * is not available to an installed app. [WakeWordDetector] stays an interface
 * so one can be dropped in if that ever changes (README §9).
 */
class ContinuousWakeWordDetector(
    private val context: Context,
    private val recognizer: SpeechRecognizer,
    private val wakeWordProvider: () -> String,
    private val languageTagProvider: () -> String,
    private val cue: RecognitionCue = RecognitionCue(context),
    private val logger: Logger = NoOpLogger,
    private val clock: Clock = Clock.SYSTEM,
) : WakeWordDetector {

    override val wakeWord: String get() = wakeWordProvider()

    override val isAvailable: Boolean
        get() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED && recognizer.isAvailable

    override fun detections(): Flow<WakeWordDetection> = flow {
        if (!isAvailable) return@flow

        var failures = 0
        try {
            while (currentCoroutineContext().isActive) {
                when (val outcome = listenOnce()) {
                    is Outcome.Heard -> {
                        failures = 0
                        val match = WakeWordMatch.find(outcome.text, wakeWordProvider())
                        if (match != null) {
                            logger.debug(TAG, "Wake word heard, command: ${match.command.isNotEmpty()}")
                            emit(WakeWordDetection(clock.nowEpochMillis(), match.confidence, match.command))
                        }
                        delay(BETWEEN_SESSIONS_MILLIS)
                    }

                    // Silence, or a sentence the recogniser could not make out.
                    // Both are the normal case for a microphone left open in a
                    // quiet room, and neither is a reason to slow down.
                    Outcome.NothingSaid -> {
                        failures = 0
                        delay(BETWEEN_SESSIONS_MILLIS)
                    }

                    Outcome.Unusable -> return@flow

                    Outcome.Failed -> {
                        // A busy recogniser, a dropped network, a vendor
                        // hiccup: back off so a broken microphone does not spin
                        // the CPU, but keep trying — the user asked for the
                        // wake word and never hears about this.
                        failures++
                        delay(backoffMillis(failures))
                    }
                }
            }
        } finally {
            cue.releaseAll()
        }
    }

    private sealed interface Outcome {
        data class Heard(val text: String) : Outcome
        data object NothingSaid : Outcome
        /** The microphone is gone for good — permission revoked, no recogniser. */
        data object Unusable : Outcome
        data object Failed : Outcome
    }

    /** Runs one recognition session and reports what came of it. */
    private suspend fun listenOnce(): Outcome = coroutineScope {
        // The chime plays as the session opens, so the silence only has to
        // cover its first moment. Holding it for the whole session would
        // swallow the user's notification sounds too, because this loop runs
        // the entire time the wake word is switched on.
        val quietStart = launch {
            cue.silence()
            try {
                delay(CUE_WINDOW_MILLIS)
            } finally {
                cue.restore()
            }
        }

        try {
            val event = recognizer.listen(languageTagProvider()).first { event ->
                event is SpeechEvent.FinalTranscript || event is SpeechEvent.Error
            }
            when (event) {
                is SpeechEvent.FinalTranscript -> Outcome.Heard(event.text)
                is SpeechEvent.Error -> when (event.reason) {
                    SpeechError.NO_MATCH, SpeechError.SPEECH_TIMEOUT -> Outcome.NothingSaid
                    SpeechError.PERMISSION_DENIED, SpeechError.UNAVAILABLE -> Outcome.Unusable
                    else -> Outcome.Failed
                }

                else -> Outcome.NothingSaid
            }
        } catch (error: NoSuchElementException) {
            Outcome.Failed
        } finally {
            // Cancelling still runs the restore above, so the sound comes back
            // whether the session ended early or ran its course.
            quietStart.cancel()
        }
    }

    private fun backoffMillis(failures: Int): Long {
        val grown = BACKOFF_START_MILLIS shl minOf(failures - 1, BACKOFF_MAX_SHIFTS)
        return minOf(grown, BACKOFF_CEILING_MILLIS)
    }

    private companion object {
        const val TAG = "WakeWord"

        /** Long enough for the platform to release the microphone cleanly. */
        const val BETWEEN_SESSIONS_MILLIS = 300L

        /** Long enough for the opening chime, short enough to miss little else. */
        const val CUE_WINDOW_MILLIS = 700L
        const val BACKOFF_START_MILLIS = 1_000L
        const val BACKOFF_CEILING_MILLIS = 15_000L
        const val BACKOFF_MAX_SHIFTS = 4
    }
}
