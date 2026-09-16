package uz.jarvis.feature.assistant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import uz.jarvis.core.ui.components.JarvisOrb

/**
 * Home / assistant screen (README §37).
 *
 * Voice comes first; typing is the fallback. Everything that is currently
 * blocking JARVIS — a missing permission, a pending confirmation — is shown
 * here rather than hidden in settings.
 */
@Composable
fun AssistantScreen(
    state: AssistantUiState,
    onMicrophoneTapped: () -> Unit,
    onSend: (String) -> Unit,
    onCancel: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenConversation: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var draft by remember { mutableStateOf("") }

    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (state.missingCriticalCapabilities.isNotEmpty()) {
            Text(
                text = "JARVIS needs " +
                    state.missingCriticalCapabilities.joinToString { it.displayName } +
                    " to act on your device.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            TextButton(onClick = onOpenPermissions) { Text("Open the Permission Center") }
            Spacer(Modifier.height(16.dp))
        }

        JarvisOrb(
            listening = state.session.isListening,
            busy = state.session.isBusy,
            level = state.session.inputLevel,
            onClick = onMicrophoneTapped,
        )

        Spacer(Modifier.height(24.dp))

        val headline = state.session.partialTranscript.ifBlank {
            state.session.lastReply ?: "Ask me to open something, read your notifications, or send a message."
        }
        Text(
            text = headline,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )

        state.session.activeTool?.let { tool ->
            Text(
                text = "running $tool…",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }

        state.session.pendingConfirmation?.let { pending ->
            Spacer(Modifier.height(12.dp))
            Text(pending.prompt, style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { onSend("confirm") }) { Text("Confirm") }
                TextButton(onClick = { onSend("cancel") }) { Text("Cancel") }
            }
        }

        state.session.error?.let { error ->
            Spacer(Modifier.height(8.dp))
            Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }

        if (state.session.isBusy) {
            TextButton(onClick = onCancel) { Text("Stop") }
        }

        Spacer(Modifier.height(32.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Type instead") },
                singleLine = true,
            )
            IconButton(
                onClick = {
                    if (draft.isNotBlank()) {
                        onSend(draft)
                        draft = ""
                    }
                },
            ) {
                Icon(Icons.Filled.Send, contentDescription = "Send")
            }
        }

        TextButton(onClick = onOpenConversation) {
            Text("Conversation (${state.messages.size})")
        }
    }
}
