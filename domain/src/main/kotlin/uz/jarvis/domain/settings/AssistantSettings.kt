package uz.jarvis.domain.settings

/** Initial language targets (README §27); the enum is open to extension. */
enum class AssistantLanguage(val tag: String, val displayName: String) {
    UZBEK("uz-UZ", "O'zbekcha"),
    RUSSIAN("ru-RU", "Русский"),
    ENGLISH("en-US", "English"),
    ;

    companion object {
        fun fromTag(tag: String?): AssistantLanguage =
            entries.firstOrNull { it.tag.equals(tag, ignoreCase = true) } ?: ENGLISH
    }
}

enum class Verbosity { BRIEF, NORMAL, DETAILED }

enum class ResponseStyle { NEUTRAL, FRIENDLY, FORMAL }

/**
 * How much the user wants to be asked before an action runs (README §23).
 * CRITICAL tools are confirmed regardless of this setting.
 */
enum class ConfirmationLevel {
    /** Only irreversible or financial actions. */
    CRITICAL_ONLY,

    /** Also messages, calls and anything leaving the device. */
    ELEVATED_AND_ABOVE,

    /** Ask before every tool. Slow, but available. */
    EVERYTHING,
}

data class VoiceSettings(
    val wakeWord: String = "jarvis",
    /**
     * Off until the user asks for it.
     *
     * Waiting for a wake word means restarting the platform recogniser every few
     * seconds, and on Android 12 every one of those starts plays the system's
     * own tone. There is no flag to suppress it — the on-device recogniser that
     * does not chime needs API 33 — so on the phones this ships to today the
     * choice is an assistant that answers its name or a phone that beeps all
     * day. Nobody should get the second one without choosing it.
     */
    val wakeWordEnabled: Boolean = false,
    val speechRate: Float = 1.0f,
    val pitch: Float = 1.0f,
    val voiceName: String? = null,
    /** Stop speaking as soon as the user starts talking (README §11). */
    val interruptOnUserSpeech: Boolean = true,
)

data class PrivacySettings(
    /** Send only what a tool needs, never whole screens (README §55). */
    val minimiseDataSentToCloud: Boolean = true,
    val storeNotificationHistory: Boolean = true,
    val syncMemoryToCloud: Boolean = false,
    val diagnosticsEnabled: Boolean = true,
)

data class AssistantSettings(
    val language: AssistantLanguage = AssistantLanguage.ENGLISH,
    val style: ResponseStyle = ResponseStyle.FRIENDLY,
    val verbosity: Verbosity = Verbosity.NORMAL,
    val confirmationLevel: ConfirmationLevel = ConfirmationLevel.ELEVATED_AND_ABOVE,
    val voice: VoiceSettings = VoiceSettings(),
    val privacy: PrivacySettings = PrivacySettings(),
    /** Run multi-step tasks without asking about harmless steps (README §22). */
    val autonomousMode: Boolean = true,
)
