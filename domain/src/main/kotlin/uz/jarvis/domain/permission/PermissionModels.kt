package uz.jarvis.domain.permission

/**
 * How a capability is granted on Android. The three kinds need three different
 * user journeys, which is why the Permission Center cannot treat them alike.
 */
enum class PermissionKind {
    /** Ordinary runtime permission, requested with a system dialog. */
    RUNTIME,

    /** Special access toggled by the user inside system Settings. */
    SPECIAL_ACCESS,

    /** A system role, e.g. the default digital assistant. */
    ROLE,

    /** Granted at install time; nothing for the user to do. */
    INSTALL_TIME,
}

enum class PermissionState {
    GRANTED,
    DENIED,

    /** Denied and the OS will no longer show a dialog — Settings is the only route. */
    PERMANENTLY_DENIED,

    /** Not supported on this Android version or by this device vendor (README §39). */
    UNSUPPORTED,
    ;

    val isGranted: Boolean get() = this == GRANTED
}

/**
 * A capability requirement, described well enough that the UI can tell the user
 * what to do without hardcoding copy in the screens.
 */
data class PermissionRequirement(
    val capability: DeviceCapability,
    val kind: PermissionKind,
    /** Android runtime permissions to request; empty for special access and roles. */
    val androidPermissions: List<String> = emptyList(),
    /** Settings intent action that takes the user to the right toggle, when one exists. */
    val settingsAction: String? = null,
    val rationale: String,
    val howToEnable: String,
    /** JARVIS still works without it, only with fewer tools. */
    val optional: Boolean = true,
)

data class PermissionStatus(
    val requirement: PermissionRequirement,
    val state: PermissionState,
) {
    val capability: DeviceCapability get() = requirement.capability
    val isGranted: Boolean get() = state.isGranted
}
