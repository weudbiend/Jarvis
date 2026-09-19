package uz.jarvis.feature.assistant

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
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
    onConfirm: () -> Unit,
    onDecline: () -> Unit,
    onCancel: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenConversation: () -> Unit,
    onOpenAccount: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var draft by remember { mutableStateOf("") }

    /*
     * The screen scrolls, and everything on it is as wide as the screen.
     *
     * It was a centred column with no scroller, so a long answer, a warning and
     * the text field together ran off both ends of the phone: the reply lost its
     * last lines and the banner ran into the edge. Centre is where it starts,
     * not a promise that the contents will fit.
     */
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        /*
         * First, because nothing else on this screen matters without it.
         *
         * A phone with no session fails every request before it leaves the
         * device — the trace says "gateway: NotSignedIn" and the user, who
         * hears silence after being answered by name, reports that the voice
         * recognition is broken. It is not: the sentence was heard, it just had
         * nowhere to go.
         */
        if (!state.signedIn) {
            Notice(
                text = stringResource(R.string.assistant_signed_out),
                action = stringResource(R.string.assistant_open_account),
                onAction = onOpenAccount,
            )
            Spacer(Modifier.height(16.dp))
        }

        /*
         * The third sentence, for the state neither of the other two covers:
         * switched on, running, and blind. A phone spent a whole request
         * opening Telegram over and over because every read of the screen came
         * back empty, and nothing anywhere said so.
         */
        if (state.screenBlind) {
            Notice(
                text = stringResource(R.string.assistant_screen_blind),
                action = stringResource(R.string.assistant_open_permission_center),
                onAction = onOpenPermissions,
            )
            Spacer(Modifier.height(16.dp))
        }

        // Two different sentences, because they have two different remedies.
        // "Grant this" is wrong when the switch is already on and Android has
        // simply stopped the service, which several phones do after an app
        // update — and being told to grant what is already granted is how an
        // evening goes into a settings screen that keeps saying yes.
        if (state.stoppedCapabilities.isNotEmpty()) {
            Notice(
                text = stringResource(
                    R.string.assistant_stopped_capabilities,
                    state.stoppedCapabilities.joinToString { it.displayName },
                ),
                action = stringResource(R.string.assistant_open_permission_center),
                onAction = onOpenPermissions,
            )
            Spacer(Modifier.height(16.dp))
        }

        val absent = state.missingCriticalCapabilities - state.stoppedCapabilities.toSet()
        if (absent.isNotEmpty()) {
            Notice(
                text = stringResource(
                    R.string.assistant_missing_capabilities,
                    absent.joinToString { it.displayName },
                ),
                action = stringResource(R.string.assistant_open_permission_center),
                onAction = onOpenPermissions,
            )
            Spacer(Modifier.height(16.dp))
        }

        JarvisOrb(
            listening = state.session.isListening,
            busy = state.session.isBusy,
            level = state.session.inputLevel,
            onClick = onMicrophoneTapped,
        )

        Spacer(Modifier.height(24.dp))

        val idleHint = stringResource(R.string.assistant_idle_hint)
        val headline = state.session.partialTranscript.ifBlank {
            state.session.lastReply ?: idleHint
        }
        Text(
            text = headline,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )

        state.session.activeTool?.let { tool ->
            Text(
                text = stringResource(R.string.assistant_running_tool, tool),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }

        state.session.pendingConfirmation?.let { pending ->
            Spacer(Modifier.height(12.dp))
            // The prompt itself was rendered in the user's language by the
            // voice session; the buttons come from resources.
            Text(
                text = state.session.lastReply.orEmpty(),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onConfirm) {
                    Text(stringResource(R.string.assistant_confirm))
                }
                TextButton(onClick = onDecline) {
                    Text(stringResource(R.string.assistant_cancel))
                }
            }
        }

        state.session.error?.let { error ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = error,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (state.session.isBusy) {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.assistant_stop)) }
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
                placeholder = { Text(stringResource(R.string.assistant_type_instead)) },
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
                Icon(Icons.Filled.Send, contentDescription = stringResource(R.string.assistant_send))
            }
        }

        TextButton(onClick = onOpenConversation) {
            Text(stringResource(R.string.assistant_open_conversation, state.messages.size))
        }
    }
}

/**
 * Something the user has to read, boxed so it cannot be mistaken for the answer.
 *
 * These messages are two and three lines long — "the switch is on but Android
 * stopped the service" is not a label — and as loose red text in a centred
 * column they ran to both edges of the screen and into whatever came next.
 */
@Composable
private fun Notice(text: String, action: String, onAction: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                textAlign = TextAlign.Center,
            )
            TextButton(onClick = onAction) { Text(action) }
        }
    }
}
