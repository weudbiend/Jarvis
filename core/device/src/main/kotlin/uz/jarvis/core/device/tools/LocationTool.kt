package uz.jarvis.core.device.tools

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import uz.jarvis.domain.permission.DeviceCapability
import uz.jarvis.domain.tool.Tool
import uz.jarvis.domain.tool.ToolArguments
import uz.jarvis.domain.tool.ToolErrorCode
import uz.jarvis.domain.tool.ToolResult
import uz.jarvis.domain.tool.ToolSpec

/**
 * Coarse location, used only when a request actually depends on it (README §55).
 *
 * The last known fix is good enough for "what's the weather here" and costs no
 * battery; JARVIS does not subscribe to location updates.
 */
class GetLocationTool(private val context: Context) : Tool {

    override val spec = ToolSpec(
        name = "get_location",
        description = "Get the device's approximate current location",
        requiredCapabilities = setOf(DeviceCapability.LOCATION),
        readOnly = true,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            return ToolResult.Failure(
                code = ToolErrorCode.MISSING_PERMISSION,
                message = "Location permission is missing",
                recoverable = false,
                missingCapability = DeviceCapability.LOCATION.name,
            )
        }

        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return ToolResult.Failure(ToolErrorCode.SERVICE_UNAVAILABLE, "Location services are unavailable")

        val location: Location? = try {
            manager.getProviders(true)
                .mapNotNull { provider -> manager.getLastKnownLocation(provider) }
                .maxByOrNull { it.time }
        } catch (error: SecurityException) {
            null
        }

        return location?.let {
            ToolResult.Success(
                summary = "Approximate location found",
                data = mapOf(
                    "latitude" to String.format(java.util.Locale.US, "%.3f", it.latitude),
                    "longitude" to String.format(java.util.Locale.US, "%.3f", it.longitude),
                    "accuracy_metres" to it.accuracy.toInt().toString(),
                ),
            )
        } ?: ToolResult.Failure(
            code = ToolErrorCode.TARGET_NOT_FOUND,
            message = "No recent location fix is available",
        )
    }
}
