package uz.jarvis.core.device.tools

import uz.jarvis.core.device.AndroidAppResolver
import uz.jarvis.core.device.DeviceController
import uz.jarvis.domain.tool.ParameterType
import uz.jarvis.domain.tool.Tool
import uz.jarvis.domain.tool.ToolArguments
import uz.jarvis.domain.tool.ToolErrorCode
import uz.jarvis.domain.tool.ToolParameter
import uz.jarvis.domain.tool.ToolResult
import uz.jarvis.domain.tool.ToolSensitivity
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

/**
 * Hands text or a link to another app to send (README §16, §23).
 *
 * The other way to send a message is to drive the app's own interface: open it,
 * find the search box, type a name, tap the chat, tap the field, type, tap send.
 * That works and the agent does it — but it is nine steps that each depend on
 * one app's layout, and it cannot carry a link as a link.
 *
 * This is the short path. Android's share intent is the one thing every
 * messenger implements the same way: the app opens with the content already
 * attached and its own chat picker in front. The user chooses where it goes,
 * which is also the safest possible confirmation for something leaving the
 * device — nothing is sent to anyone until they tap a chat.
 */
class ShareToAppTool(
    private val resolver: AndroidAppResolver,
    private val device: DeviceController,
) : Tool {

    override val spec = ToolSpec(
        name = "share_to_app",
        description = "Send text or a link through another app, e.g. Telegram or WhatsApp. " +
            "The app opens with the content ready and asks which chat. " +
            "Use this when the user names something to send rather than a screen to operate.",
        parameters = listOf(
            ToolParameter("app_name", ParameterType.STRING, "App to send through, as the user said it"),
            ToolParameter("text", ParameterType.STRING, "The message or link to send"),
        ),
        // It leaves the device, so the user is asked first (README §23).
        sensitivity = ToolSensitivity.ELEVATED,
        verification = VerificationPolicy.OBSERVE_SCREEN,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        val requested = arguments.string("app_name")
        val text = arguments.string("text")
        if (text.isBlank()) {
            return ToolResult.Failure(ToolErrorCode.INVALID_ARGUMENTS, "There is nothing to send")
        }

        val app = resolver.resolve(requested).firstOrNull()
            ?: return ToolResult.Failure(
                code = ToolErrorCode.APP_NOT_INSTALLED,
                message = "I couldn't find an app called \"$requested\"",
                recoverable = false,
            )

        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_TEXT, text)
            setPackage(app.packageName)
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return if (device.startSafely(intent)) {
            ToolResult.Success(
                summary = "Opened ${app.label} with the message ready to send",
                data = mapOf("package" to app.packageName, "app" to app.label),
                // The screen decides, as for any launch (README §54).
                verified = false,
            )
        } else {
            ToolResult.Failure(
                code = ToolErrorCode.NOT_SUPPORTED_ON_DEVICE,
                message = "${app.label} does not accept shared text",
            )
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
