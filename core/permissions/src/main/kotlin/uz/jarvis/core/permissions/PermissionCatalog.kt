package uz.jarvis.core.permissions

import android.Manifest
import android.provider.Settings
import uz.jarvis.domain.permission.DeviceCapability
import uz.jarvis.domain.permission.PermissionKind
import uz.jarvis.domain.permission.PermissionRequirement

/**
 * Everything JARVIS may ask the device for, in one place.
 *
 * The Permission Center renders this list; the explanation for each entry comes
 * from localised resources in the feature module (README §38, master
 * instruction §40, §42).
 */
object PermissionCatalog {

    val microphone = PermissionRequirement(
        capability = DeviceCapability.MICROPHONE,
        kind = PermissionKind.RUNTIME,
        androidPermissions = listOf(Manifest.permission.RECORD_AUDIO),
        optional = false,
    )

    val contacts = PermissionRequirement(
        capability = DeviceCapability.CONTACTS,
        kind = PermissionKind.RUNTIME,
        androidPermissions = listOf(Manifest.permission.READ_CONTACTS),
    )

    val phone = PermissionRequirement(
        capability = DeviceCapability.PHONE,
        kind = PermissionKind.RUNTIME,
        androidPermissions = listOf(Manifest.permission.CALL_PHONE),
    )

    val sms = PermissionRequirement(
        capability = DeviceCapability.SMS,
        kind = PermissionKind.RUNTIME,
        androidPermissions = listOf(Manifest.permission.SEND_SMS),
    )

    val location = PermissionRequirement(
        capability = DeviceCapability.LOCATION,
        kind = PermissionKind.RUNTIME,
        androidPermissions = listOf(Manifest.permission.ACCESS_COARSE_LOCATION),
    )

    val calendar = PermissionRequirement(
        capability = DeviceCapability.CALENDAR,
        kind = PermissionKind.RUNTIME,
        androidPermissions = listOf(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
        ),
    )

    val notifications = PermissionRequirement(
        capability = DeviceCapability.NOTIFICATIONS,
        kind = PermissionKind.SPECIAL_ACCESS,
        settingsAction = Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS,
    )

    val accessibility = PermissionRequirement(
        capability = DeviceCapability.ACCESSIBILITY,
        kind = PermissionKind.SPECIAL_ACCESS,
        settingsAction = Settings.ACTION_ACCESSIBILITY_SETTINGS,
        optional = false,
    )

    /**
     * Drawing the answer panel over whatever app is in front.
     *
     * Optional in the sense that JARVIS still works without it — it just has to
     * open its own screen to say anything, which is the difference between an
     * assistant and an app.
     */
    val overlay = PermissionRequirement(
        capability = DeviceCapability.OVERLAY,
        kind = PermissionKind.SPECIAL_ACCESS,
        settingsAction = Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
    )

    val voiceAssistant = PermissionRequirement(
        capability = DeviceCapability.VOICE_ASSISTANT,
        kind = PermissionKind.ROLE,
        settingsAction = Settings.ACTION_VOICE_INPUT_SETTINGS,
    )

    // Screen capture has no entry of its own: JARVIS takes screenshots through
    // the accessibility service (README §18), so enabling Accessibility is the
    // only thing the user has to do. A MediaProjection-based capture path would
    // add a per-session prompt and would belong here.

    val all: List<PermissionRequirement> = listOf(
        microphone,
        accessibility,
        notifications,
        overlay,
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
