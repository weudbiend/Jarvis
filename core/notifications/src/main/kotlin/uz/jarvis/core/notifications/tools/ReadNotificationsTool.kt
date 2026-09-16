package uz.jarvis.core.notifications.tools

import uz.jarvis.domain.notification.NotificationQuery
import uz.jarvis.domain.permission.DeviceCapability
import uz.jarvis.domain.repository.NotificationRepository
import uz.jarvis.domain.tool.ParameterType
import uz.jarvis.domain.tool.Tool
import uz.jarvis.domain.tool.ToolArguments
import uz.jarvis.domain.tool.ToolErrorCode
import uz.jarvis.domain.tool.ToolParameter
import uz.jarvis.domain.tool.ToolResult
import uz.jarvis.domain.tool.ToolSpec

/**
 * "Who messaged me?", "read my latest notifications" (README §7).
 *
 * Only the notifications that answer the question are returned — not the whole
 * history (README §55).
 */
class ReadNotificationsTool(
    private val repository: NotificationRepository,
    private val isListenerConnected: () -> Boolean,
) : Tool {

    override val spec = ToolSpec(
        name = "read_notifications",
        description = "Read recent notifications, optionally from one app",
        parameters = listOf(
            ToolParameter(
                name = "app_package",
                type = ParameterType.STRING,
                description = "Package name to filter by, e.g. org.telegram.messenger",
                required = false,
            ),
            ToolParameter(
                name = "limit",
                type = ParameterType.INTEGER,
                description = "How many to return (1-20)",
                required = false,
                minimum = 1.0,
                maximum = 20.0,
            ),
        ),
        requiredCapabilities = setOf(DeviceCapability.NOTIFICATIONS),
        readOnly = true,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        if (!isListenerConnected()) {
            return ToolResult.Failure(
                code = ToolErrorCode.MISSING_PERMISSION,
                message = "Notification access is not enabled",
                recoverable = false,
                missingCapability = DeviceCapability.NOTIFICATIONS.name,
            )
        }
        val events = repository.query(
            NotificationQuery(
                packageName = arguments.stringOrNull("app_package"),
                limit = arguments.intOrNull("limit") ?: DEFAULT_LIMIT,
            ),
        )
        if (events.isEmpty()) {
            return ToolResult.Success("There are no recent notifications", data = mapOf("count" to "0"))
        }
        return ToolResult.Success(
            summary = "Found ${events.size} recent notifications",
            data = mapOf(
                "count" to events.size.toString(),
                "notifications" to events.joinToString("\n") { it.toSpokenLine() },
            ),
        )
    }

    private companion object {
        const val DEFAULT_LIMIT = 5
    }
}
