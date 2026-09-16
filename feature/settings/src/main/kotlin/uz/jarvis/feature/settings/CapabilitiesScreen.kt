package uz.jarvis.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import uz.jarvis.core.ui.components.SectionCard
import uz.jarvis.domain.tool.ToolSensitivity
import uz.jarvis.domain.tool.ToolSpec

/**
 * Connected capabilities (README §37 screen 6): every tool JARVIS has, whether
 * it can run right now, and whether it will ask before acting.
 */
@Composable
fun CapabilitiesScreen(
    allTools: List<ToolSpec>,
    availableToolNames: Set<String>,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
        Text(
            text = "${availableToolNames.size} of ${allTools.size} capabilities are ready to use.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        allTools.sortedBy { it.name }.forEach { spec ->
            val ready = spec.name in availableToolNames
            SectionCard(title = spec.name, subtitle = spec.description) {
                Text(
                    text = buildString {
                        append(if (ready) "Ready" else "Blocked")
                        if (spec.requiredCapabilities.isNotEmpty()) {
                            append(" · needs ")
                            append(spec.requiredCapabilities.joinToString { it.displayName })
                        }
                        when (spec.sensitivity) {
                            ToolSensitivity.CRITICAL -> append(" · always confirmed")
                            ToolSensitivity.ELEVATED -> append(" · confirmed by default")
                            ToolSensitivity.ROUTINE -> Unit
                        }
                        if (!spec.availableOffline) append(" · needs internet")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (ready) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
            }
        }
    }
}
