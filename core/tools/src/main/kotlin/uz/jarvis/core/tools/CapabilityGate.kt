package uz.jarvis.core.tools

import uz.jarvis.domain.permission.DeviceCapability

/**
 * Tells the engine which capabilities are currently granted.
 *
 * Implemented on Android by :core:permissions. Nothing may assume a permission
 * exists (README §38 — "Never silently assume permissions exist").
 */
fun interface CapabilityGate {
    suspend fun grantedCapabilities(): Set<DeviceCapability>

    companion object {
        fun of(vararg capabilities: DeviceCapability) = CapabilityGate { capabilities.toSet() }
    }
}
