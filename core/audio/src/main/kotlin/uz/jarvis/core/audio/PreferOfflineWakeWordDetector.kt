package uz.jarvis.core.audio

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import uz.jarvis.core.common.Clock
import uz.jarvis.core.common.Logger
import uz.jarvis.core.common.NoOpLogger
import uz.jarvis.domain.audio.WakeWordDetection
import uz.jarvis.domain.audio.WakeWordDetector

/**
 * Uses the silent wake word when the phone has what it needs, and the noisy one
 * until then.
 *
 * Both detectors do the same job. [OfflineWakeWordDetector] does it without a
 * sound but needs a speech model that is downloaded rather than shipped;
 * [ContinuousWakeWordDetector] needs nothing and makes the chime the user has
 * been asking us to get rid of. So: switch the wake word on and it works
 * immediately, the model arrives in the background, and the moment it is here
 * the noise stops for good.
 *
 * The download happens while the fallback is already listening, which is the
 * point of doing it here rather than behind a button in settings. Nobody should
 * have to go looking for it, and nobody should have to wait for forty megabytes
 * before their phone answers to its name.
 */
class PreferOfflineWakeWordDetector(
    private val offline: OfflineWakeWordDetector,
    private val fallback: WakeWordDetector,
    private val modelStore: WakeWordModelStore,
    private val logger: Logger = NoOpLogger,
    private val clock: Clock = Clock.SYSTEM,
) : WakeWordDetector {

    /**
     * When the model was last asked for and did not arrive.
     *
     * The wake word is restarted after every request the user makes, so without
     * this a phone with no connection would try to download forty megabytes
     * again every time it is spoken to.
     */
    private var lastFailureAtEpochMillis = 0L

    override val wakeWord: String get() = offline.wakeWord

    override val isAvailable: Boolean get() = offline.isAvailable || fallback.isAvailable

    override fun detections(): Flow<WakeWordDetection> = channelFlow {
        if (!offline.isAvailable) {
            // The fallback listens throughout. Completing this block without
            // cancelling it keeps the flow alive on it, which is what should
            // happen when there is no model to switch to.
            val listening = launch { fallback.detections().collect { send(it) } }

            if (!worthTrying()) return@channelFlow
            val model = offline.model()
            logger.info(TAG, "Fetching ${model.name} so the wake word can go quiet")
            modelStore.ensure(model)

            if (!offline.isAvailable) {
                lastFailureAtEpochMillis = clock.nowEpochMillis()
                logger.warn(TAG, "Wake word stays on the platform recogniser for now")
                return@channelFlow
            }
            // Take the microphone back before opening it again here, or the two
            // detectors fight over it.
            listening.cancelAndJoin()
            modelStore.removeOthers(model)
        }
        offline.detections().collect { send(it) }
    }

    private fun worthTrying(): Boolean {
        if (lastFailureAtEpochMillis == 0L) return true
        return clock.nowEpochMillis() - lastFailureAtEpochMillis > RETRY_AFTER_MILLIS
    }

    private companion object {
        const val TAG = "WakeWord"

        /** How long to leave a failed download alone. */
        const val RETRY_AFTER_MILLIS = 10 * 60 * 1_000L
    }
}
