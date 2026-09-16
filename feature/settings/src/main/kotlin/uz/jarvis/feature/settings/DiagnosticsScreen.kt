package uz.jarvis.feature.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import uz.jarvis.domain.tool.ToolExecutionRecord
import uz.jarvis.domain.tool.ToolResult

/**
 * Debug / diagnostics for beta builds (README §37 screen 10, §40).
 *
 * Shows what JARVIS actually did — tool by tool — and can export a report that
 * contains no secrets.
 */
@Composable
fun DiagnosticsScreen(
    executions: List<ToolExecutionRecord>,
    onExport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        Text(
            text = "Recent tool executions. Arguments are redacted before they are recorded.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )

        LazyColumn(Modifier.weight(1f)) {
            items(executions, key = { it.callId + it.startedAtEpochMillis }) { record ->
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(
                        text = "${record.toolName} · ${record.durationMillis} ms",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = record.redactedArguments.entries.joinToString { "${it.key}=${it.value}" },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                    )
                    val (label, color) = when (val result = record.result) {
                        is ToolResult.Success ->
                            (if (result.verified) "ok" else "ok (unverified)") to MaterialTheme.colorScheme.primary

                        is ToolResult.Failure ->
                            "${result.code.name.lowercase()}: ${result.message}" to MaterialTheme.colorScheme.error

                        is ToolResult.NeedsConfirmation ->
                            "waiting for confirmation" to MaterialTheme.colorScheme.tertiary
                    }
                    Text(label, style = MaterialTheme.typography.bodyMedium, color = color)
                }
            }
        }

        TextButton(onClick = onExport, modifier = Modifier.padding(16.dp)) {
            Text("Export diagnostics")
        }
    }
}
