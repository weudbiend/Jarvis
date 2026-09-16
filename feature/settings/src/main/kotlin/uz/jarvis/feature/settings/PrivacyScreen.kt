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
import androidx.compose.ui.res.stringResource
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

        SectionCard(title = stringResource(R.string.privacy_cloud_title)) {
            Text(
                text = stringResource(R.string.privacy_cloud_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            ToggleRow(
                label = stringResource(R.string.privacy_minimise),
                checked = settings.privacy.minimiseDataSentToCloud,
                onCheckedChange = { enabled ->
                    onUpdate { current -> current.copy(privacy = current.privacy.copy(minimiseDataSentToCloud = enabled)) }
                },
            )
            ToggleRow(
                label = stringResource(R.string.privacy_notifications),
                checked = settings.privacy.storeNotificationHistory,
                description = stringResource(R.string.privacy_notifications_detail),
                onCheckedChange = { enabled ->
                    onUpdate { current -> current.copy(privacy = current.privacy.copy(storeNotificationHistory = enabled)) }
                },
            )
            ToggleRow(
                label = stringResource(R.string.privacy_sync_memory),
                checked = settings.privacy.syncMemoryToCloud,
                description = stringResource(R.string.privacy_sync_memory_detail),
                onCheckedChange = { enabled ->
                    onUpdate { current -> current.copy(privacy = current.privacy.copy(syncMemoryToCloud = enabled)) }
                },
            )
            ToggleRow(
                label = stringResource(R.string.privacy_diagnostics),
                checked = settings.privacy.diagnosticsEnabled,
                onCheckedChange = { enabled ->
                    onUpdate { current -> current.copy(privacy = current.privacy.copy(diagnosticsEnabled = enabled)) }
                },
            )
        }

        SectionCard(
            title = stringResource(R.string.privacy_data_title),
            subtitle = stringResource(R.string.privacy_data_subtitle),
        ) {
            TextButton(onClick = onClearConversations) {
                Text(stringResource(R.string.privacy_clear_conversations))
            }
            TextButton(onClick = onForgetMemory) {
                Text(stringResource(R.string.privacy_forget_memory))
            }
            TextButton(onClick = onDeleteAccount) {
                Text(stringResource(R.string.privacy_delete_account))
            }
        }
    }
}
