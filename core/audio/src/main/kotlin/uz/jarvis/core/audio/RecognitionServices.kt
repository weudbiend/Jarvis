package uz.jarvis.core.audio

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.speech.RecognitionService

/**
 * Finds a speech recogniser that is not JARVIS.
 *
 * JARVIS declares a [RecognitionService] of its own, because a
 * `VoiceInteractionService` is required to name one. Declaring it also puts
 * JARVIS in the system's "speech recognition service" list, where a user can
 * select it — and that is where this became a bug rather than a detail.
 *
 * `SpeechRecognizer.createSpeechRecognizer(context)` binds to whichever service
 * the system has selected. With JARVIS selected, the app's own speech input
 * bound to JARVIS's recognition service, which delegates by calling
 * `createSpeechRecognizer(context)` again — straight back to itself. The
 * assistant went completely deaf, and nothing in the logs said why: there is no
 * error in a loop that simply never produces a result.
 *
 * So neither side resolves a recogniser by asking the system what the default
 * is. Both ask for one that belongs to somebody else, and bind to it by name.
 */
object RecognitionServices {

    /**
     * A recognition service in another app, preferring the one the user has
     * chosen when that is not us, or null when the device has no other.
     *
     * Null is a real answer: a phone whose only recogniser is JARVIS cannot do
     * speech-to-text at all, and saying so is better than binding to ourselves
     * and waiting forever for a result.
     */
    fun external(context: Context): ComponentName? {
        val ours = context.packageName
        val available = context.packageManager
            .queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            .mapNotNull { it.serviceInfo }
            .filter { it.packageName != ours }

        if (available.isEmpty()) return null

        // The user's own choice wins, as long as it is not us.
        val chosen = runCatching {
            Settings.Secure.getString(context.contentResolver, VOICE_RECOGNITION_SERVICE)
        }.getOrNull()?.let(ComponentName::unflattenFromString)

        if (chosen != null && chosen.packageName != ours &&
            // ServiceInfo.name is the class name; on ComponentName the same
            // thing is className. Mixing them up is a compile error, which is
            // the cheap version of this mistake.
            available.any { it.packageName == chosen.packageName && it.name == chosen.className }
        ) {
            return chosen
        }

        val fallback = available.first()
        return ComponentName(fallback.packageName, fallback.name)
    }

    /**
     * The system setting naming the selected recogniser.
     *
     * `Settings.Secure.VOICE_RECOGNITION_SERVICE` is hidden from the SDK, so the
     * key is spelled out. It has been this string since the setting existed, and
     * a rename would fall back to the first available service rather than break.
     */
    private const val VOICE_RECOGNITION_SERVICE = "voice_recognition_service"
}
