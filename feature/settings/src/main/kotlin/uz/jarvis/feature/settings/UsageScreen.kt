package uz.jarvis.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import uz.jarvis.core.ui.components.SectionCard
import uz.jarvis.domain.usage.UsageSummary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Usage and cost, as reported by the backend (README §33, §37 screen 7). */
@Composable
fun UsageScreen(
    summary: UsageSummary?,
    error: String?,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val formatter = SimpleDateFormat("d MMM", Locale.getDefault())

    Column(modifier.fillMaxSize().padding(vertical = 12.dp)) {
        if (summary == null) {
            Text(
                text = error ?: stringResource(R.string.usage_loading),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp),
                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            SectionCard(
                title = stringResource(R.string.usage_period),
                subtitle = "${formatter.format(Date(summary.periodStartEpochMillis))} – " +
                    formatter.format(Date(summary.periodEndEpochMillis)),
            ) {
                Text(stringResource(R.string.usage_requests, summary.requestCount))
                Text(stringResource(R.string.usage_input_tokens, summary.inputTokens))
                Text(stringResource(R.string.usage_output_tokens, summary.outputTokens))
                Text(stringResource(R.string.usage_cost, "%.4f".format(summary.estimatedCostUsd)))
                summary.quotaRemaining?.let { remaining ->
                    Text(
                        stringResource(
                            R.string.usage_quota,
                            remaining,
                            summary.quotaRequests?.toString() ?: "—",
                        ),
                    )
                }
            }
        }
        TextButton(onClick = onRefresh, modifier = Modifier.padding(horizontal = 16.dp)) {
            Text(stringResource(R.string.usage_refresh))
        }
    }
}
