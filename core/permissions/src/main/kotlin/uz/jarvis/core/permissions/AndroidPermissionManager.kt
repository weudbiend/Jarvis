package uz.jarvis.core.permissions

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import uz.jarvis.domain.permission.DeviceCapability
import uz.jarvis.domain.permission.PermissionKind
import uz.jarvis.domain.permission.PermissionRequirement
import uz.jarvis.domain.permission.PermissionState
import uz.jarvis.domain.permission.PermissionStatus

/**
 * Reads real permission state from the OS — runtime grants, special access
 * toggles and the assistant role — and never caches an optimistic answer
 * (README §38).
 */
class AndroidPermissionManager(
    private val context: Context,
    private val accessibilityServiceClass: Class<*>,
    private val notificationListenerClass: Class<*>,
    private val voiceInteractionServiceClass: Class<*>,
) {

    private val statuses = MutableStateFlow(snapshot())

    val state: StateFlow<List<PermissionStatus>> = statuses.asStateFlow()

    /** Call from onResume: the user may have changed a toggle in Settings. */
    fun refresh() {
        statuses.value = snapshot()
    }

    fun snapshot(): List<PermissionStatus> =
        PermissionCatalog.all.map { requirement ->
            PermissionStatus(requirement, stateOf(requirement))
        }

    fun grantedCapabilities(): Set<DeviceCapability> =
        snapshot().filter { it.isGranted }.map { it.capability }.toSet() + DeviceCapability.NETWORK

    fun isGranted(capability: DeviceCapability): Boolean =
        PermissionCatalog.forCapability(capability)?.let { stateOf(it).isGranted } ?: false

    fun stateOf(requirement: PermissionRequirement): PermissionState = when (requirement.kind) {
        PermissionKind.RUNTIME -> runtimeState(requirement)
        PermissionKind.SPECIAL_ACCESS -> specialAccessState(requirement)
        PermissionKind.ROLE -> roleState(requirement)
        PermissionKind.INSTALL_TIME -> PermissionState.GRANTED
    }

    private fun runtimeState(requirement: PermissionRequirement): PermissionState {
        val allGranted = requirement.androidPermissions.all { permission ->
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        }
        return if (allGranted) PermissionState.GRANTED else PermissionState.DENIED
    }

    private fun specialAccessState(requirement: PermissionRequirement): PermissionState =
        when (requirement.capability) {
            DeviceCapability.ACCESSIBILITY -> when {
                isAccessibilityServiceEnabled() -> PermissionState.GRANTED
                isAccessibilityServiceSwitchedOn() -> PermissionState.ENABLED_BUT_NOT_RUNNING
                else -> PermissionState.DENIED
            }

            DeviceCapability.NOTIFICATIONS -> if (isNotificationListenerEnabled()) {
                PermissionState.GRANTED
            } else {
                PermissionState.DENIED
            }

            DeviceCapability.OVERLAY -> if (Settings.canDrawOverlays(context)) {
                PermissionState.GRANTED
            } else {
                PermissionState.DENIED
            }

            // Screenshots ride on the accessibility service (README §18).
            DeviceCapability.SCREEN_CAPTURE -> specialAccessState(PermissionCatalog.accessibility)
            else -> PermissionState.UNSUPPORTED
        }

    private fun roleState(requirement: PermissionRequirement): PermissionState {
        if (requirement.capability != DeviceCapability.VOICE_ASSISTANT) return PermissionState.UNSUPPORTED
        val assistant = Settings.Secure.getString(context.contentResolver, SETTING_ASSISTANT)
            ?: return PermissionState.DENIED
        val ours = ComponentName(context, voiceInteractionServiceClass).flattenToString()
        return if (assistant.contains(context.packageName) || assistant == ours) {
            PermissionState.GRANTED
        } else {
            PermissionState.DENIED
        }
    }

    fun isAccessibilityServiceEnabled(): Boolean {
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            ?: return false
        val expected = ComponentName(context, accessibilityServiceClass)
        return manager
            .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { service ->
                val id = service.id
                id.equals(expected.flattenToString(), ignoreCase = true) ||
                    id.equals(expected.flattenToShortString(), ignoreCase = true) ||
                    (
                        service.resolveInfo?.serviceInfo?.packageName == expected.packageName &&
                            service.resolveInfo?.serviceInfo?.name == expected.className
                        )
            }
    }

    /**
     * Whether the switch in Settings is on, regardless of whether the service
     * is actually running.
     *
     * [isAccessibilityServiceEnabled] asks the system for the services it is
     * currently using, which is the honest test for "can JARVIS see the
     * screen". This reads the stored setting instead, and the two disagree in
     * exactly one case worth telling the user about: the switch is on and the
     * service is not running, because its process crashed.
     */
    fun isAccessibilityServiceSwitchedOn(): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        val expected = ComponentName(context, accessibilityServiceClass)
        return enabled.split(':').any { entry ->
            entry.equals(expected.flattenToString(), ignoreCase = true) ||
                entry.equals(expected.flattenToShortString(), ignoreCase = true)
        }
    }

    fun isNotificationListenerEnabled(): Boolean {
        val enabled = Settings.Secure.getString(context.contentResolver, SETTING_NOTIFICATION_LISTENERS)
            ?: return false
        val expected = ComponentName(context, notificationListenerClass)
        return enabled.split(':').any { entry ->
            val component = ComponentName.unflattenFromString(entry)
            component == expected
        }
    }

    /** Intent that takes the user to the exact toggle, or to app settings as a fallback. */
    fun settingsIntent(requirement: PermissionRequirement): Intent? = when (requirement.kind) {
        PermissionKind.SPECIAL_ACCESS, PermissionKind.ROLE ->
            requirement.settingsAction?.let { action ->
                Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

        PermissionKind.RUNTIME -> Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        PermissionKind.INSTALL_TIME -> null
    }

    /**
     * True when the OS will no longer show the runtime dialog, so the only way
     * forward is Settings.
     */
    fun isPermanentlyDenied(activity: Activity, requirement: PermissionRequirement): Boolean =
        requirement.kind == PermissionKind.RUNTIME &&
            requirement.androidPermissions.isNotEmpty() &&
            runtimeState(requirement) != PermissionState.GRANTED &&
            requirement.androidPermissions.none { permission ->
                activity.shouldShowRequestPermissionRationale(permission)
            }

    private companion object {
        const val SETTING_NOTIFICATION_LISTENERS = "enabled_notification_listeners"
        const val SETTING_ASSISTANT = "assistant"
    }
}
