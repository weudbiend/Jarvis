package uz.jarvis.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import uz.jarvis.domain.app.InstalledApp
import uz.jarvis.domain.automation.Protocol
import uz.jarvis.domain.automation.ProtocolStep
import uz.jarvis.domain.tool.ToolSensitivity
import uz.jarvis.domain.tool.ToolSpec

/**
 * Builds a command step by step, with no code and as little typing as the
 * phone can get away with.
 *
 * The first version of this screen was a list of English tool names and empty
 * text boxes, and the honest verdict on it was that nobody could tell what to
 * put in them. So: every action is named in the user's own language, a field
 * that means "an app" is a list of the apps on this phone, a field with a
 * fixed set of answers is a row of buttons, and a field that really is free
 * text comes with examples you can tap.
 *
 * What is not hand-written is the structure: the actions and their fields
 * still come from the tool registry, so a capability added tomorrow appears
 * here the same day. Only the wording lives in [ActionCatalog], and an action
 * with no entry there still works — it just arrives under its own name.
 */
@Composable
fun ProtocolEditorScreen(
    /** The command being edited, or null when this is a new one. */
    editing: Protocol?,
    /** Everything this phone can do, as the registry declares it. */
    actions: List<ToolSpec>,
    /** The apps on this phone, for the fields that name one. */
    apps: List<InstalledApp>,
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
    val offered = remember(actions) {
        actions.filterNot { it.readOnly || it.name in ActionCatalog.hidden }
    }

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
                Column {
                    // The chain, drawn the only way it needs to be: each step
                    // numbered, with an arrow to the next. The first version
                    // of this screen was four identical cards of open text
                    // boxes, and the honest complaint about it was that the
                    // order was impossible to see.
                    if (index > 0) {
                        Text(
                            text = "↓",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 24.dp, bottom = 4.dp),
                        )
                    }
                    StepCard(
                        position = index + 1,
                        step = step,
                        spec = offered.firstOrNull { it.name == step.tool },
                        apps = apps,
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
            actions = offered,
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
    /** Whether the condition fields are on screen. */
    val showCondition: Boolean = false,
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
            showCondition = step.arguments.keys.any { it == WHEN_SCREEN_HAS || it == UNLESS_SCREEN_HAS },
        )
    }
}

@Composable
private fun StepCard(
    position: Int,
    step: EditableStep,
    spec: ToolSpec?,
    apps: List<InstalledApp>,
    onChange: (EditableStep) -> Unit,
    onRemove: () -> Unit,
    onMoveUp: (() -> Unit)?,
) {
    // Shut until it is being changed. A step reads as one line — "Напечатать
    // «Доброе утро» в поле «Сообщение»" — and the fields only appear for the
    // one being worked on, so the shape of the whole command stays visible.
    var open by remember(step.tool, position) { mutableStateOf(step.values.isEmpty()) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(
                    modifier = Modifier.weight(1f).clickable { open = !open },
                ) {
                    Text(
                        text = "$position. ${actionName(step.tool)}",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (!open) {
                        Text(
                            text = summarise(step),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                onMoveUp?.let {
                    TextButton(onClick = it) { Text(stringResource(R.string.editor_move_up)) }
                }
                TextButton(onClick = onRemove) { Text(stringResource(R.string.editor_remove)) }
            }

            if (open) {
                actionHint(step.tool, spec)?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                spec?.parameters?.forEach { parameter ->
                    Field(
                        tool = step.tool,
                        parameter = parameter.name,
                        label = fieldName(parameter.name, parameter.description),
                        required = parameter.required,
                        allowed = parameter.allowedValues,
                        apps = apps,
                        value = step.values[parameter.name].orEmpty(),
                        onValue = { onChange(step.copy(values = step.values + (parameter.name to it))) },
                    )
                }

                if (step.showCondition) {
                    Text(
                        text = stringResource(R.string.editor_condition),
                        style = MaterialTheme.typography.labelLarge,
                    )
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
                } else {
                    // Out of the way until it is wanted. Most steps do not
                    // need a condition, and two empty boxes under every one
                    // of them is what made the first version unreadable.
                    TextButton(onClick = { onChange(step.copy(showCondition = true)) }) {
                        Text(stringResource(R.string.editor_add_condition))
                    }
                }
            }
        }
    }
}

/**
 * One field, drawn as whatever it actually is.
 *
 * A closed set of answers is a row of buttons; an app is the list of apps on
 * this phone; anything else is a box, with examples underneath when we have
 * any. The point is that the question "what do I even type here?" should not
 * come up.
 */
// FlowRow is still experimental in the Compose version this app builds
// against; wrapping chips is worth one opt-in.
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Field(
    tool: String,
    parameter: String,
    label: String,
    required: Boolean,
    allowed: List<String>,
    apps: List<InstalledApp>,
    value: String,
    onValue: (String) -> Unit,
) {
    var pickingApp by remember { mutableStateOf(false) }
    val title = if (required) label else "$label · ${stringResource(R.string.editor_optional)}"

    when {
        allowed.isNotEmpty() -> {
            Text(title, style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                allowed.forEach { option ->
                    FilterChip(
                        selected = value == option,
                        onClick = { onValue(option) },
                        label = { Text(option) },
                    )
                }
            }
        }

        ActionCatalog.isAppField(parameter) -> {
            Text(title, style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = { pickingApp = true }) {
                Text(value.ifEmpty { stringResource(R.string.editor_pick_app) })
            }
        }

        else -> {
            OutlinedTextField(
                value = value,
                onValueChange = onValue,
                label = { Text(title) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            ActionCatalog.examplesFor(tool, parameter)?.let { array ->
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    stringArrayResource(array).forEach { example ->
                        AssistChip(onClick = { onValue(example) }, label = { Text(example) })
                    }
                }
            }
        }
    }

    if (pickingApp) {
        AppPicker(
            apps = apps,
            onDismiss = { pickingApp = false },
            onPick = {
                pickingApp = false
                onValue(it.label)
            },
        )
    }
}

@Composable
private fun AppPicker(apps: List<InstalledApp>, onDismiss: () -> Unit, onPick: (InstalledApp) -> Unit) {
    var query by remember { mutableStateOf("") }
    val shown = remember(query, apps) {
        if (query.isBlank()) apps else apps.filter { it.label.contains(query, ignoreCase = true) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.editor_pick_app)) },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(stringResource(R.string.editor_search_apps)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                    items(shown, key = { it.packageName }) { app ->
                        TextButton(onClick = { onPick(app) }, modifier = Modifier.fillMaxWidth()) {
                            Text(app.label, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.protocols_cancel)) } },
    )
}

@Composable
private fun ActionPicker(actions: List<ToolSpec>, onDismiss: () -> Unit, onPick: (ToolSpec) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.editor_pick_action)) },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(actions, key = { it.name }) { spec ->
                    TextButton(onClick = { onPick(spec) }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(actionName(spec.name), style = MaterialTheme.typography.titleSmall)
                            actionHint(spec.name, spec)?.let {
                                Text(
                                    text = it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (spec.sensitivity == ToolSensitivity.ROUTINE) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        // Sending, calling, paying: worth
                                        // seeing before it is added.
                                        MaterialTheme.colorScheme.error
                                    },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.protocols_cancel)) } },
    )
}

/** A step in one line: what it does to what, for a card that is shut. */
@Composable
private fun summarise(step: EditableStep): String {
    val filled = step.values.values.filter { it.isNotBlank() }
    val what = if (filled.isEmpty()) stringResource(R.string.editor_nothing_set) else filled.joinToString(" · ")
    return when {
        step.unlessScreenHas.isNotBlank() ->
            what + " " + stringResource(R.string.editor_summary_unless, step.unlessScreenHas)
        step.whenScreenHas.isNotBlank() ->
            what + " " + stringResource(R.string.editor_summary_when, step.whenScreenHas)
        else -> what
    }
}

/** The action's name in the user's language, or its own if we have none. */
@Composable
private fun actionName(tool: String): String =
    ActionCatalog.copyFor(tool)?.let { stringResource(it.label) }
        ?: tool.replace('_', ' ').replaceFirstChar { it.uppercase() }

/** The same for its one-line explanation; the model's wording is the fallback. */
@Composable
private fun actionHint(tool: String, spec: ToolSpec?): String? =
    ActionCatalog.copyFor(tool)?.let { stringResource(it.hint) } ?: spec?.description

@Composable
private fun fieldName(parameter: String, fallback: String): String =
    ActionCatalog.fieldLabel(parameter)?.let { stringResource(it) } ?: fallback
