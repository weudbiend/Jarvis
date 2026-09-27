package uz.jarvis.data.tools

import uz.jarvis.core.common.Clock
import uz.jarvis.domain.automation.Protocol
import uz.jarvis.domain.automation.ProtocolStep
import uz.jarvis.domain.repository.ProtocolRepository
import uz.jarvis.domain.tool.ParameterType
import uz.jarvis.domain.tool.Tool
import uz.jarvis.domain.tool.ToolArguments
import uz.jarvis.domain.tool.ToolErrorCode
import uz.jarvis.domain.tool.ToolParameter
import uz.jarvis.domain.tool.ToolResult
import uz.jarvis.domain.tool.ToolSpec
import java.util.UUID

/**
 * Saves what JARVIS just did under a name the user chose.
 *
 * "Запомни это как «утро маме»" — and from then on those words run the same
 * steps with no model, no network and no cost. The model decides what counts
 * as such a request, because phrasings are endless and a table of them is not
 * understanding; all this tool does is take the name and write the row.
 */
class SaveProtocolTool(
    private val protocols: ProtocolRepository,
    /** The steps of the last turn that actually did something. */
    private val lastPlan: () -> List<ProtocolStep>,
    private val clock: Clock = Clock.SYSTEM,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : Tool {

    override val spec = ToolSpec(
        name = "save_protocol",
        description = "Save what you just did as a named command the user can run again for free. " +
            "Use when the user asks to remember, save or name what was just done.",
        parameters = listOf(
            ToolParameter("name", ParameterType.STRING, "What the user will say to run it"),
            ToolParameter(
                name = "description",
                type = ParameterType.STRING,
                description = "One line about what it does, for the list screen",
                required = false,
            ),
            ToolParameter(
                name = "reply",
                type = ParameterType.STRING,
                description = "What to say when it finishes, if not the default",
                required = false,
            ),
        ),
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        val name = arguments.string("name").trim()
        if (name.isEmpty()) {
            return ToolResult.Failure(ToolErrorCode.INVALID_ARGUMENTS, "A protocol needs a name")
        }

        val steps = lastPlan()
        if (steps.isEmpty()) {
            return ToolResult.Failure(
                code = ToolErrorCode.TARGET_NOT_FOUND,
                message = "There is nothing to save: the last thing you did changed nothing on the " +
                    "phone. Do the task first, then save it.",
            )
        }

        // A name that already exists is replaced rather than duplicated: two
        // protocols answering to the same words is a coin toss the user did
        // not ask for.
        val existing = protocols.all().firstOrNull { it.name.equals(name, ignoreCase = true) }
        val protocol = Protocol(
            id = existing?.id ?: newId(),
            name = name,
            steps = steps,
            description = arguments.stringOrNull("description")?.trim()?.takeIf { it.isNotEmpty() },
            reply = arguments.stringOrNull("reply")?.trim()?.takeIf { it.isNotEmpty() },
            createdAtEpochMillis = clock.nowEpochMillis(),
        )
        protocols.save(protocol)

        return ToolResult.Success(
            summary = "Saved \"$name\" — ${steps.size} steps",
            data = mapOf("name" to name, "steps" to steps.size.toString()),
        )
    }
}

/** What the user has saved, so JARVIS can answer "what can I say?". */
class ListProtocolsTool(private val protocols: ProtocolRepository) : Tool {

    override val spec = ToolSpec(
        name = "list_protocols",
        description = "List the commands the user has saved, with what each one does",
        readOnly = true,
    )

    override suspend fun execute(arguments: ToolArguments): ToolResult {
        val saved = protocols.all()
        if (saved.isEmpty()) {
            return ToolResult.Success("The user has not saved any commands yet")
        }
        return ToolResult.Success(
            summary = "${saved.size} saved commands",
            data = mapOf(
                "commands" to saved.joinToString("\n") { protocol ->
                    val what = protocol.description ?: protocol.steps.joinToString(", ") { it.tool }
                    "\"${protocol.name}\": $what"
                },
            ),
        )
    }
}
