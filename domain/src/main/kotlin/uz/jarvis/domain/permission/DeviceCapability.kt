package uz.jarvis.domain.permission

/**
 * A capability the device can grant JARVIS.
 *
 * Tools declare the capabilities they need (README §19) so the Tool Engine can
 * refuse execution before touching an Android API, and so the Permission Center
 * (README §38) can explain exactly what is missing.
 */
enum class DeviceCapability {
    MICROPHONE,
    CONTACTS,
    PHONE,
    SMS,
    NOTIFICATIONS,
    ACCESSIBILITY,
    VOICE_ASSISTANT,
    LOCATION,
    CALENDAR,
    SCREEN_CAPTURE,
    NETWORK,
    ;

    val displayName: String
        get() = when (this) {
            MICROPHONE -> "Microphone"
            CONTACTS -> "Contacts"
            PHONE -> "Phone"
            SMS -> "SMS"
            NOTIFICATIONS -> "Notifications"
            ACCESSIBILITY -> "Accessibility"
            VOICE_ASSISTANT -> "Voice Assistant"
            LOCATION -> "Location"
            CALENDAR -> "Calendar"
            SCREEN_CAPTURE -> "Screen capture"
            NETWORK -> "Network"
        }
}
