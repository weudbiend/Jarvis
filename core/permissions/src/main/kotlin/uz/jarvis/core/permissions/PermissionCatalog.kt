package uz.jarvis.core.permissions

import android.Manifest
import android.provider.Settings
import uz.jarvis.domain.permission.DeviceCapability
import uz.jarvis.domain.permission.PermissionKind
import uz.jarvis.domain.permission.PermissionRequirement

/**
 * Everything JARVIS may ask the device for, in one place.
 *
 * The Permission Center renders this list and explains each entry
 * (README §38 — "The application should explain how the user can enable the
 * required system setting").
 */
object PermissionCatalog {

    val microphone = PermissionRequirement(
        capability = DeviceCapability.MICROPHONE,
        kind = PermissionKind.RUNTIME,
        androidPermissions = listOf(Manifest.permission.RECORD_AUDIO),
        rationale = "Needed to hear the wake word and your voice commands.",
        howToEnable = "Allow the microphone permission when JARVIS asks, or enable it in Settings → Apps → JARVIS → Permissions.",
        optional = false,
    )

    val contacts = PermissionRequirement(
        capability = DeviceCapability.CONTACTS,
        kind = PermissionKind.RUNTIME,
        androidPermissions = listOf(Manifest.permission.READ_CONTACTS),
        rationale = "Lets JARVIS resolve names like \"call Aziz\" to a real contact.",
        howToEnable = "Settings → Apps → JARVIS → Permissions → Contacts.",
    )

    val phone = PermissionRequirement(
        capability = DeviceCapability.PHONE,
        kind = PermissionKind.RUNTIME,
        androidPermissions = listOf(Manifest.permission.CALL_PHONE),
        rationale = "Lets JARVIS place a call you asked for.",
        howToEnable = "Settings → Apps → JARVIS → Permissions → Phone.",
    )

    val sms = PermissionRequirement(
        capability = DeviceCapability.SMS,
        kind = PermissionKind.RUNTIME,
        androidPermissions = listOf(Manifest.permission.SEND_SMS),
        rationale = "Lets JARVIS send an SMS after you confirm it.",
        howToEnable = "Settings → Apps → JARVIS → Permissions → SMS.",
    )

    val location = PermissionRequirement(
        capability = DeviceCapability.LOCATION,
        kind = PermissionKind.RUNTIME,
        androidPermissions = listOf(Manifest.permission.ACCESS_COARSE_LOCATION),
        rationale = "Used only when you ask something that depends on where you are.",
        howToEnable = "Settings → Apps → JARVIS → Permissions → Location.",
    )

    val calendar = PermissionRequirement(
        capability = DeviceCapability.CALENDAR,
        kind = PermissionKind.RUNTIME,
        androidPermissions = listOf(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
        ),
        rationale = "Lets JARVIS read your agenda and create events you ask for.",
        howToEnable = "Settings → Apps → JARVIS → Permissions → Calendar.",
    )

    val notifications = PermissionRequirement(
        capability = DeviceCapability.NOTIFICATIONS,
        kind = PermissionKind.SPECIAL_ACCESS,
        settingsAction = Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS,
        rationale = "Lets JARVIS tell you who contacted you and summarise notifications.",
        howToEnable = "Settings → Notifications → Device & app notifications → JARVIS → Allow notification access.",
    )

    val accessibility = PermissionRequirement(
        capability = DeviceCapability.ACCESSIBILITY,
        kind = PermissionKind.SPECIAL_ACCESS,
        settingsAction = Settings.ACTION_ACCESSIBILITY_SETTINGS,
        rationale = "The core of JARVIS: reading the screen and tapping, typing and scrolling for you.",
        howToEnable = "Settings → Accessibility → Installed apps → JARVIS → turn on.",
        optional = false,
    )

    val voiceAssistant = PermissionRequirement(
        capability = DeviceCapability.VOICE_ASSISTANT,
        kind = PermissionKind.ROLE,
        settingsAction = Settings.ACTION_VOICE_INPUT_SETTINGS,
        rationale = "Lets you summon JARVIS the way you summon the system assistant.",
        howToEnable = "Settings → Apps → Default apps → Digital assistant app → JARVIS.",
    )

    // Screen capture has no entry of its own: JARVIS takes screenshots through
    // the accessibility service (README §18), so enabling Accessibility is the
    // only thing the user has to do. A MediaProjection-based capture path would
    // add a per-session prompt and would belong here.

    val all: List<PermissionRequirement> = listOf(
        microphone,
        accessibility,
        notifications,
        voiceAssistant,
        contacts,
        phone,
        sms,
        calendar,
        location,
    )

    fun forCapability(capability: DeviceCapability): PermissionRequirement? =
        all.firstOrNull { it.capability == capability }
}
