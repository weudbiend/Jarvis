package uz.jarvis.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import uz.jarvis.core.ui.components.SectionCard
import uz.jarvis.domain.usage.AccountStatus

/** Account and session (README §37 screen 8). */
@Composable
fun AccountScreen(
    signedIn: Boolean,
    account: AccountStatus?,
    error: String?,
    busy: Boolean,
    onLogin: (String, String) -> Unit,
    onRegister: (String, String) -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    Column(modifier.fillMaxSize().padding(vertical = 12.dp)) {
        if (signedIn) {
            SectionCard(title = account?.email ?: stringResource(R.string.account_signed_in)) {
                Text(stringResource(R.string.account_plan, account?.plan ?: "beta"))
                if (account?.beta == true) Text(stringResource(R.string.account_beta))
                TextButton(onClick = onLogout) { Text(stringResource(R.string.account_sign_out)) }
            }
        } else {
            SectionCard(
                title = stringResource(R.string.account_sign_in),
                subtitle = stringResource(R.string.account_sign_in_subtitle),
            ) {
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text(stringResource(R.string.account_email)) },
                    singleLine = true,
                    modifier = Modifier.padding(top = 8.dp),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(R.string.account_password)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.padding(top = 8.dp),
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                }
                Button(
                    onClick = { onLogin(email.trim(), password) },
                    enabled = !busy && email.isNotBlank() && password.isNotBlank(),
                    modifier = Modifier.padding(top = 12.dp),
                ) {
                    Text(stringResource(R.string.account_sign_in))
                }
                TextButton(
                    onClick = { onRegister(email.trim(), password) },
                    enabled = !busy && email.isNotBlank() && password.length >= 8,
                ) {
                    Text(stringResource(R.string.account_create))
                }
            }
        }
    }
}
