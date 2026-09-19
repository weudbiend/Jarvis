package uz.jarvis.core.accessibility.tools

import kotlinx.coroutines.delay
import uz.jarvis.core.accessibility.AccessibilityController
import uz.jarvis.domain.permission.DeviceCapability
import uz.jarvis.domain.tool.ParameterType
import uz.jarvis.domain.tool.Tool
import uz.jarvis.domain.tool.ToolArguments
import uz.jarvis.domain.tool.ToolErrorCode
import uz.jarvis.domain.tool.ToolParameter
import uz.jarvis.domain.tool.ToolResult
import uz.jarvis.domain.tool.ToolSpec
import uz.jarvis.domain.tool.VerificationPolicy
import uz.jarvis.domain.ui.UiElement

/**
 * Tools that read and manipulate the current screen (README §19).
 *
 * They are thin: every one of them delegates to [AccessibilityController] and
 * translates the outcome into a [ToolResult] the agent can reason about.
 */

private fun serviceUnavailable() = ToolResult.Failure(
    code = ToolErrorCode.SERVICE_UNAVAILABLE,
    message = "JARVIS cannot see or touch the screen: its accessibility service is not running. If the switch is already on in Android settings, Android has stopped the service — this happens after an app update on some phones — and the user must turn it off and on again in Settings, Accessibility, JARVIS. Say that; do not report it as a permission the user has not granted.",
    recoverable = false,
    missingCapability = DeviceCapability.ACCESSIBILITY.name,
)

class ReadScreenTool(private val controller: AccessibilityController) : Tool {

    override val spec = ToolSpec(
        name = "read_screen",
        description = "Read what is currently on the screen. Only needed before acting: every action already returns the screen it left behind",
        requiredCapabilities = setOf(DeviceCapability.ACCESSIBILITY),
        readOnly = true,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        if (!controller.isConnected) return serviceUnavailable()
        val snapshot = controller.snapshot()
        if (snapshot.empty) {
            val reason = snapshot.screenTitle ?: "Nothing readable on screen"
            /*
             * A service that hands over nothing at all is not a screen that has
             * not drawn yet, and trying again is not going to help. It ends the
             * turn here with the one sentence that is actually useful, instead
             * of twelve steps of opening an app that cannot be seen — which is
             * what a whole request looked like on the phone that found this.
             */
            val blind = reason == AccessibilityController.SERVICE_IS_BLIND
            return ToolResult.Failure(
                code = if (blind) ToolErrorCode.SERVICE_BLIND else ToolErrorCode.TARGET_NOT_FOUND,
                message = reason,
                recoverable = !blind,
            )
        }
        return ToolResult.Success(
            summary = "Read ${snapshot.elements.size} elements from ${snapshot.appLabel ?: snapshot.packageName}",
            data = mapOf(
                "app" to (snapshot.appLabel ?: snapshot.packageName.orEmpty()),
                "screen" to snapshot.toPromptText(),
            ),
        )
    }
}

class ClickElementTool(private val controller: AccessibilityController) : Tool {

    override val spec = ToolSpec(
        name = "click_element",
        description = "Tap an element on screen",
        parameters = listOf(
            ToolParameter(
                name = "element_id",
                type = ParameterType.STRING,
                description = "Element id from the last read_screen, e.g. e4",
                required = false,
            ),
            ToolParameter(
                name = "text",
                type = ParameterType.STRING,
                description = "Visible text, content description or resource id to match",
                required = false,
            ),
        ),
        requiredCapabilities = setOf(DeviceCapability.ACCESSIBILITY),
        verification = VerificationPolicy.OBSERVE_SCREEN,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        if (!controller.isConnected) return serviceUnavailable()
        val elementId = arguments.stringOrNull("element_id")
        val text = arguments.stringOrNull("text")
        if (elementId == null && text == null) {
            return ToolResult.Failure(
                code = ToolErrorCode.INVALID_ARGUMENTS,
                message = "Give either element_id or text",
            )
        }
        return when (val resolved = controller.resolve(elementId, text)) {
            is AccessibilityController.ResolveResult.Found ->
                if (controller.click(resolved.node)) {
                    ToolResult.Success(
                        summary = "Tapped ${text ?: elementId}",
                        // The screen is re-observed by the agent before this is
                        // treated as done (README §54).
                        verified = false,
                    )
                } else {
                    ToolResult.Failure(
                        code = ToolErrorCode.TARGET_NOT_FOUND,
                        message = "Found \"${text ?: elementId}\" but it did not accept a tap",
                    )
                }

            is AccessibilityController.ResolveResult.Stale ->
                ToolResult.Failure(ToolErrorCode.TARGET_NOT_FOUND, resolved.reason)

            is AccessibilityController.ResolveResult.NotFound ->
                ToolResult.Failure(ToolErrorCode.TARGET_NOT_FOUND, resolved.reason)
        }
    }
}

class LongClickElementTool(private val controller: AccessibilityController) : Tool {

    override val spec = ToolSpec(
        name = "long_click_element",
        description = "Press and hold an element on screen",
        parameters = listOf(
            ToolParameter("element_id", ParameterType.STRING, "Element id from read_screen", required = false),
            ToolParameter("text", ParameterType.STRING, "Text or description to match", required = false),
        ),
        requiredCapabilities = setOf(DeviceCapability.ACCESSIBILITY),
        verification = VerificationPolicy.OBSERVE_SCREEN,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        if (!controller.isConnected) return serviceUnavailable()
        val elementId = arguments.stringOrNull("element_id")
        val text = arguments.stringOrNull("text")
        return when (val resolved = controller.resolve(elementId, text)) {
            is AccessibilityController.ResolveResult.Found ->
                if (controller.longClick(resolved.node)) {
                    ToolResult.Success("Long-pressed ${text ?: elementId}", verified = false)
                } else {
                    ToolResult.Failure(
                        ToolErrorCode.NOT_SUPPORTED_ON_DEVICE,
                        "That element does not support a long press",
                    )
                }

            is AccessibilityController.ResolveResult.Stale ->
                ToolResult.Failure(ToolErrorCode.TARGET_NOT_FOUND, resolved.reason)

            is AccessibilityController.ResolveResult.NotFound ->
                ToolResult.Failure(ToolErrorCode.TARGET_NOT_FOUND, resolved.reason)
        }
    }
}

class TypeTextTool(private val controller: AccessibilityController) : Tool {

    override val spec = ToolSpec(
        name = "type_text",
        description = "Type text into an input field",
        parameters = listOf(
            ToolParameter("text", ParameterType.STRING, "Text to enter"),
            ToolParameter(
                name = "field",
                type = ParameterType.STRING,
                description = "Which field: element id, hint or label. Defaults to the focused field.",
                required = false,
            ),
        ),
        requiredCapabilities = setOf(DeviceCapability.ACCESSIBILITY),
        verification = VerificationPolicy.OBSERVE_SCREEN,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        if (!controller.isConnected) return serviceUnavailable()
        val text = arguments.string("text")
        val field = arguments.stringOrNull("field")

        val target = if (field != null) {
            controller.resolve(field.takeIf { it.startsWith("e") && it.drop(1).all(Char::isDigit) }, field)
        } else {
            val focused = controller.snapshot().editable().firstOrNull { it.focused }
                ?: controller.snapshot().editable().firstOrNull()
            if (focused == null) {
                return ToolResult.Failure(ToolErrorCode.TARGET_NOT_FOUND, "No input field on this screen")
            }
            controller.resolve(focused.id, null)
        }

        return when (target) {
            is AccessibilityController.ResolveResult.Found ->
                if (controller.setText(target.node, text)) {
                    ToolResult.Success("Entered the text", verified = false)
                } else {
                    ToolResult.Failure(
                        ToolErrorCode.NOT_SUPPORTED_ON_DEVICE,
                        "That field did not accept text input",
                    )
                }

            is AccessibilityController.ResolveResult.Stale ->
                ToolResult.Failure(ToolErrorCode.TARGET_NOT_FOUND, target.reason)

            is AccessibilityController.ResolveResult.NotFound ->
                ToolResult.Failure(ToolErrorCode.TARGET_NOT_FOUND, target.reason)
        }
    }
}

/**
 * Submits a text field — the Search, Send or Go key on the keyboard.
 *
 * Typing a contact's name into a search box leaves it sitting there; the results
 * arrive when the field is submitted. Without this tool a request like "find
 * Aziz in Telegram" could reach the typing step and go no further.
 */
class PressEnterTool(private val controller: AccessibilityController) : Tool {

    override val spec = ToolSpec(
        name = "press_enter",
        description = "Submit a text field: the keyboard's Search, Send or Go key. " +
            "Use after typing into a search box that has no visible button.",
        parameters = listOf(
            ToolParameter(
                name = "field",
                type = ParameterType.STRING,
                description = "Element id, hint or label of the field. Defaults to the focused one.",
                required = false,
            ),
        ),
        requiredCapabilities = setOf(DeviceCapability.ACCESSIBILITY),
        verification = VerificationPolicy.OBSERVE_SCREEN,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        if (!controller.isConnected) return serviceUnavailable()
        val field = arguments.stringOrNull("field")

        val target = if (field != null) {
            controller.resolve(field.takeIf { it.startsWith("e") && it.drop(1).all(Char::isDigit) }, field)
        } else {
            val focused = controller.snapshot().editable().firstOrNull { it.focused }
                ?: controller.snapshot().editable().firstOrNull()
                ?: return ToolResult.Failure(
                    ToolErrorCode.TARGET_NOT_FOUND,
                    "No text field on this screen to submit",
                )
            controller.resolve(focused.id, null)
        }

        return when (target) {
            is AccessibilityController.ResolveResult.Found ->
                if (controller.pressEnter(target.node)) {
                    ToolResult.Success("Submitted the field", verified = false)
                } else {
                    ToolResult.Failure(
                        code = ToolErrorCode.NOT_SUPPORTED_ON_DEVICE,
                        message = "That field has no action key. Tap the search or send button instead.",
                    )
                }

            is AccessibilityController.ResolveResult.Stale ->
                ToolResult.Failure(ToolErrorCode.TARGET_NOT_FOUND, target.reason)

            is AccessibilityController.ResolveResult.NotFound ->
                ToolResult.Failure(ToolErrorCode.TARGET_NOT_FOUND, target.reason)
        }
    }
}

class ScrollTool(private val controller: AccessibilityController) : Tool {

    override val spec = ToolSpec(
        name = "scroll",
        description = "Scroll the current screen",
        parameters = listOf(
            ToolParameter(
                name = "direction",
                type = ParameterType.STRING,
                description = "up, down, left or right",
                allowedValues = listOf("up", "down", "left", "right"),
            ),
        ),
        requiredCapabilities = setOf(DeviceCapability.ACCESSIBILITY),
        verification = VerificationPolicy.OBSERVE_SCREEN,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        if (!controller.isConnected) return serviceUnavailable()
        val direction = AccessibilityController.ScrollDirection.valueOf(
            arguments.string("direction").uppercase(),
        )
        return if (controller.scroll(direction)) {
            ToolResult.Success("Scrolled ${direction.name.lowercase()}", verified = false)
        } else {
            ToolResult.Failure(
                ToolErrorCode.TARGET_NOT_FOUND,
                "Nothing on this screen can scroll ${direction.name.lowercase()}",
            )
        }
    }
}

/**
 * Scrolls until something comes into view (master instruction §10).
 *
 * "Find the chat called pablo" is not one action. The name is somewhere in a
 * list that does not fit on screen, and the agent could only scroll a screen at
 * a time and re-read after each one — several round trips to the model for what
 * is really one intention, and the step budget ran out before the list did.
 * This does the looking on the device and reports whether the thing is there.
 */
class ScrollToTextTool(private val controller: AccessibilityController) : Tool {

    override val spec = ToolSpec(
        name = "scroll_to_text",
        description = "Scroll the current list until an item with this text is visible. " +
            "Use to find a chat, contact or row that is not on screen yet.",
        parameters = listOf(
            ToolParameter("text", ParameterType.STRING, "Visible text to look for"),
            ToolParameter(
                name = "direction",
                type = ParameterType.STRING,
                description = "Which way to scroll while looking",
                required = false,
                allowedValues = listOf("down", "up"),
            ),
        ),
        requiredCapabilities = setOf(DeviceCapability.ACCESSIBILITY),
        verification = VerificationPolicy.OBSERVE_SCREEN,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        if (!controller.isConnected) return serviceUnavailable()
        val query = arguments.string("text")
        val direction = when (arguments.stringOrNull("direction")) {
            "up" -> AccessibilityController.ScrollDirection.UP
            else -> AccessibilityController.ScrollDirection.DOWN
        }

        onScreen(query, patient = true)?.let { return found(query, it.id, 0) }

        /*
         * Both ways, starting with the one asked for.
         *
         * A list is rarely at its top when this runs — the app was already open,
         * or something scrolled it — and scrolling only downwards from the
         * middle never sees the half above. That is how "мама" came back as not
         * in a list whose second row was Мама.
         */
        var scrolled = 0
        val ways = if (direction == AccessibilityController.ScrollDirection.DOWN) {
            listOf(
                AccessibilityController.ScrollDirection.DOWN,
                AccessibilityController.ScrollDirection.UP,
            )
        } else {
            listOf(
                AccessibilityController.ScrollDirection.UP,
                AccessibilityController.ScrollDirection.DOWN,
            )
        }

        for (way in ways) {
            var steps = 0
            // The end of the list in this direction: nothing more to see this way.
            while (steps < MAX_SCROLLS && controller.scroll(way)) {
                steps++
                scrolled++
                onScreen(query)?.let { return found(query, it.id, scrolled) }
            }
        }
        return notFound(query, scrolled)
    }

    /**
     * The element with this text, if the screen has one.
     *
     * @param patient whether to wait for a screen that reads as empty. Worth it
     *   once, at the start, because an app that has just been launched is still
     *   drawing and an empty screen is not the same answer as "it is not here".
     *   Not worth it after every scroll, where it would turn a look through a
     *   chat list into half a minute.
     */
    private suspend fun onScreen(query: String, patient: Boolean = false): UiElement? {
        val attempts = if (patient) SETTLE_ATTEMPTS else 1
        repeat(attempts) { attempt ->
            val snapshot = controller.snapshot()
            if (snapshot.elements.isNotEmpty()) return snapshot.findByText(query).firstOrNull()
            if (attempt < attempts - 1) delay(SETTLE_MILLIS)
        }
        return null
    }

    private fun found(query: String, elementId: String, scrolled: Int) = ToolResult.Success(
        summary = "\"$query\" is on screen",
        data = mapOf("found" to "true", "element_id" to elementId, "scrolled" to scrolled.toString()),
        // It is on screen now; nothing about the screen is in doubt.
        verified = true,
    )

    /** Not finding something is a fact the agent can act on, not a failure. */
    private fun notFound(query: String, scrolled: Int) = ToolResult.Success(
        summary = "\"$query\" is not in this list",
        data = mapOf("found" to "false", "scrolled" to scrolled.toString()),
        verified = true,
    )

    private companion object {
        /** Enough to cross a long chat list, few enough to end. */
        const val MAX_SCROLLS = 12

        /** Looks at a screen that may still be drawing before believing it. */
        const val SETTLE_ATTEMPTS = 3
        const val SETTLE_MILLIS = 400L
    }
}

class SwipeTool(private val controller: AccessibilityController) : Tool {

    override val spec = ToolSpec(
        name = "swipe",
        description = "Swipe between two points. Last resort when no element can be matched.",
        parameters = listOf(
            ToolParameter("from_x", ParameterType.INTEGER, "Start X in pixels", minimum = 0.0),
            ToolParameter("from_y", ParameterType.INTEGER, "Start Y in pixels", minimum = 0.0),
            ToolParameter("to_x", ParameterType.INTEGER, "End X in pixels", minimum = 0.0),
            ToolParameter("to_y", ParameterType.INTEGER, "End Y in pixels", minimum = 0.0),
        ),
        requiredCapabilities = setOf(DeviceCapability.ACCESSIBILITY),
        verification = VerificationPolicy.OBSERVE_SCREEN,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        if (!controller.isConnected) return serviceUnavailable()
        val dispatched = controller.swipe(
            fromX = arguments.int("from_x"),
            fromY = arguments.int("from_y"),
            toX = arguments.int("to_x"),
            toY = arguments.int("to_y"),
        )
        return if (dispatched) {
            ToolResult.Success("Swiped", verified = false)
        } else {
            ToolResult.Failure(ToolErrorCode.NOT_SUPPORTED_ON_DEVICE, "The gesture could not be dispatched")
        }
    }
}

/** back / home / recents, as three small tools with no arguments. */
class GlobalActionTool(
    private val controller: AccessibilityController,
    name: String,
    description: String,
    private val action: suspend () -> Boolean,
) : Tool {

    override val spec = ToolSpec(
        name = name,
        description = description,
        requiredCapabilities = setOf(DeviceCapability.ACCESSIBILITY),
        verification = VerificationPolicy.OBSERVE_SCREEN,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        if (!controller.isConnected) return serviceUnavailable()
        return if (action()) {
            ToolResult.Success(spec.description, verified = false)
        } else {
            ToolResult.Failure(ToolErrorCode.INTERNAL_ERROR, "${spec.name} was rejected by the system")
        }
    }

    companion object {
        fun back(controller: AccessibilityController) =
            GlobalActionTool(controller, "press_back", "Go back") { controller.pressBack() }

        fun home(controller: AccessibilityController) =
            GlobalActionTool(controller, "press_home", "Go to the home screen") { controller.pressHome() }

        fun recents(controller: AccessibilityController) =
            GlobalActionTool(controller, "press_recents", "Show recent apps") { controller.pressRecents() }
    }
}

/**
 * Locates an element without touching it (master instruction §10).
 *
 * This is what lets the agent check a precondition — "is the Send button there
 * yet?" — as part of the verification loop, instead of clicking hopefully and
 * finding out afterwards.
 */
class FindElementTool(private val controller: AccessibilityController) : Tool {

    override val spec = ToolSpec(
        name = "find_element",
        description = "Check whether an element is on screen and describe it",
        parameters = listOf(
            ToolParameter("text", ParameterType.STRING, "Visible text, content description or resource id"),
        ),
        requiredCapabilities = setOf(DeviceCapability.ACCESSIBILITY),
        readOnly = true,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        if (!controller.isConnected) return serviceUnavailable()
        val query = arguments.string("text")

        return when (val resolved = controller.resolve(elementId = null, query = query)) {
            is AccessibilityController.ResolveResult.Found -> {
                val node = resolved.node
                val snapshot = controller.snapshot()
                val element = snapshot.findByText(query).firstOrNull()
                ToolResult.Success(
                    summary = "Found \"$query\" on screen",
                    data = buildMap {
                        put("found", "true")
                        element?.id?.let { put("element_id", it) }
                        put("clickable", node.isClickable.toString())
                        put("editable", node.isEditable.toString())
                        node.text?.toString()?.let { put("text", it) }
                    },
                )
            }

            is AccessibilityController.ResolveResult.Stale,
            is AccessibilityController.ResolveResult.NotFound,
            -> ToolResult.Success(
                // Not finding something is a fact, not a failure: the agent
                // needs the answer either way.
                summary = "\"$query\" is not on the current screen",
                data = mapOf("found" to "false"),
            )
        }
    }
}
