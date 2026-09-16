package uz.jarvis.core.device.tools

import uz.jarvis.core.device.DeviceController
import uz.jarvis.domain.tool.ParameterType
import uz.jarvis.domain.tool.Tool
import uz.jarvis.domain.tool.ToolArguments
import uz.jarvis.domain.tool.ToolErrorCode
import uz.jarvis.domain.tool.ToolParameter
import uz.jarvis.domain.tool.ToolResult
import uz.jarvis.domain.tool.ToolSpec

class SetVolumeTool(private val device: DeviceController) : Tool {

    override val spec = ToolSpec(
        name = "set_volume",
        description = "Set the media volume",
        parameters = listOf(
            ToolParameter(
                name = "percent",
                type = ParameterType.INTEGER,
                description = "Volume from 0 to 100",
                minimum = 0.0,
                maximum = 100.0,
            ),
        ),
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        val percent = arguments.int("percent")
        if (!device.setMediaVolumePercent(percent)) {
            return ToolResult.Failure(
                code = ToolErrorCode.NOT_SUPPORTED_ON_DEVICE,
                message = "The system refused the volume change (Do Not Disturb may be on)",
            )
        }
        // Read it back rather than trusting the setter (README §54).
        val actual = device.currentMediaVolumePercent()
        return ToolResult.Success(
            summary = "Volume set to $actual%",
            data = mapOf("percent" to actual.toString()),
        )
    }
}

class ToggleFlashlightTool(private val device: DeviceController) : Tool {

    override val spec = ToolSpec(
        name = "toggle_flashlight",
        description = "Turn the flashlight on or off",
        parameters = listOf(
            ToolParameter("enabled", ParameterType.BOOLEAN, "true to turn on, false to turn off"),
        ),
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        if (!device.hasFlashlight) {
            return ToolResult.Failure(
                code = ToolErrorCode.NOT_SUPPORTED_ON_DEVICE,
                message = "This device has no flashlight",
                recoverable = false,
            )
        }
        val enabled = arguments.boolean("enabled", default = true)
        return if (device.setFlashlight(enabled)) {
            ToolResult.Success(if (enabled) "Flashlight on" else "Flashlight off")
        } else {
            ToolResult.Failure(
                code = ToolErrorCode.SERVICE_UNAVAILABLE,
                message = "The camera is in use, so I can't control the flashlight",
            )
        }
    }
}
