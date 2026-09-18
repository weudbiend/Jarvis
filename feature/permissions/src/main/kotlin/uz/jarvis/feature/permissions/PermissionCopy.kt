package uz.jarvis.feature.permissions

import androidx.annotation.StringRes
import uz.jarvis.domain.permission.DeviceCapability

/**
 * The words the Permission Center shows for each capability.
 *
 * Kept next to the screen, in resources, so the same dashboard reads correctly
 * in Uzbek, Russian and English (master instruction §40, §42).
 */
internal object PermissionCopy {

    @StringRes
    fun name(capability: DeviceCapability): Int = when (capability) {
        DeviceCapability.MICROPHONE -> R.string.capability_microphone
        DeviceCapability.CONTACTS -> R.string.capability_contacts
        DeviceCapability.PHONE -> R.string.capability_phone
        DeviceCapability.SMS -> R.string.capability_sms
        DeviceCapability.NOTIFICATIONS -> R.string.capability_notifications
        DeviceCapability.ACCESSIBILITY -> R.string.capability_accessibility
        DeviceCapability.VOICE_ASSISTANT -> R.string.capability_voice_assistant
        DeviceCapability.LOCATION -> R.string.capability_location
        DeviceCapability.CALENDAR -> R.string.capability_calendar
        DeviceCapability.SCREEN_CAPTURE -> R.string.capability_screen_capture
        DeviceCapability.OVERLAY -> R.string.capability_overlay
        DeviceCapability.NETWORK -> R.string.capability_network
    }

    @StringRes
    fun rationale(capability: DeviceCapability): Int = when (capability) {
        DeviceCapability.MICROPHONE -> R.string.rationale_microphone
        DeviceCapability.CONTACTS -> R.string.rationale_contacts
        DeviceCapability.PHONE -> R.string.rationale_phone
        DeviceCapability.SMS -> R.string.rationale_sms
        DeviceCapability.NOTIFICATIONS -> R.string.rationale_notifications
        DeviceCapability.ACCESSIBILITY -> R.string.rationale_accessibility
        DeviceCapability.VOICE_ASSISTANT -> R.string.rationale_voice_assistant
        DeviceCapability.LOCATION -> R.string.rationale_location
        DeviceCapability.CALENDAR -> R.string.rationale_calendar
        DeviceCapability.SCREEN_CAPTURE -> R.string.rationale_screen_capture
        DeviceCapability.OVERLAY -> R.string.rationale_overlay
        DeviceCapability.NETWORK -> R.string.rationale_network
    }

    @StringRes
    fun howToEnable(capability: DeviceCapability): Int = when (capability) {
        DeviceCapability.MICROPHONE -> R.string.enable_microphone
        DeviceCapability.CONTACTS -> R.string.enable_contacts
        DeviceCapability.PHONE -> R.string.enable_phone
        DeviceCapability.SMS -> R.string.enable_sms
        DeviceCapability.NOTIFICATIONS -> R.string.enable_notifications
        DeviceCapability.ACCESSIBILITY -> R.string.enable_accessibility
        DeviceCapability.VOICE_ASSISTANT -> R.string.enable_voice_assistant
        DeviceCapability.LOCATION -> R.string.enable_location
        DeviceCapability.CALENDAR -> R.string.enable_calendar
        DeviceCapability.SCREEN_CAPTURE -> R.string.enable_screen_capture
        DeviceCapability.OVERLAY -> R.string.enable_overlay
        DeviceCapability.NETWORK -> R.string.enable_network
    }
}
