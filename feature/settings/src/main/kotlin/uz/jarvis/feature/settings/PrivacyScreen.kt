package uz.jarvis.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import uz.jarvis.core.ui.components.SectionCard
import uz.jarvis.core.ui.components.ToggleRow
import uz.jarvis.domain.settings.AssistantSettings

/** Privacy and data ownership (README §55, §56). */
@Composable
fun PrivacyScreen(
    settings: AssistantSettings,
    onUpdate: ((AssistantSettings) -> AssistantSettings) -> Unit,
    onClearConversations: () -> Unit,
    onForgetMemory: () -> Unit,
    onDeleteAccount: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {

        SectionCard(title = "What leaves the device") {
            Text(
                text = "JARVIS sends the smallest piece of context a request needs — not your whole " +
                    "screen and not your notification history.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            ToggleRow(
                label = "Minimise what is sent to the cloud",
                checked = settings.privacy.minimiseDataSentToCloud,
                onCheckedChange = { enabled ->
                    onUpdate { current -> current.copy(privacy = current.privacy.copy(minimiseDataSentToCloud = enabled)) }
                },
            )
            ToggleRow(
                label = "Keep recent notifications in memory",
                checked = settings.privacy.storeNotificationHistory,
                description = "Needed to answer \"who messaged me?\". Never written to disk.",
                onCheckedChange = { enabled ->
                    onUpdate { current -> current.copy(privacy = current.privacy.copy(storeNotificationHistory = enabled)) }
                },
            )
            ToggleRow(
                label = "Sync memory to my account",
                checked = settings.privacy.syncMemoryToCloud,
                description = "Off by default: memory stays on this phone.",
                onCheckedChange = { enabled ->
                    onUpdate { current -> current.copy(privacy = current.privacy.copy(syncMemoryToCloud = enabled)) }
                },
            )
            ToggleRow(
                label = "Collect diagnostics for beta builds",
                checked = settings.privacy.diagnosticsEnabled,
                onCheckedChange = { enabled ->
                    onUpdate { current -> current.copy(privacy = current.privacy.copy(diagnosticsEnabled = enabled)) }
                },
            )
        }

        SectionCard(title = "Your data", subtitle = "It is yours; remove any of it at any time.") {
            TextButton(onClick = onClearConversations) { Text("Clear conversation history") }
            TextButton(onClick = onForgetMemory) { Text("Delete everything JARVIS remembers") }
            TextButton(onClick = onDeleteAccount) { Text("Delete my account") }
        }
    }
}
