package uz.jarvis.feature.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import uz.jarvis.domain.memory.MemoryEntry
import uz.jarvis.domain.memory.MemoryKind

/**
 * What JARVIS remembers, and the controls to change it (README §26, §56).
 *
 * Every entry is visible and individually deletable; there is no hidden store.
 */
@Composable
fun MemoryScreen(
    entries: List<MemoryEntry>,
    onDelete: (MemoryEntry) -> Unit,
    onDeleteAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        Text(
            text = stringResource(R.string.memory_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )

        LazyColumn(Modifier.weight(1f)) {
            items(entries, key = { it.id }) { entry ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(kindLabel(entry.kind)),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(entry.content, style = MaterialTheme.typography.bodyLarge)
                        if (entry.localOnly) {
                            Text(
                                text = stringResource(R.string.memory_local_only),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    TextButton(onClick = { onDelete(entry) }) {
                        Text(stringResource(R.string.memory_forget))
                    }
                }
            }
        }

        if (entries.isNotEmpty()) {
            TextButton(onClick = onDeleteAll, modifier = Modifier.padding(16.dp)) {
                Text(stringResource(R.string.memory_forget_all))
            }
        }
    }
}

/** Memory kinds are shown in the user's language, not as enum names. */
private fun kindLabel(kind: MemoryKind): Int = when (kind) {
    MemoryKind.IDENTITY -> R.string.memory_kind_identity
    MemoryKind.PREFERENCE -> R.string.memory_kind_preference
    MemoryKind.ROUTINE -> R.string.memory_kind_routine
    MemoryKind.INSTRUCTION -> R.string.memory_kind_instruction
    MemoryKind.FACT -> R.string.memory_kind_fact
}
