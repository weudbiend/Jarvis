package uz.jarvis.core.audio

/**
 * A speech model small enough to run on the phone, used for one job: hearing
 * the wake word.
 *
 * These are Vosk's own small models (Apache-2.0). They are not in the APK, and
 * that is a decision rather than an oversight: one of them is around forty
 * megabytes, and an APK that carries three so that the wake word works in
 * whichever language the user picks later would be mostly models. So the model
 * arrives once, over the phone's own connection, for the language the user
 * actually speaks — see [WakeWordModelStore].
 *
 * Only the wake word goes through this. What the user says after it still goes
 * to the platform recogniser, which is far more accurate on free-form speech
 * and may play its chime when it starts — once, when JARVIS has actually been
 * called by name, the way an assistant is supposed to.
 */
data class WakeWordModel(
    /** Vosk's own name for the model, and the directory it unpacks into. */
    val name: String,
    /** The language this model listens in, as a BCP-47 tag. */
    val languageTag: String,
    /** Roughly how much will be downloaded, for telling the user first. */
    val approximateMegabytes: Int,
) {
    val archiveUrl: String get() = "$ARCHIVE_BASE_URL$name.zip"

    companion object {
        const val ARCHIVE_BASE_URL = "https://alphacephei.com/vosk/models/"

        val RUSSIAN = WakeWordModel("vosk-model-small-ru-0.22", "ru-RU", approximateMegabytes = 45)
        val ENGLISH = WakeWordModel("vosk-model-small-en-us-0.15", "en-US", approximateMegabytes = 40)

        /**
         * The model to listen with for a user speaking [languageTag].
         *
         * Uzbek deliberately resolves to the Russian model. The wake word is
         * "Джарвис" for an Uzbek speaker as much as for a Russian one — it is a
         * Russian-sounding name either way — and a model trained on Russian
         * phonetics is the one that hears it. The command that follows is not
         * this model's business and does go to a recogniser that knows Uzbek.
         */
        fun forLanguage(languageTag: String): WakeWordModel {
            val language = languageTag.substringBefore('-').lowercase()
            return when (language) {
                "en" -> ENGLISH
                else -> RUSSIAN
            }
        }
    }
}
