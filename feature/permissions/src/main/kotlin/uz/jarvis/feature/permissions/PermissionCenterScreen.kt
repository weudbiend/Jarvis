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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import uz.jarvis.core.ui.components.SectionCard
import uz.jarvis.core.ui.components.StatusRow
import uz.jarvis.domain.permission.PermissionKind
import uz.jarvis.domain.permission.PermissionState
import uz.jarvis.domain.permission.PermissionStatus

/**
 * The Permission Center (README §38, master instruction §40).
 *
 * Every capability shows its real state and, when it is missing, exactly what
 * the user has to do about it — in their own language, with no silent
 * assumptions.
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
            text = stringResource(R.string.permission_center_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        statuses.forEach { status ->
            SectionCard(
                title = stringResource(PermissionCopy.name(status.capability)),
                subtitle = stringResource(PermissionCopy.rationale(status.capability)),
            ) {
                StatusRow(
                    label = stringResource(
                        when (status.state) {
                            PermissionState.GRANTED -> R.string.permission_state_granted
                            PermissionState.DENIED -> R.string.permission_state_denied
                            PermissionState.PERMANENTLY_DENIED -> R.string.permission_state_blocked
                            PermissionState.UNSUPPORTED -> R.string.permission_state_unsupported
                        },
                    ),
                    granted = status.isGranted,
                    detail = if (status.isGranted) {
                        null
                    } else {
                        stringResource(PermissionCopy.howToEnable(status.capability))
                    },
                )

                if (!status.isGranted && status.state != PermissionState.UNSUPPORTED) {
                    when (status.requirement.kind) {
                        PermissionKind.RUNTIME ->
                            TextButton(onClick = { onRequest(status) }) {
                                Text(stringResource(R.string.permission_action_allow))
                            }

                        PermissionKind.SPECIAL_ACCESS, PermissionKind.ROLE ->
                            TextButton(onClick = { onOpenSettings(status) }) {
                                Text(stringResource(R.string.permission_action_settings))
                            }

                        PermissionKind.INSTALL_TIME -> Unit
                    }
                }
            }
        }
    }
}
