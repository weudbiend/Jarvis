package uz.jarvis.feature.assistant

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import uz.jarvis.domain.assistant.ConversationMessage
import uz.jarvis.domain.assistant.MessageRole

/** The transcript (README §37 screen 2), with a clear-history control (§56). */
@Composable
fun ConversationScreen(
    messages: List<ConversationMessage>,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        if (messages.isEmpty()) {
            Text(
                text = stringResource(R.string.conversation_empty),
                modifier = Modifier.fillMaxWidth().padding(32.dp),
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(messages, key = { it.id }) { message ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(
                        text = when (message.role) {
                            MessageRole.USER -> stringResource(R.string.role_you)
                            MessageRole.ASSISTANT -> stringResource(R.string.role_jarvis)
                            MessageRole.TOOL -> message.toolCall?.name.orEmpty()
                            MessageRole.SYSTEM -> stringResource(R.string.role_system)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(message.content, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        TextButton(
            onClick = onClear,
            modifier = Modifier.align(Alignment.End).padding(16.dp),
        ) {
            Text(stringResource(R.string.conversation_clear))
        }
    }
}
