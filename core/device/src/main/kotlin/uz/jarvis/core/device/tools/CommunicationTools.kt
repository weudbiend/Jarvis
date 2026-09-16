package uz.jarvis.core.device.tools

import android.telephony.SmsManager
import uz.jarvis.core.device.ContactsReader
import uz.jarvis.core.device.DeviceController
import uz.jarvis.domain.contact.ContactMatch
import uz.jarvis.domain.permission.DeviceCapability
import uz.jarvis.domain.tool.ParameterType
import uz.jarvis.domain.tool.Tool
import uz.jarvis.domain.tool.ToolArguments
import uz.jarvis.domain.tool.ToolErrorCode
import uz.jarvis.domain.tool.ToolParameter
import uz.jarvis.domain.tool.ToolResult
import uz.jarvis.domain.tool.ToolSensitivity
import uz.jarvis.domain.tool.ToolSpec

class SearchContactsTool(private val contacts: ContactsReader) : Tool {

    override val spec = ToolSpec(
        name = "search_contacts",
        description = "Find a contact by name",
        parameters = listOf(ToolParameter("name", ParameterType.STRING, "Name to look for")),
        requiredCapabilities = setOf(DeviceCapability.CONTACTS),
        readOnly = true,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        val name = arguments.string("name")
        val matches = contacts.search(name, limit = 5)
        if (matches.isEmpty()) {
            return ToolResult.Failure(
                code = ToolErrorCode.TARGET_NOT_FOUND,
                message = "No contact matches \"$name\"",
            )
        }
        return ToolResult.Success(
            summary = "Found ${matches.size} matching contacts",
            data = mapOf(
                "contacts" to matches.joinToString("; ") { contact ->
                    "${contact.displayName} (${contact.primaryNumber ?: "no number"})"
                },
            ),
        )
    }
}

/** "Jarvis, call Mom." (README §14) */
class CallContactTool(
    private val contacts: ContactsReader,
    private val device: DeviceController,
) : Tool {

    override val spec = ToolSpec(
        name = "call_contact",
        description = "Call a contact",
        parameters = listOf(
            ToolParameter("contact", ParameterType.STRING, "Contact name or phone number"),
        ),
        requiredCapabilities = setOf(DeviceCapability.PHONE, DeviceCapability.CONTACTS),
        sensitivity = ToolSensitivity.ELEVATED,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        val target = arguments.string("contact")
        val number = if (target.isPhoneNumber()) {
            target
        } else {
            when (val match = contacts.match(target)) {
                is ContactMatch.Single -> match.contact.primaryNumber ?: return ToolResult.Failure(
                    code = ToolErrorCode.TARGET_NOT_FOUND,
                    message = "${match.contact.displayName} has no phone number",
                )

                is ContactMatch.Ambiguous -> return ToolResult.Failure(
                    code = ToolErrorCode.AMBIGUOUS_TARGET,
                    message = "Several contacts match \"$target\": " +
                        match.candidates.joinToString { it.displayName },
                )

                ContactMatch.None -> return ToolResult.Failure(
                    code = ToolErrorCode.TARGET_NOT_FOUND,
                    message = "No contact called \"$target\"",
                )
            }
        }

        return if (device.placeCall(number)) {
            ToolResult.Success("Calling $target")
        } else {
            // Fall back to the dialer rather than failing outright.
            if (device.openDialer(number)) {
                ToolResult.Success(
                    summary = "I opened the dialer for $target — press call to continue",
                    verified = false,
                )
            } else {
                ToolResult.Failure(ToolErrorCode.SERVICE_UNAVAILABLE, "No dialer is available")
            }
        }
    }

    private fun String.isPhoneNumber(): Boolean =
        isNotBlank() && all { it.isDigit() || it in "+ -()" } && count(Char::isDigit) >= MIN_DIGITS

    private companion object {
        const val MIN_DIGITS = 4
    }
}

/**
 * SMS (README §15). Sensitive by construction, so the Tool Engine asks for
 * confirmation before this ever runs.
 */
class SendSmsTool(
    private val contacts: ContactsReader,
    private val smsManagerProvider: () -> SmsManager?,
) : Tool {

    override val spec = ToolSpec(
        name = "send_sms",
        description = "Send an SMS",
        parameters = listOf(
            ToolParameter("contact", ParameterType.STRING, "Contact name or phone number"),
            ToolParameter("message", ParameterType.STRING, "Message text"),
        ),
        requiredCapabilities = setOf(DeviceCapability.SMS, DeviceCapability.CONTACTS),
        sensitivity = ToolSensitivity.ELEVATED,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        val target = arguments.string("contact")
        val message = arguments.string("message")
        if (message.isBlank()) {
            return ToolResult.Failure(ToolErrorCode.INVALID_ARGUMENTS, "The message is empty")
        }

        val number = when (val match = contacts.match(target)) {
            is ContactMatch.Single -> match.contact.primaryNumber ?: return ToolResult.Failure(
                code = ToolErrorCode.TARGET_NOT_FOUND,
                message = "${match.contact.displayName} has no phone number",
            )

            is ContactMatch.Ambiguous -> return ToolResult.Failure(
                code = ToolErrorCode.AMBIGUOUS_TARGET,
                message = "Several contacts match \"$target\": " +
                    match.candidates.joinToString { it.displayName },
            )

            ContactMatch.None ->
                if (target.any(Char::isDigit)) target else return ToolResult.Failure(
                    code = ToolErrorCode.TARGET_NOT_FOUND,
                    message = "No contact called \"$target\"",
                )
        }

        val manager = smsManagerProvider() ?: return ToolResult.Failure(
            code = ToolErrorCode.NOT_SUPPORTED_ON_DEVICE,
            message = "This device cannot send SMS",
            recoverable = false,
        )

        return try {
            val parts = manager.divideMessage(message)
            if (parts.size > 1) {
                manager.sendMultipartTextMessage(number, null, parts, null, null)
            } else {
                manager.sendTextMessage(number, null, message, null, null)
            }
            ToolResult.Success(
                summary = "Sent the message to $target",
                // Handed to the radio; delivery is not something we can confirm here.
                verified = false,
            )
        } catch (error: SecurityException) {
            ToolResult.Failure(
                code = ToolErrorCode.MISSING_PERMISSION,
                message = "SMS permission was refused",
                recoverable = false,
                missingCapability = DeviceCapability.SMS.name,
            )
        } catch (error: IllegalArgumentException) {
            ToolResult.Failure(ToolErrorCode.INVALID_ARGUMENTS, "That number is not valid")
        }
    }
}
