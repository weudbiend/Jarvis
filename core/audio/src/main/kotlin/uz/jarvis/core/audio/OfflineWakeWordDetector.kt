package uz.jarvis.core.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import org.vosk.Model
import org.vosk.Recognizer
import uz.jarvis.core.common.Clock
import uz.jarvis.core.common.Logger
import uz.jarvis.core.common.NoOpLogger
import uz.jarvis.core.common.WakeWordMatch
import uz.jarvis.domain.audio.WakeWordDetection
import uz.jarvis.domain.audio.WakeWordDetector
import kotlin.math.sqrt

/**
 * Listens for the wake word on the phone itself, and makes no sound doing it.
 *
 * This replaces the thing the user complained about more than anything else in
 * JARVIS. Waiting for the wake word used to mean starting the platform speech
 * recogniser, listening for two seconds, hearing nothing and starting it again —
 * and on most phones every one of those starts plays the recogniser's chime. A
 * phone sitting on a table pinged every couple of seconds, all day, having heard
 * nothing at all. Turning the volume down around each session, which an earlier
 * version tried, only added a volume panel sliding up and down to the noise.
 *
 * The platform recogniser is not involved here. The microphone is read directly,
 * which is silent, and a small speech model on the phone decides whether the
 * name was said. Nothing outside the phone is contacted, no audio leaves it, and
 * nothing plays a sound until JARVIS has actually been called — at which point
 * it answers out loud, which is the sound the user wanted in the first place.
 *
 * The model is not in the APK and may not be installed; [isAvailable] says so,
 * and [PreferOfflineWakeWordDetector] falls back to the noisy-but-working path
 * until it is.
 *
 * Only the name is heard here. What follows goes to the platform recogniser,
 * once, because a forty-megabyte model is good enough to spot one known word and
 * not good enough to be trusted with "напиши Азизу что я опаздываю".
 */
class OfflineWakeWordDetector(
    private val context: Context,
    private val modelStore: WakeWordModelStore,
    private val wakeWordProvider: () -> String,
    private val languageTagProvider: () -> String,
    private val logger: Logger = NoOpLogger,
    private val clock: Clock = Clock.SYSTEM,
) : WakeWordDetector {

    override val wakeWord: String get() = wakeWordProvider()

    /**
     * Whether the microphone belongs to a request right now.
     *
     * Set at wiring time from the voice session. The detector reads the
     * microphone directly, and opening it while the platform recogniser has it
     * hands that recogniser silence — which is how a user who had just said
     * "Джарвис" and then given a command watched nothing happen and nothing
     * appear in the conversation. The log showed it plainly: a recognition
     * session started, and three seconds later this detector opened the
     * microphone underneath it.
     *
     * The voice session cancelling this detector is supposed to prevent that,
     * and mostly does. This is the guard that does not depend on a job being
     * cancelled in time.
     */
    @Volatile
    var microphoneBusy: () -> Boolean = { false }

    private val hasMicrophone: Boolean
        get() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /** The model this user's language wants. */
    fun model(): WakeWordModel = WakeWordModel.forLanguage(languageTagProvider())

    override val isAvailable: Boolean
        get() = hasMicrophone && modelStore.installedPath(model()) != null

    override fun detections(): Flow<WakeWordDetection> = flow {
        if (!hasMicrophone) return@flow
        val model = model()
        val path = modelStore.installedPath(model) ?: return@flow

        val loaded = try {
            Model(path)
        } catch (error: Exception) {
            // A model that will not load is a model that is not there. Deleting
            // it means the next attempt downloads a whole one instead of failing
            // on the same half of a file forever.
            logger.warn(TAG, "Cannot load ${model.name}, discarding it", error)
            modelStore.directoryOf(model).deleteRecursively()
            return@flow
        }

        try {
            while (currentCoroutineContext().isActive) {
                // Someone else in this app is using the microphone for a real
                // request. Waiting costs a wake word nobody said; not waiting
                // costs the command they did.
                if (microphoneBusy()) {
                    delay(BUSY_POLL_MILLIS)
                    continue
                }
                val heard = session(loaded)
                if (heard != null) {
                    // Hearing the name is the end of this detector's job. What
                    // happens next — JARVIS answering out loud, then the
                    // platform recogniser taking the request — needs the
                    // microphone and the speaker to itself, and the surest way
                    // to stay out of its way is to stop rather than to wait a
                    // moment and open the microphone again. The voice session
                    // starts the wake word again when the turn is over.
                    emit(heard)
                    return@flow
                }
                // The microphone gave nothing: another app has it for a moment.
                delay(REOPEN_MILLIS)
            }
        } finally {
            runCatching { loaded.close() }
        }
    }.flowOn(Dispatchers.IO)

    /**
     * One run of the microphone, ending when the wake word is heard or when the
     * microphone stops giving audio.
     *
     * @return the detection, or null when the microphone was lost — the caller
     *   waits and opens it again, because "lost" usually means another app is
     *   recording for a moment.
     */
    private suspend fun session(model: Model): WakeWordDetection? {
        val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, ENCODING)
        if (minimum <= 0) return null

        val recorder = try {
            AudioRecord(
                // MIC rather than VOICE_RECOGNITION: this runs while JARVIS may
                // be speaking, and the recognition source puts some devices into
                // a capture mode that ducks or cuts playback. Spotting one known
                // word does not need the cleaner source.
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                CHANNEL,
                ENCODING,
                maxOf(minimum, FRAME_SAMPLES * 2 * 4),
            )
        } catch (error: Exception) {
            logger.debug(TAG, "Microphone unavailable: ${error.message}")
            return null
        }

        val recognizer = try {
            Recognizer(model, SAMPLE_RATE.toFloat())
        } catch (error: Exception) {
            logger.warn(TAG, "Cannot start recognition", error)
            recorder.release()
            return null
        }

        return try {
            if (recorder.state != AudioRecord.STATE_INITIALIZED) return null
            recorder.startRecording()
            logger.debug(TAG, "Microphone open, listening for the wake word")
            listen(recorder, recognizer)
        } catch (error: IllegalStateException) {
            logger.debug(TAG, "Microphone lost: ${error.message}")
            null
        } finally {
            // Release before anything else runs: the request that follows a
            // detection needs this microphone. Logged because a microphone this
            // detector still holds during a turn is exactly how voice input
            // stops working, and from the outside that looks like nothing.
            runCatching {
                if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
            }
            recorder.release()
            runCatching { recognizer.close() }
            logger.debug(TAG, "Microphone released")
        }
    }

    /**
     * Reads frames, and only decodes the ones that might contain a voice.
     *
     * Feeding every frame to the model would work and would cost battery all
     * day for a room that is silent most of it. So the level is compared against
     * the room's own floor first — the same measurement [SpeechGate] makes, and
     * cheap next to decoding — and the model sees audio only once something is
     * louder than the room. The few frames before that are kept and fed in too,
     * or the start of the name is cut off and "джарвис" arrives as "арвис".
     */
    private suspend fun listen(recorder: AudioRecord, recognizer: Recognizer): WakeWordDetection? {
        val frame = ShortArray(FRAME_SAMPLES)
        val preroll = ArrayDeque<ShortArray>(PREROLL_FRAMES)

        var floor = Double.MAX_VALUE
        var framesRead = 0
        var speaking = false
        var quietFrames = 0
        var speakingFrames = 0

        while (currentCoroutineContext().isActive) {
            val read = recorder.read(frame, 0, frame.size)
            if (read <= 0) return null
            framesRead++

            val level = rootMeanSquare(frame, read)
            floor = when {
                framesRead <= CALIBRATION_FRAMES -> minOf(floor, level)
                level < floor -> level
                else -> floor + (level - floor) * FLOOR_DRIFT
            }
            val loud = framesRead > CALIBRATION_FRAMES &&
                level > floor * TRIGGER_RATIO && level > ABSOLUTE_FLOOR

            if (!speaking) {
                preroll.addLast(frame.copyOf(read))
                if (preroll.size > PREROLL_FRAMES) preroll.removeFirst()
                if (!loud) continue

                speaking = true
                speakingFrames = 0
                quietFrames = 0
                preroll.forEach { kept -> recognizer.acceptWaveForm(kept, kept.size) }
                preroll.clear()
                continue
            }

            speakingFrames++
            quietFrames = if (loud) 0 else quietFrames + 1

            val ended = recognizer.acceptWaveForm(frame, read)
            val transcript = when {
                ended -> VoskResult.text(recognizer.result)
                quietFrames >= QUIET_FRAMES_TO_END || speakingFrames >= MAX_UTTERANCE_FRAMES ->
                    VoskResult.text(recognizer.finalResult)
                // Matching on the partial result is what makes this feel
                // immediate: the name is recognised while it is still being
                // said, rather than after the silence that follows it.
                else -> VoskResult.partial(recognizer.partialResult)
            }

            match(transcript)?.let { return it }

            if (ended || quietFrames >= QUIET_FRAMES_TO_END || speakingFrames >= MAX_UTTERANCE_FRAMES) {
                recognizer.reset()
                speaking = false
                preroll.clear()
            }
        }
        return null
    }

    /**
     * A detection, when what was heard opens with the wake word.
     *
     * The command is deliberately left empty even when the model transcribed
     * more. This model exists to recognise one known word; trusting its version
     * of the sentence after it would mean acting on a guess, and the flow the
     * user asked for is the one Google's assistant has — say the name, hear an
     * answer, then say what you want, to a recogniser that is good at it.
     */
    private fun match(transcript: String): WakeWordDetection? {
        if (transcript.isBlank()) return null
        val found = WakeWordMatch.find(transcript, wakeWordProvider()) ?: return null
        // The transcript is in the log on purpose. "It keeps waking up on its
        // own" and "it never wakes up" are the same complaint from the outside,
        // and only what the model actually heard tells them apart. It is a
        // word or two, it stays on the phone, and it goes no further than the
        // diagnostics the user chooses to send.
        logger.info(TAG, "Wake word heard offline in \"${transcript.take(MAX_LOGGED)}\" at ${found.confidence}")
        return WakeWordDetection(clock.nowEpochMillis(), found.confidence, command = "")
    }

    private fun rootMeanSquare(frame: ShortArray, count: Int): Double {
        var sum = 0.0
        for (index in 0 until count) {
            val sample = frame[index].toDouble()
            sum += sample * sample
        }
        return sqrt(sum / count)
    }

    private companion object {
        const val TAG = "OfflineWakeWord"

        const val SAMPLE_RATE = 16_000
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT

        /** 100ms of audio per read — short enough to answer quickly. */
        const val FRAME_SAMPLES = 1_600

        /** Kept so that the beginning of the name is not clipped. */
        const val PREROLL_FRAMES = 3

        /** Half a second before the room's own level is trusted. */
        const val CALIBRATION_FRAMES = 5

        const val TRIGGER_RATIO = 2.5
        const val ABSOLUTE_FLOOR = 250.0
        const val FLOOR_DRIFT = 0.02

        /** Half a second of quiet ends an utterance. */
        const val QUIET_FRAMES_TO_END = 5

        /** Nobody says a wake word for six seconds; decode what there is. */
        const val MAX_UTTERANCE_FRAMES = 60

        /** How long to leave the microphone alone when another app has it. */
        const val REOPEN_MILLIS = 500L

        /** How often to look again while a request holds the microphone. */
        const val BUSY_POLL_MILLIS = 300L

        /** Enough of a transcript to tell a real activation from a mishearing. */
        const val MAX_LOGGED = 40
    }
}
