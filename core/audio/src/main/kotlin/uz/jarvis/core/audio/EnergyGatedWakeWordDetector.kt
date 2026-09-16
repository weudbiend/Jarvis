package uz.jarvis.core.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import uz.jarvis.core.common.Clock
import uz.jarvis.core.common.Logger
import uz.jarvis.core.common.NoOpLogger
import uz.jarvis.core.common.Text
import uz.jarvis.domain.audio.SpeechEvent
import uz.jarvis.domain.audio.SpeechRecognizer
import uz.jarvis.domain.audio.WakeWordDetection
import uz.jarvis.domain.audio.WakeWordDetector
import kotlin.math.sqrt

/**
 * Local wake-word detection (README §9).
 *
 * Two stages, so the microphone costs as little battery as possible and no raw
 * audio is streamed to the cloud just to spot the wake phrase:
 *
 *  1. a cheap energy gate on raw [AudioRecord] frames — almost all silence is
 *     rejected here, with no recognition at all;
 *  2. when someone is clearly speaking, one short on-device recognition pass
 *     that checks whether the wake word was actually said.
 *
 * This is the pluggable baseline. A dedicated keyword-spotting model can
 * replace it by implementing [WakeWordDetector]; nothing else changes
 * (README §9 — "Wake word must be replaceable").
 */
class EnergyGatedWakeWordDetector(
    private val context: Context,
    private val recognizer: SpeechRecognizer,
    private val wakeWordProvider: () -> String,
    private val languageTagProvider: () -> String,
    private val logger: Logger = NoOpLogger,
    private val clock: Clock = Clock.SYSTEM,
) : WakeWordDetector {

    override val wakeWord: String get() = wakeWordProvider()

    override val isAvailable: Boolean
        get() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED && recognizer.isAvailable

    override fun detections(): Flow<WakeWordDetection> = flow {
        if (!isAvailable) return@flow

        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, ENCODING)
        if (minBuffer <= 0) {
            logger.warn(TAG, "Device reported no usable audio buffer size")
            return@flow
        }
        val bufferSize = maxOf(minBuffer, SAMPLE_RATE / 2)
        val record = createRecord(bufferSize) ?: return@flow

        try {
            record.startRecording()
            val buffer = ShortArray(bufferSize / 2)
            var lastDetection = 0L

            while (true) {
                currentCoroutineContext().ensureActive()
                val read = withContext(Dispatchers.IO) { record.read(buffer, 0, buffer.size) }
                if (read <= 0) {
                    delay(IDLE_DELAY_MILLIS)
                    continue
                }
                if (rootMeanSquare(buffer, read) < SPEECH_THRESHOLD) continue

                val now = clock.nowEpochMillis()
                if (now - lastDetection < DETECTION_COOLDOWN_MILLIS) continue

                // Someone is speaking — stop recording before handing the
                // microphone to the recogniser, or it will fail on most devices.
                record.stop()
                val heard = transcribeShortUtterance()
                val confidence = confidenceOf(heard)
                if (confidence >= MATCH_THRESHOLD) {
                    lastDetection = now
                    emit(WakeWordDetection(now, confidence))
                }
                record.startRecording()
            }
        } finally {
            runCatching {
                record.stop()
                record.release()
            }
        }
    }.flowOn(Dispatchers.Default)

    private fun createRecord(bufferSize: Int): AudioRecord? = try {
        @Suppress("MissingPermission") // isAvailable checked the grant above.
        AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, CHANNEL, ENCODING, bufferSize)
            .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
    } catch (error: IllegalArgumentException) {
        logger.warn(TAG, "Could not open the microphone for wake-word detection", error)
        null
    } catch (error: SecurityException) {
        logger.warn(TAG, "Microphone permission was revoked", error)
        null
    }

    private suspend fun transcribeShortUtterance(): String? = try {
        val event = recognizer.listen(languageTagProvider()).first { event ->
            event is SpeechEvent.FinalTranscript ||
                event is SpeechEvent.PartialTranscript ||
                event is SpeechEvent.Error
        }
        when (event) {
            is SpeechEvent.FinalTranscript -> event.text
            is SpeechEvent.PartialTranscript -> event.text
            else -> null
        }
    } catch (error: NoSuchElementException) {
        null
    }

    private fun confidenceOf(heard: String?): Float {
        val text = heard?.trim().orEmpty()
        if (text.isEmpty()) return 0f
        val wake = wakeWordProvider()
        val firstWords = text.split(WHITESPACE).take(MAX_WAKE_WORD_POSITION)
        val best = firstWords.maxOfOrNull { word -> Text.similarity(word, wake) } ?: 0.0
        return best.toFloat()
    }

    private fun rootMeanSquare(buffer: ShortArray, length: Int): Double {
        var sum = 0.0
        for (index in 0 until length) {
            val sample = buffer[index].toDouble()
            sum += sample * sample
        }
        return sqrt(sum / length)
    }

    private companion object {
        const val TAG = "WakeWord"
        const val SAMPLE_RATE = 16_000
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT

        /** RMS above this means "someone is talking", not room noise. */
        const val SPEECH_THRESHOLD = 1_800.0
        const val MATCH_THRESHOLD = 0.82f
        const val DETECTION_COOLDOWN_MILLIS = 2_000L
        const val IDLE_DELAY_MILLIS = 50L
        const val MAX_WAKE_WORD_POSITION = 3

        val WHITESPACE = Regex("\\s+")
    }
}
