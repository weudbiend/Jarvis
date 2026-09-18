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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import uz.jarvis.core.common.Logger
import uz.jarvis.core.common.NoOpLogger
import kotlin.math.sqrt

/**
 * Waits for someone to actually speak before the recogniser is started.
 *
 * This is the answer to the loudest complaint about JARVIS: waiting for the
 * wake word meant restarting the platform recogniser every couple of seconds,
 * and on Android 12 every start plays the system's tone. In a quiet room that
 * is a phone that beeps all day and has heard nothing.
 *
 * Google's own assistant does not work that way — it listens to raw audio with
 * a detector of its own and only wakes the heavy machinery when it has heard
 * something. This is the same shape, in the small: the microphone is read
 * directly, which is silent, and the recogniser is started only once the level
 * rises above the room. Silence now costs nothing and makes no noise.
 *
 * What this is not: it does not know what was said. Anything louder than the
 * room opens a session, so a conversation nearby still starts one — and the
 * recogniser, not this, decides whether the wake word was in it. The full
 * answer is a keyword model that runs on the audio itself, which needs a
 * trained model shipped in the APK; [WakeWordDetector] stays an interface for
 * the day that lands.
 */
class SpeechGate(
    private val context: Context,
    private val logger: Logger = NoOpLogger,
) {

    val isAvailable: Boolean
        get() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Suspends until the room gets louder than itself, or until the coroutine is
     * cancelled.
     *
     * @return true when something worth listening to was heard. False means the
     *   microphone could not be opened at all, and the caller should fall back
     *   to starting the recogniser directly rather than going deaf.
     */
    suspend fun awaitSpeech(): Boolean = withContext(Dispatchers.IO) {
        if (!isAvailable) return@withContext false

        val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, ENCODING)
        if (minimum <= 0) return@withContext false
        val bufferBytes = maxOf(minimum, FRAME_SAMPLES * 2 * 4)

        val recorder = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE, CHANNEL, ENCODING, bufferBytes)
        } catch (error: SecurityException) {
            logger.debug(TAG, "Microphone unavailable: ${error.message}")
            return@withContext false
        }

        try {
            if (recorder.state != AudioRecord.STATE_INITIALIZED) return@withContext false
            recorder.startRecording()
            listenForSpeech(recorder)
        } catch (error: IllegalStateException) {
            // Another app holds the microphone. The caller decides what to do;
            // this must never take the process with it.
            logger.debug(TAG, "Cannot read the microphone: ${error.message}")
            false
        } finally {
            runCatching {
                if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
            }
            recorder.release()
        }
    }

    /**
     * Reads frames until several in a row stand out from the room.
     *
     * The threshold is measured, not fixed: a quiet bedroom and a car have
     * nothing in common, and a constant number would either never fire in one or
     * never stop firing in the other. The floor is the quietest level seen so
     * far, and it is allowed to rise slowly so that a room which gets noisier —
     * a fan starting, a street outside — does not leave the gate permanently
     * open.
     */
    private suspend fun listenForSpeech(recorder: AudioRecord): Boolean {
        val frame = ShortArray(FRAME_SAMPLES)
        var floor = Double.MAX_VALUE
        var loudFrames = 0
        var framesRead = 0

        while (currentCoroutineContext().isActive) {
            val read = recorder.read(frame, 0, frame.size)
            if (read <= 0) return false
            framesRead++

            val level = rootMeanSquare(frame, read)
            floor = when {
                framesRead <= CALIBRATION_FRAMES -> minOf(floor, level)
                // Drift upwards only, and slowly: a loud moment must not be
                // mistaken for the new normal.
                level < floor -> level
                else -> floor + (level - floor) * FLOOR_DRIFT
            }

            // Before the floor is known, nothing is loud by comparison.
            if (framesRead <= CALIBRATION_FRAMES) continue

            if (level > floor * TRIGGER_RATIO && level > ABSOLUTE_FLOOR) {
                loudFrames++
                if (loudFrames >= FRAMES_TO_TRIGGER) return true
            } else {
                loudFrames = 0
            }
        }
        return false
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
        const val TAG = "SpeechGate"

        const val SAMPLE_RATE = 16_000
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT

        /** 20ms of audio, the usual frame for anything that looks at speech. */
        const val FRAME_SAMPLES = 320

        /** Roughly half a second of listening before the room's level is trusted. */
        const val CALIBRATION_FRAMES = 25

        /** How far above the room a frame must be to count as someone talking. */
        const val TRIGGER_RATIO = 3.0

        /**
         * A level below which nothing counts, whatever the ratio says.
         *
         * In a very quiet room the measured floor approaches zero, and three
         * times almost nothing is still almost nothing — without this the gate
         * would open on the microphone's own hiss.
         */
        const val ABSOLUTE_FLOOR = 300.0

        /** Consecutive loud frames — 60ms — before the recogniser is worth starting. */
        const val FRAMES_TO_TRIGGER = 3

        const val FLOOR_DRIFT = 0.02
    }
}
