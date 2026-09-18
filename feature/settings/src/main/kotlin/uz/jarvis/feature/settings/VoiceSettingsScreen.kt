package uz.jarvis.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import uz.jarvis.core.ui.components.SectionCard
import uz.jarvis.core.ui.components.ToggleRow
import uz.jarvis.domain.settings.AssistantLanguage
import uz.jarvis.domain.settings.AssistantSettings
import uz.jarvis.domain.settings.ConfirmationLevel
import uz.jarvis.domain.settings.Verbosity

/** Voice, language and autonomy settings (README §11, §22, §23, §27). */
@Composable
fun VoiceSettingsScreen(
    settings: AssistantSettings,
    availableVoices: List<String>,
    onUpdate: ((AssistantSettings) -> AssistantSettings) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {

        SectionCard(
            title = stringResource(R.string.voice_wake_word_title),
            subtitle = stringResource(R.string.voice_wake_word_subtitle),
        ) {
            // What the field shows is local, and deliberately not read back from
            // the saved settings.
            //
            // It used to take `settings.voice.wakeWord` as its value and write
            // every keystroke through onUpdate. That write goes to disk and
            // comes back asynchronously, so between the keystroke and the
            // storage answering, the field still held the previous text — and
            // the next recomposition put it back. Deleting one character took
            // four or five presses of backspace, because most of them were
            // undone before they landed.
            //
            // Typing is now instant because nothing is waiting on storage to
            // agree; the saved value follows along behind and never argues with
            // the keyboard.
            var wakeWord by rememberSaveable { mutableStateOf(settings.voice.wakeWord) }
            OutlinedTextField(
                value = wakeWord,
                onValueChange = { typed ->
                    wakeWord = typed
                    onUpdate { current ->
                        current.copy(voice = current.voice.copy(wakeWord = typed.trim().lowercase()))
                    }
                },
                label = { Text(stringResource(R.string.voice_wake_word_label)) },
                singleLine = true,
                modifier = Modifier.padding(top = 8.dp),
            )
            ToggleRow(
                label = stringResource(R.string.voice_wake_word_toggle),
                checked = settings.voice.wakeWordEnabled,
                description = stringResource(R.string.voice_wake_word_toggle_detail),
                onCheckedChange = { enabled ->
                    onUpdate { current -> current.copy(voice = current.voice.copy(wakeWordEnabled = enabled)) }
                },
            )
        }

        SectionCard(title = stringResource(R.string.voice_speech_title)) {
            Text(
                text = stringResource(R.string.voice_speed, "%.1f".format(settings.voice.speechRate)),
                style = MaterialTheme.typography.bodyMedium,
            )
            Slider(
                value = settings.voice.speechRate,
                onValueChange = { rate ->
                    onUpdate { current -> current.copy(voice = current.voice.copy(speechRate = rate)) }
                },
                valueRange = 0.5f..2.0f,
            )
            Text(
                text = stringResource(R.string.voice_pitch, "%.1f".format(settings.voice.pitch)),
                style = MaterialTheme.typography.bodyMedium,
            )
            Slider(
                value = settings.voice.pitch,
                onValueChange = { pitch ->
                    onUpdate { current -> current.copy(voice = current.voice.copy(pitch = pitch)) }
                },
                valueRange = 0.5f..2.0f,
            )
            ToggleRow(
                label = stringResource(R.string.voice_interrupt),
                checked = settings.voice.interruptOnUserSpeech,
                onCheckedChange = { enabled ->
                    onUpdate { current ->
                        current.copy(voice = current.voice.copy(interruptOnUserSpeech = enabled))
                    }
                },
            )
            VoicePicker(settings, availableVoices, onUpdate)
        }

        SectionCard(title = stringResource(R.string.voice_language_title)) {
            AssistantLanguage.entries.forEach { language ->
                TextButton(onClick = { onUpdate { current -> current.copy(language = language) } }) {
                    Text(
                        text = if (settings.language == language) "● ${language.displayName}" else language.displayName,
                    )
                }
            }
        }

        SectionCard(
            title = stringResource(R.string.voice_autonomy_title),
            subtitle = stringResource(R.string.voice_autonomy_subtitle),
        ) {
            ConfirmationLevel.entries.forEach { level ->
                TextButton(onClick = { onUpdate { current -> current.copy(confirmationLevel = level) } }) {
                    Text(
                        text = (if (settings.confirmationLevel == level) "● " else "") + stringResource(
                            when (level) {
                                ConfirmationLevel.CRITICAL_ONLY -> R.string.voice_confirm_critical
                                ConfirmationLevel.ELEVATED_AND_ABOVE -> R.string.voice_confirm_elevated
                                ConfirmationLevel.EVERYTHING -> R.string.voice_confirm_everything
                            },
                        ),
                    )
                }
            }
            ToggleRow(
                label = stringResource(R.string.voice_autonomous_toggle),
                checked = settings.autonomousMode,
                description = stringResource(R.string.voice_autonomous_detail),
                onCheckedChange = { enabled -> onUpdate { current -> current.copy(autonomousMode = enabled) } },
            )
        }

        SectionCard(title = stringResource(R.string.voice_answers_title)) {
            Verbosity.entries.forEach { verbosity ->
                TextButton(onClick = { onUpdate { current -> current.copy(verbosity = verbosity) } }) {
                    Text(
                        (if (settings.verbosity == verbosity) "● " else "") + stringResource(
                            when (verbosity) {
                                Verbosity.BRIEF -> R.string.verbosity_brief
                                Verbosity.NORMAL -> R.string.verbosity_normal
                                Verbosity.DETAILED -> R.string.verbosity_detailed
                            },
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun VoicePicker(
    settings: AssistantSettings,
    availableVoices: List<String>,
    onUpdate: ((AssistantSettings) -> AssistantSettings) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    TextButton(onClick = { expanded = true }) {
        Text(settings.voice.voiceName ?: stringResource(R.string.voice_default_voice))
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.voice_system_default)) },
            onClick = {
                onUpdate { current -> current.copy(voice = current.voice.copy(voiceName = null)) }
                expanded = false
            },
        )
        availableVoices.forEach { voice ->
            DropdownMenuItem(
                text = { Text(voice) },
                onClick = {
                    onUpdate { current -> current.copy(voice = current.voice.copy(voiceName = voice)) }
                    expanded = false
                },
            )
        }
    }
}
