package uz.jarvis.core.audio

import android.content.Context
import android.media.AudioManager
import uz.jarvis.core.common.Logger
import uz.jarvis.core.common.NoOpLogger

/**
 * Silences the chime the platform recogniser plays when it starts listening.
 *
 * Waiting for a wake word means starting the recogniser again every few seconds,
 * and on most devices each start is announced with a beep. Hearing the phone
 * beep at every passing conversation is worse than having no wake word at all —
 * and the beep is not information the user needs, because JARVIS says nothing
 * until it has actually heard its name.
 *
 * Android offers no flag for this, so the streams the cue plays on are muted
 * around the start and restored afterwards. Which stream it is varies by
 * vendor, hence the list; a device that refuses to mute one of them simply
 * keeps its beep, which is why a refusal is not an error.
 */
class RecognitionCue(
    context: Context,
    private val logger: Logger = NoOpLogger,
) {

    private val audio = context.getSystemService(AudioManager::class.java)

    /** How many sessions are currently asking for silence. */
    private var holders = 0

    @Synchronized
    fun silence() {
        holders++
        if (holders == 1) adjust(AudioManager.ADJUST_MUTE)
    }

    /**
     * Gives the sound back.
     *
     * Every caller of [silence] must reach this, including on cancellation —
     * a muted phone left behind would be a far worse bug than a beep.
     */
    @Synchronized
    fun restore() {
        if (holders == 0) return
        holders--
        if (holders == 0) adjust(AudioManager.ADJUST_UNMUTE)
    }

    /** Unmutes whatever is still held, for shutdown paths. */
    @Synchronized
    fun releaseAll() {
        if (holders == 0) return
        holders = 0
        adjust(AudioManager.ADJUST_UNMUTE)
    }

    private fun adjust(direction: Int) {
        val manager = audio ?: return
        for (stream in STREAMS) {
            try {
                manager.adjustStreamVolume(stream, direction, 0)
            } catch (error: SecurityException) {
                // Muting the notification or system stream needs Do Not Disturb
                // access on some builds. Without it the beep stays; nothing else
                // breaks.
                logger.debug(TAG, "Cannot change stream $stream: ${error.message}")
            }
        }
    }

    private companion object {
        const val TAG = "RecognitionCue"

        /**
         * The streams vendors play the recogniser's cue on.
         *
         * The music stream is deliberately not among them, although some builds
         * use it: it also carries whatever the user is listening to and
         * JARVIS's own voice, and muting it every few seconds to hide a beep
         * would break both. On a device that chimes through the music stream
         * the beep stays — an audible assistant is worth more than a silent
         * one that interrupts music.
         */
        val STREAMS = intArrayOf(
            AudioManager.STREAM_SYSTEM,
            AudioManager.STREAM_NOTIFICATION,
        )
    }
}
