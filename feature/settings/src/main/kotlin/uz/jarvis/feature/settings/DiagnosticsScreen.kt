package uz.jarvis.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    /**
     * The state of the things a trace cannot show: the session and the server.
     *
     * A whole day was spent on "the voice input does not work" that was in fact
     * one line in a trace — gateway: NotSignedIn — meaning the request never
     * left the phone. And "the server is not doing what you changed" and "the
     * server was never updated" look identical from here. Both belong on the
     * screen the user is already photographing.
     */
    statusLines: List<String> = emptyList(),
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

        /*
         * Everything here wraps.
         *
         * The trace lines and the tool arguments used to sit in a horizontal
         * scroller, which on a phone is indistinguishable from text cut off at
         * the edge of the screen: the interesting half of every line — what the
         * tool returned — was the half nobody could see. A diagnostics screen
         * that hides the diagnosis is worse than none, and asking the reader to
         * drag each line sideways is not a fix.
         */
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (statusLines.isNotEmpty()) {
                item {
                    DiagnosticsCard {
                        statusLines.forEach { line ->
                            Text(
                                text = line,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (traces.isNotEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.diagnostics_traces),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                items(traces) { trace ->
                    DiagnosticsCard {
                        Text(
                            text = trace,
                            style = MaterialTheme.typography.bodySmall.copy(
                                // A trace is columns of times and names: a
                                // fixed-width face is what makes it scannable.
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            items(executions, key = { it.callId + it.startedAtEpochMillis }) { record ->
                DiagnosticsCard {
                    Text(
                        text = "${record.toolName} · ${record.durationMillis} ms",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    val arguments = record.redactedArguments.entries
                        .joinToString("\n") { "${it.key} = ${it.value}" }
                    if (arguments.isNotBlank()) {
                        Text(
                            text = arguments,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    when (val result = record.result) {
                        is ToolResult.Success -> Text(
                            text = stringResource(
                                if (result.verified) {
                                    R.string.diagnostics_ok
                                } else {
                                    R.string.diagnostics_ok_unverified
                                },
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )

                        is ToolResult.Failure -> Text(
                            // Technical detail belongs here, not in the assistant's
                            // spoken answer (master instruction §60).
                            text = "${result.code.name.lowercase()}: ${result.message}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )

                        is ToolResult.NeedsConfirmation -> Text(
                            text = stringResource(R.string.diagnostics_awaiting_confirmation),
                            style = MaterialTheme.typography.labelLarge,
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

/** One entry, boxed, so a long trace reads as a block rather than a wall. */
@Composable
private fun DiagnosticsCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            content()
        }
    }
}
