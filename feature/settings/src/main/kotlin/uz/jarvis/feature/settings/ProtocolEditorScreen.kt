package uz.jarvis.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import uz.jarvis.domain.automation.Protocol
import uz.jarvis.domain.automation.ProtocolStep
import uz.jarvis.domain.tool.ToolSensitivity
import uz.jarvis.domain.tool.ToolSpec

/**
 * Builds a command step by step, with no code anywhere.
 *
 * Every action JARVIS can take already declares its own name, its arguments
 * and what each one is for — the same contract the model is given. So this
 * screen is not a list of hand-written forms that somebody has to extend
 * whenever a tool is added: it reads the tool registry and draws the fields.
 * A new capability appears here the day it ships, in the right shape, for
 * free.
 *
 * Conditions are on every step for the same reason they are in a plan the
 * model writes: an app opens where it likes, and "go back, unless we are
 * already on the list" is the difference between a command that works every
 * morning and one that works on a good day.
 */
@Composable
fun ProtocolEditorScreen(
    /** The command being edited, or null when this is a new one. */
    editing: Protocol?,
    /** Everything this phone can do, as the registry declares it. */
    actions: List<ToolSpec>,
    onSave: (Protocol) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var name by remember(editing) { mutableStateOf(editing?.name.orEmpty()) }
    var description by remember(editing) { mutableStateOf(editing?.description.orEmpty()) }
    var reply by remember(editing) { mutableStateOf(editing?.reply.orEmpty()) }
    val steps = remember(editing) {
        mutableStateListOf<EditableStep>().apply {
            editing?.steps?.forEach { add(EditableStep.of(it)) }
        }
    }
    var picking by remember { mutableStateOf(false) }

    Column(modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.editor_name)) },
                    supportingText = { Text(stringResource(R.string.editor_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(stringResource(R.string.editor_description)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            itemsIndexed(steps) { index, step ->
                StepCard(
                    position = index + 1,
                    step = step,
                    spec = actions.firstOrNull { it.name == step.tool },
                    onChange = { steps[index] = it },
                    onRemove = { steps.removeAt(index) },
                    onMoveUp = if (index > 0) {
                        {
                            val above = steps[index - 1]
                            steps[index - 1] = steps[index]
                            steps[index] = above
                        }
                    } else {
                        null
                    },
                )
            }

            item {
                TextButton(onClick = { picking = true }) {
                    Text(stringResource(R.string.editor_add_step))
                }
            }

            item {
                OutlinedTextField(
                    value = reply,
                    onValueChange = { reply = it },
                    label = { Text(stringResource(R.string.editor_reply)) },
                    supportingText = { Text(stringResource(R.string.editor_reply_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.protocols_cancel)) }
            TextButton(
                enabled = name.isNotBlank() && steps.isNotEmpty(),
                onClick = {
                    onSave(
                        (editing ?: Protocol(id = "", name = "", steps = emptyList())).copy(
                            name = name.trim(),
                            description = description.trim().takeIf { it.isNotEmpty() },
                            reply = reply.trim().takeIf { it.isNotEmpty() },
                            steps = steps.map { it.toStep() },
                        ),
                    )
                },
            ) {
                Text(stringResource(R.string.editor_save))
            }
        }
    }

    if (picking) {
        ActionPicker(
            actions = actions,
            onDismiss = { picking = false },
            onPick = { spec ->
                picking = false
                steps.add(EditableStep(tool = spec.name))
            },
        )
    }
}

/** One step while it is being edited: the action, its fields, its condition. */
data class EditableStep(
    val tool: String,
    val values: Map<String, String> = emptyMap(),
    val whenScreenHas: String = "",
    val unlessScreenHas: String = "",
) {

    fun toStep(): ProtocolStep {
        // Built without buildMap on purpose: inside that builder "values" is
        // the map's own values, not this step's fields, and the compiler says
        // so in a place that looks nothing like the cause.
        val arguments = LinkedHashMap<String, String>()
        values.forEach { (key, value) -> if (value.isNotBlank()) arguments[key] = value.trim() }
        if (whenScreenHas.isNotBlank()) arguments[WHEN_SCREEN_HAS] = whenScreenHas.trim()
        if (unlessScreenHas.isNotBlank()) arguments[UNLESS_SCREEN_HAS] = unlessScreenHas.trim()
        return ProtocolStep(tool = tool, arguments = arguments)
    }

    companion object {
        const val WHEN_SCREEN_HAS = "when_screen_has"
        const val UNLESS_SCREEN_HAS = "unless_screen_has"

        fun of(step: ProtocolStep) = EditableStep(
            tool = step.tool,
            values = step.arguments.filterKeys { it != WHEN_SCREEN_HAS && it != UNLESS_SCREEN_HAS },
            whenScreenHas = step.arguments[WHEN_SCREEN_HAS].orEmpty(),
            unlessScreenHas = step.arguments[UNLESS_SCREEN_HAS].orEmpty(),
        )
    }
}

@Composable
private fun StepCard(
    position: Int,
    step: EditableStep,
    spec: ToolSpec?,
    onChange: (EditableStep) -> Unit,
    onRemove: () -> Unit,
    onMoveUp: (() -> Unit)?,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "$position. ${readable(step.tool)}",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                onMoveUp?.let {
                    TextButton(onClick = it) { Text(stringResource(R.string.editor_move_up)) }
                }
                TextButton(onClick = onRemove) { Text(stringResource(R.string.editor_remove)) }
            }

            spec?.description?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // The fields are the tool's own declared parameters, so an action
            // added to JARVIS tomorrow is editable here the same day.
            spec?.parameters?.forEach { parameter ->
                OutlinedTextField(
                    value = step.values[parameter.name].orEmpty(),
                    onValueChange = { onChange(step.copy(values = step.values + (parameter.name to it))) },
                    label = { Text(readable(parameter.name) + if (parameter.required) "" else " —") },
                    supportingText = { Text(parameter.description) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            OutlinedTextField(
                value = step.unlessScreenHas,
                onValueChange = { onChange(step.copy(unlessScreenHas = it)) },
                label = { Text(stringResource(R.string.editor_unless_screen_has)) },
                supportingText = { Text(stringResource(R.string.editor_condition_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = step.whenScreenHas,
                onValueChange = { onChange(step.copy(whenScreenHas = it)) },
                label = { Text(stringResource(R.string.editor_when_screen_has)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ActionPicker(actions: List<ToolSpec>, onDismiss: () -> Unit, onPick: (ToolSpec) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.editor_pick_action)) },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                itemsIndexed(actions) { _, spec ->
                    TextButton(onClick = { onPick(spec) }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(readable(spec.name), style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = spec.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (spec.sensitivity == ToolSensitivity.ROUTINE) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    // Sending, calling, paying: worth seeing
                                    // before it is added, not after.
                                    MaterialTheme.colorScheme.error
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.protocols_cancel)) } },
    )
}

/** "open_app" is a name for a program; "open app" is a name for a person. */
private fun readable(name: String): String =
    name.replace('_', ' ').replaceFirstChar { it.uppercase() }
