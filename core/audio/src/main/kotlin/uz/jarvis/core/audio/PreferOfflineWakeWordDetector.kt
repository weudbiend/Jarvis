package uz.jarvis.core.audio

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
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
            /*
             * Nothing listens while the model is being fetched.
             *
             * The fallback used to listen through the download, and a phone
             * fresh from an install chimed six times in twenty-five seconds
             * before going quiet for good — which is exactly the noise this
             * whole mechanism exists to remove, delivered at the one moment the
             * user is watching for it. Half a minute of not hearing the wake
             * word, once, is the better trade, and it is invisible: the
             * notification says what is happening and the app still works.
             */
            val model = offline.model()
            if (worthTrying()) {
                logger.info(TAG, "Fetching ${model.name} before listening, so it can be silent")
                modelStore.ensure(model)
            }

            if (!offline.isAvailable) {
                // No model and no prospect of one. The noisy detector is not
                // what anybody wants, but it is the one that works.
                lastFailureAtEpochMillis = clock.nowEpochMillis()
                logger.warn(TAG, "No offline model; the wake word falls back to the platform recogniser")
                fallback.detections().collect { send(it) }
                return@channelFlow
            }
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
