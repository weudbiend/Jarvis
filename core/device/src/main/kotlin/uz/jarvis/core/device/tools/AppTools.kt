package uz.jarvis.core.device.tools

import uz.jarvis.core.device.AndroidAppResolver
import uz.jarvis.core.device.DeviceController
import uz.jarvis.domain.tool.ParameterType
import uz.jarvis.domain.tool.Tool
import uz.jarvis.domain.tool.ToolArguments
import uz.jarvis.domain.tool.ToolErrorCode
import uz.jarvis.domain.tool.ToolParameter
import uz.jarvis.domain.tool.ToolResult
import uz.jarvis.domain.tool.ToolSpec
import uz.jarvis.domain.tool.VerificationPolicy

/** "Jarvis, open Telegram." (README §16) */
class OpenAppTool(
    private val resolver: AndroidAppResolver,
    private val device: DeviceController,
) : Tool {

    override val spec = ToolSpec(
        name = "open_app",
        description = "Open an installed application",
        parameters = listOf(
            ToolParameter("app_name", ParameterType.STRING, "App name as the user said it"),
        ),
        verification = VerificationPolicy.OBSERVE_SCREEN,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        val requested = arguments.string("app_name")
        val candidates = resolver.resolve(requested)
        return when {
            candidates.isEmpty() -> ToolResult.Failure(
                code = ToolErrorCode.APP_NOT_INSTALLED,
                message = "I couldn't find an app called \"$requested\"",
                recoverable = false,
            )

            // Two apps with near-identical names: ask instead of guessing.
            candidates.size > 1 && candidates[0].label.equals(candidates[1].label, ignoreCase = true) ->
                ToolResult.Failure(
                    code = ToolErrorCode.AMBIGUOUS_TARGET,
                    message = "Several apps match \"$requested\": " +
                        candidates.joinToString { "${it.label} (${it.packageName})" },
                )

            else -> {
                val app = candidates.first()
                if (device.launchApp(app.packageName)) {
                    ToolResult.Success(
                        summary = "Opened ${app.label}",
                        data = mapOf("package" to app.packageName, "app" to app.label),
                        // Confirmed once the agent sees the new screen (README §54).
                        verified = false,
                    )
                } else {
                    ToolResult.Failure(
                        code = ToolErrorCode.APP_NOT_INSTALLED,
                        message = "${app.label} has no launchable screen",
                    )
                }
            }
        }
    }
}

/**
 * "Close" an app.
 *
 * Android does not let one app stop another, and pretending otherwise would be
 * a fabricated success (README §29), so JARVIS backgrounds it and says exactly
 * what it did.
 */
class CloseAppTool(private val device: DeviceController) : Tool {

    override val spec = ToolSpec(
        name = "close_app",
        description = "Leave the current app and return to the home screen",
        verification = VerificationPolicy.OBSERVE_SCREEN,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        val intent = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
            addCategory(android.content.Intent.CATEGORY_HOME)
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (device.startSafely(intent)) {
            ToolResult.Success(
                summary = "Moved the app to the background. Android does not allow me to force-stop other apps.",
                verified = false,
            )
        } else {
            ToolResult.Failure(ToolErrorCode.INTERNAL_ERROR, "I couldn't reach the home screen")
        }
    }
}

class OpenUrlTool(private val device: DeviceController) : Tool {

    override val spec = ToolSpec(
        name = "open_url",
        description = "Open a web address in the browser",
        parameters = listOf(ToolParameter("url", ParameterType.STRING, "Full http(s) URL")),
        verification = VerificationPolicy.OBSERVE_SCREEN,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        val url = arguments.string("url")
        return if (device.openUrl(url)) {
            ToolResult.Success("Opened the page", verified = false)
        } else {
            ToolResult.Failure(
                code = ToolErrorCode.INVALID_ARGUMENTS,
                message = "Only http and https links can be opened",
            )
        }
    }
}
