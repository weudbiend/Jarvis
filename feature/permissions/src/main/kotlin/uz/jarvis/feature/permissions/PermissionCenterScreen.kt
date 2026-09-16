package uz.jarvis.feature.permissions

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
import uz.jarvis.core.ui.components.StatusRow
import uz.jarvis.domain.permission.PermissionKind
import uz.jarvis.domain.permission.PermissionState
import uz.jarvis.domain.permission.PermissionStatus

/**
 * The Permission Center (README §38).
 *
 * Every capability shows its real state and, when it is missing, exactly what
 * the user has to do about it — no silent assumptions.
 */
@Composable
fun PermissionCenterScreen(
    statuses: List<PermissionStatus>,
    onRequest: (PermissionStatus) -> Unit,
    onOpenSettings: (PermissionStatus) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 12.dp),
    ) {
        Text(
            text = "JARVIS only uses what you grant. Nothing here is assumed.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        statuses.forEach { status ->
            SectionCard(
                title = status.capability.displayName,
                subtitle = status.requirement.rationale,
            ) {
                StatusRow(
                    label = when (status.state) {
                        PermissionState.GRANTED -> "Granted"
                        PermissionState.DENIED -> "Not granted"
                        PermissionState.PERMANENTLY_DENIED -> "Blocked — enable it in Settings"
                        PermissionState.UNSUPPORTED -> "Not available on this device"
                    },
                    granted = status.isGranted,
                    detail = if (status.isGranted) null else status.requirement.howToEnable,
                )

                if (!status.isGranted && status.state != PermissionState.UNSUPPORTED) {
                    when (status.requirement.kind) {
                        PermissionKind.RUNTIME ->
                            TextButton(onClick = { onRequest(status) }) { Text("Allow") }

                        PermissionKind.SPECIAL_ACCESS, PermissionKind.ROLE ->
                            TextButton(onClick = { onOpenSettings(status) }) { Text("Open Settings") }

                        PermissionKind.INSTALL_TIME -> Unit
                    }
                }
            }
        }
    }
}
