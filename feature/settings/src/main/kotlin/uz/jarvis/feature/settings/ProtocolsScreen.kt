package uz.jarvis.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uz.jarvis.domain.automation.Protocol
import uz.jarvis.domain.automation.ProtocolOrigin

/**
 * The user's own commands: what they are, what they do, and what can be done
 * with them.
 *
 * Everything on this screen is free to use — running a protocol costs nothing,
 * which is the whole point of the feature — so the screen is built around
 * doing rather than reading: tap to run, tick several to run them one after
 * another or send them all to somebody in one go.
 *
 * Imported protocols are marked. Somebody else's command is somebody else's
 * instructions for your phone, and the import dialog writes them out in full
 * before anything is saved.
 */
@Composable
fun ProtocolsScreen(
    protocols: List<Protocol>,
    onRun: (List<Protocol>) -> Unit,
    onShare: (List<Protocol>) -> Unit,
    onDelete: (List<Protocol>) -> Unit,
    onImport: (String) -> Unit,
    /** Set while an imported document is waiting to be looked at and accepted. */
    pendingImport: PendingImport?,
    onAcceptImport: () -> Unit,
    onDismissImport: () -> Unit,
    /** Opens the step editor: null for a new command, a protocol to change one. */
    onEdit: (Protocol?) -> Unit,
    /** Minimises JARVIS and writes down what the user does next. */
    onRecord: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var showPaste by remember { mutableStateOf(false) }
    var showRecordHint by remember { mutableStateOf(false) }

    val chosen = protocols.filter { it.id in selected }

    Column(modifier.fillMaxSize()) {
        Text(
            text = stringResource(R.string.protocols_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )

        /*
         * One row of actions for however many are ticked.
         *
         * "Run" plays them in the order they were ticked off the list, which
         * is what "one button for all my commands" means in practice: a
         * morning that opens three apps is three protocols and one tap.
         */
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { onRun(chosen) }, enabled = chosen.isNotEmpty()) {
                Text(stringResource(R.string.protocols_run_selected, chosen.size))
            }
            TextButton(onClick = { onShare(chosen) }, enabled = chosen.isNotEmpty()) {
                Text(stringResource(R.string.protocols_share_selected))
            }
            TextButton(
                onClick = {
                    onDelete(chosen)
                    selected = emptySet()
                },
                enabled = chosen.isNotEmpty(),
            ) {
                Text(stringResource(R.string.protocols_delete_selected))
            }
        }

        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextButton(
                onClick = { selected = if (chosen.size == protocols.size) emptySet() else protocols.map { it.id }.toSet() },
                enabled = protocols.isNotEmpty(),
            ) {
                Text(stringResource(R.string.protocols_select_all))
            }
            TextButton(onClick = { showPaste = true }) {
                Text(stringResource(R.string.protocols_import))
            }
            TextButton(onClick = { onEdit(null) }) {
                Text(stringResource(R.string.protocols_create))
            }
            TextButton(onClick = { showRecordHint = true }) {
                Text(stringResource(R.string.protocols_record))
            }
        }

        if (protocols.isEmpty()) {
            Text(
                text = stringResource(R.string.protocols_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(protocols, key = { it.id }) { protocol ->
                ProtocolCard(
                    protocol = protocol,
                    checked = protocol.id in selected,
                    onCheckedChange = { checked ->
                        selected = if (checked) selected + protocol.id else selected - protocol.id
                    },
                    onRun = { onRun(listOf(protocol)) },
                    onEdit = { onEdit(protocol) },
                )
            }
        }
    }

    if (showRecordHint) {
        /*
         * The one thing to say before the screen disappears.
         *
         * Recording works by getting out of the way, so the instructions have
         * to arrive before that happens — including how it ends, which is by
         * coming back here.
         */
        AlertDialog(
            onDismissRequest = { showRecordHint = false },
            title = { Text(stringResource(R.string.protocols_record)) },
            text = { Text(stringResource(R.string.protocols_record_hint)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRecordHint = false
                        onRecord()
                    },
                ) {
                    Text(stringResource(R.string.protocols_record_start))
                }
            },
            dismissButton = {
                TextButton(onClick = { showRecordHint = false }) {
                    Text(stringResource(R.string.protocols_cancel))
                }
            },
        )
    }

    if (showPaste) {
        PasteDialog(
            onDismiss = { showPaste = false },
            onPaste = { text ->
                showPaste = false
                onImport(text)
            },
        )
    }

    pendingImport?.let { pending ->
        ImportDialog(pending = pending, onAccept = onAcceptImport, onDismiss = onDismissImport)
    }
}

/** A protocol document somebody was sent, read but not yet accepted. */
data class PendingImport(
    val protocols: List<Protocol>,
    /** Why it cannot be accepted, when it cannot. */
    val problem: String? = null,
    /** True when any step does something irreversible. */
    val sensitive: Boolean = false,
)

@Composable
private fun ProtocolCard(
    protocol: Protocol,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onRun: () -> Unit,
    onEdit: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = checked, onCheckedChange = onCheckedChange)
            Column(
                modifier = Modifier.weight(1f).clickable(onClick = onEdit),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(protocol.name, style = MaterialTheme.typography.titleMedium)
                protocol.description?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = protocol.steps.joinToString(" → ") { step ->
                        step.arguments.values.firstOrNull()?.takeIf { it.isNotBlank() }
                            ?: step.tool.replace('_', ' ')
                    },
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (protocol.origin == ProtocolOrigin.IMPORTED) {
                    Text(
                        text = protocol.author?.let { stringResource(R.string.protocols_imported_from, it) }
                            ?: stringResource(R.string.protocols_imported),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
            TextButton(onClick = onRun) { Text(stringResource(R.string.protocols_run)) }
        }
    }
}

@Composable
private fun PasteDialog(onDismiss: () -> Unit, onPaste: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.protocols_import)) },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.protocols_import_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onPaste(text) }, enabled = text.isNotBlank()) {
                Text(stringResource(R.string.protocols_import_read))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.protocols_cancel)) } },
    )
}

/**
 * What somebody sent, written out before it is kept.
 *
 * An imported protocol is a list of things that will happen on this phone
 * when a phrase is said, written by somebody else. Nobody should have to take
 * that on trust from a name, so every step is on screen, and anything
 * irreversible is called out above them.
 */
@Composable
private fun ImportDialog(pending: PendingImport, onAccept: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.protocols_import_title, pending.protocols.size)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                pending.problem?.let {
                    Text(text = it, color = MaterialTheme.colorScheme.error)
                }
                if (pending.sensitive) {
                    Text(
                        text = stringResource(R.string.protocols_import_sensitive),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                pending.protocols.forEach { protocol ->
                    Text(protocol.name, style = MaterialTheme.typography.titleSmall)
                    protocol.steps.forEachIndexed { index, step ->
                        Text(
                            text = "${index + 1}. ${step.tool.replace('_', ' ')} " +
                                step.arguments.entries.joinToString(", ") { "${it.key}=${it.value}" },
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (pending.problem == null) {
                TextButton(onClick = onAccept) { Text(stringResource(R.string.protocols_import_keep)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.protocols_cancel)) } },
    )
}
