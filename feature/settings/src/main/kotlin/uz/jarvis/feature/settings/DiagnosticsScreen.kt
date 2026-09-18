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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import uz.jarvis.domain.tool.ToolExecutionRecord
import uz.jarvis.domain.tool.ToolResult

/**
 * Debug / diagnostics for beta builds (README §37, master instruction §39, §57).
 *
 * Two views of the same run: the per-execution agent trace
 * (request → plan → tool → observation → verification → response) and the raw
 * tool log. Both are redacted before they are stored.
 */
@Composable
fun DiagnosticsScreen(
    executions: List<ToolExecutionRecord>,
    traces: List<String>,
    onExport: () -> Unit,
    /** Which build this is, e.g. "0.1.0-alpha.57-debug (build 57)". */
    buildLabel: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        // First thing on the screen, because "is the new APK actually
        // installed?" is the question that has to be answered before any of the
        // rest of this means anything — and it used to be answerable only by
        // exporting the report and reading it.
        Text(
            text = buildLabel,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
        )
        Text(
            text = stringResource(R.string.diagnostics_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )

        LazyColumn(Modifier.weight(1f)) {
            if (traces.isNotEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.diagnostics_traces),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                items(traces) { trace ->
                    Text(
                        text = trace,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .horizontalScroll(rememberScrollState()),
                    )
                }
            }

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
                    when (val result = record.result) {
                        is ToolResult.Success -> Text(
                            text = stringResource(
                                if (result.verified) {
                                    R.string.diagnostics_ok
                                } else {
                                    R.string.diagnostics_ok_unverified
                                },
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )

                        is ToolResult.Failure -> Text(
                            // Technical detail belongs here, not in the assistant's
                            // spoken answer (master instruction §60).
                            text = "${result.code.name.lowercase()}: ${result.message}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )

                        is ToolResult.NeedsConfirmation -> Text(
                            text = stringResource(R.string.diagnostics_awaiting_confirmation),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
            }
        }

        TextButton(onClick = onExport, modifier = Modifier.padding(16.dp)) {
            Text(stringResource(R.string.diagnostics_export))
        }
    }
}
