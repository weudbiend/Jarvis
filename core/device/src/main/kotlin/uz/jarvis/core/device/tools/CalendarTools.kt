package uz.jarvis.core.device.tools

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uz.jarvis.core.device.DeviceController
import uz.jarvis.domain.permission.DeviceCapability
import uz.jarvis.domain.tool.ParameterType
import uz.jarvis.domain.tool.Tool
import uz.jarvis.domain.tool.ToolArguments
import uz.jarvis.domain.tool.ToolErrorCode
import uz.jarvis.domain.tool.ToolParameter
import uz.jarvis.domain.tool.ToolResult
import uz.jarvis.domain.tool.ToolSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Calendar and reminders (README §19, §51).
 *
 * Events are created through the calendar app's own insert screen, so the user
 * sees exactly what will be saved before it is saved.
 */
class CreateCalendarEventTool(
    private val device: DeviceController,
) : Tool {

    override val spec = ToolSpec(
        name = "create_calendar_event",
        description = "Create a calendar event",
        parameters = listOf(
            ToolParameter("title", ParameterType.STRING, "Event title"),
            ToolParameter(
                name = "start_epoch_millis",
                type = ParameterType.NUMBER,
                description = "Start time as epoch milliseconds",
            ),
            ToolParameter(
                name = "duration_minutes",
                type = ParameterType.INTEGER,
                description = "Length in minutes",
                required = false,
                minimum = 1.0,
                maximum = 1440.0,
            ),
            ToolParameter("location", ParameterType.STRING, "Where", required = false),
        ),
        requiredCapabilities = setOf(DeviceCapability.CALENDAR),
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        val start = arguments.number("start_epoch_millis").toLong()
        val durationMinutes = arguments.intOrNull("duration_minutes") ?: DEFAULT_DURATION_MINUTES
        val intent = Intent(Intent.ACTION_INSERT)
            .setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, arguments.string("title"))
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start + durationMinutes * 60_000L)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        arguments.stringOrNull("location")?.let { intent.putExtra(CalendarContract.Events.EVENT_LOCATION, it) }

        return if (device.startSafely(intent)) {
            ToolResult.Success(
                summary = "Opened the calendar with the event ready to save",
                verified = false,
            )
        } else {
            ToolResult.Failure(ToolErrorCode.SERVICE_UNAVAILABLE, "No calendar app is installed")
        }
    }

    private companion object {
        const val DEFAULT_DURATION_MINUTES = 60
    }
}

/** "Jarvis, remind me tomorrow at 9." — uses the device's alarm/clock app. */
class CreateReminderTool(private val device: DeviceController) : Tool {

    override val spec = ToolSpec(
        name = "create_reminder",
        description = "Set a reminder or alarm",
        parameters = listOf(
            ToolParameter("text", ParameterType.STRING, "What to be reminded about"),
            ToolParameter("hour", ParameterType.INTEGER, "Hour, 0-23", minimum = 0.0, maximum = 23.0),
            ToolParameter("minute", ParameterType.INTEGER, "Minute, 0-59", minimum = 0.0, maximum = 59.0),
        ),
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        val intent = Intent(android.provider.AlarmClock.ACTION_SET_ALARM)
            .putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, arguments.string("text"))
            .putExtra(android.provider.AlarmClock.EXTRA_HOUR, arguments.int("hour"))
            .putExtra(android.provider.AlarmClock.EXTRA_MINUTES, arguments.int("minute"))
            .putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, false)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        return if (device.startSafely(intent)) {
            ToolResult.Success("Opened the clock app with the reminder ready", verified = false)
        } else {
            ToolResult.Failure(ToolErrorCode.SERVICE_UNAVAILABLE, "No clock app can set alarms")
        }
    }
}

/** Reads upcoming events so JARVIS can answer "what's on today?". */
class GetCalendarTool(private val context: Context) : Tool {

    override val spec = ToolSpec(
        name = "get_calendar",
        description = "Read upcoming calendar events",
        parameters = listOf(
            ToolParameter(
                name = "hours_ahead",
                type = ParameterType.INTEGER,
                description = "How far ahead to look, in hours",
                required = false,
                minimum = 1.0,
                maximum = 720.0,
            ),
        ),
        requiredCapabilities = setOf(DeviceCapability.CALENDAR),
        readOnly = true,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult = withContext(Dispatchers.IO) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return@withContext ToolResult.Failure(
                code = ToolErrorCode.MISSING_PERMISSION,
                message = "Calendar permission is missing",
                recoverable = false,
                missingCapability = DeviceCapability.CALENDAR.name,
            )
        }

        val hoursAhead = arguments.intOrNull("hours_ahead") ?: DEFAULT_HOURS_AHEAD
        val now = System.currentTimeMillis()
        val until = now + hoursAhead * 60L * 60L * 1000L

        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, now)
        ContentUris.appendId(builder, until)

        val events = mutableListOf<String>()
        context.contentResolver.query(
            builder.build(),
            arrayOf(
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.EVENT_LOCATION,
            ),
            null,
            null,
            "${CalendarContract.Instances.BEGIN} ASC",
        )?.use { cursor ->
            val formatter = SimpleDateFormat("EEE HH:mm", Locale.getDefault())
            while (cursor.moveToNext() && events.size < MAX_EVENTS) {
                val title = cursor.getString(0) ?: continue
                val begin = cursor.getLong(1)
                val location = cursor.getString(2)
                events += buildString {
                    append(formatter.format(Date(begin)))
                    append(" — ").append(title)
                    if (!location.isNullOrBlank()) append(" @").append(location)
                }
            }
        }

        if (events.isEmpty()) {
            ToolResult.Success("Nothing is scheduled in the next $hoursAhead hours")
        } else {
            ToolResult.Success(
                summary = "Found ${events.size} upcoming events",
                data = mapOf("events" to events.joinToString("\n")),
            )
        }
    }

    private companion object {
        const val DEFAULT_HOURS_AHEAD = 24
        const val MAX_EVENTS = 10
    }
}
