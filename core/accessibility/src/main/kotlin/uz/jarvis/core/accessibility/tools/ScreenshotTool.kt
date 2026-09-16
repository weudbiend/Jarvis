package uz.jarvis.core.accessibility.tools

import uz.jarvis.core.accessibility.ScreenCapture
import uz.jarvis.domain.permission.DeviceCapability
import uz.jarvis.domain.tool.ParameterType
import uz.jarvis.domain.tool.Tool
import uz.jarvis.domain.tool.ToolArguments
import uz.jarvis.domain.tool.ToolErrorCode
import uz.jarvis.domain.tool.ToolParameter
import uz.jarvis.domain.tool.ToolResult
import uz.jarvis.domain.tool.ToolSpec
import uz.jarvis.domain.ui.ScreenAnalyzer

/**
 * Screenshot + optional visual analysis (README §18).
 *
 * The image leaves the device only when a question actually needs it, and the
 * file is deleted immediately afterwards (README §55).
 */
class TakeScreenshotTool(
    private val capture: ScreenCapture,
    private val analyzer: ScreenAnalyzer,
) : Tool {

    override val spec = ToolSpec(
        name = "take_screenshot",
        description = "Capture the screen, optionally asking a vision model about it",
        parameters = listOf(
            ToolParameter(
                name = "question",
                type = ParameterType.STRING,
                description = "What to look for in the image. Omit to just capture.",
                required = false,
            ),
        ),
        requiredCapabilities = setOf(DeviceCapability.ACCESSIBILITY),
        readOnly = true,
        availableOffline = false,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        if (!capture.isSupported) {
            return ToolResult.Failure(
                code = ToolErrorCode.NOT_SUPPORTED_ON_DEVICE,
                message = "This Android version cannot take screenshots for me",
                recoverable = false,
            )
        }
        return when (val result = capture.capture()) {
            is ScreenCapture.Result.Failed ->
                ToolResult.Failure(ToolErrorCode.SERVICE_UNAVAILABLE, result.reason)

            is ScreenCapture.Result.Captured -> {
                val question = arguments.stringOrNull("question")
                try {
                    if (!analyzer.isAvailable) {
                        ToolResult.Success(
                            summary = "Captured the screen, but visual analysis is unavailable right now",
                            verified = false,
                        )
                    } else {
                        analyzer.describe(result.file.absolutePath, question).fold(
                            onSuccess = { description ->
                                ToolResult.Success(
                                    summary = "Looked at the screen",
                                    data = mapOf("description" to description),
                                )
                            },
                            onFailure = { error ->
                                ToolResult.Failure(
                                    code = ToolErrorCode.NETWORK_UNAVAILABLE,
                                    message = error.message ?: "Visual analysis failed",
                                )
                            },
                        )
                    }
                } finally {
                    result.file.delete()
                }
            }
        }
    }
}
