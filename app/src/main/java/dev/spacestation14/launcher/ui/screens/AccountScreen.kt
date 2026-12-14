package dev.spacestation14.launcher.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Logout
import androidx.compose.material.icons.outlined.ManageAccounts
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.spacestation14.launcher.Config
import dev.spacestation14.launcher.data.model.AuthResult
import dev.spacestation14.launcher.data.model.StoredAccount
import dev.spacestation14.launcher.di.AppContainer
import dev.spacestation14.launcher.ui.components.LoadingState
import dev.spacestation14.launcher.ui.components.ScreenHeader
import dev.spacestation14.launcher.ui.components.SectionTitle
import dev.spacestation14.launcher.ui.factoryOf
import dev.spacestation14.launcher.ui.openUrl
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AccountUiState(
    val account: StoredAccount? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val loaded: Boolean = false
)

class AccountViewModel(private val container: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(AccountUiState())
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            container.accountRepository.account.collect { account ->
                _state.update { it.copy(account = account, loaded = true) }
            }
        }
        viewModelScope.launch {
            container.accountRepository.validateAndRefresh()
        }
    }

    fun login(username: String, password: String) {
        if (username.isBlank() || password.isBlank()) {
            _state.update { it.copy(error = "Enter both a username and a password.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            when (val result = container.accountRepository.login(username.trim(), password)) {
                is AuthResult.Success -> _state.update { it.copy(busy = false) }
                is AuthResult.Failure -> _state.update {
                    it.copy(busy = false, error = result.errors.joinToString("\n"))
                }
            }
        }
    }

    fun logout() {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            container.accountRepository.logout()
            _state.update { it.copy(busy = false) }
        }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }
}

@Composable
fun AccountScreen(container: AppContainer) {
    val viewModel: AccountViewModel = viewModel(factory = factoryOf { AccountViewModel(container) })
    val state by viewModel.state.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(title = "Account", subtitle = "Space Station 14 central account")

        when {
            !state.loaded -> LoadingState("Checking account…")
            state.account == null -> LoginForm(
                state = state,
                onLogin = viewModel::login,
                onClearError = viewModel::clearError
            )
            else -> AccountDetails(
                account = state.account!!,
                busy = state.busy,
                onLogout = viewModel::logout
            )
        }
    }
}

@Composable
private fun LoginForm(
    state: AccountUiState,
    onLogin: (String, String) -> Unit,
    onClearError: () -> Unit
) {
    val context = LocalContext.current
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "Sign in with your Space Station 14 account. Your launcher token is stored locally on this device.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        OutlinedTextField(
            value = username,
            onValueChange = { username = it; if (state.error != null) onClearError() },
            label = { Text("Username") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = password,
            onValueChange = { password = it; if (state.error != null) onClearError() },
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done
            ),
            modifier = Modifier.fillMaxWidth()
        )

        state.error?.let { error ->
            Text(
                text = error,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }

        Button(
            onClick = { onLogin(username, password) },
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (state.busy) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Text("Log in")
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { openUrl(context, Config.REGISTER_URL) }) {
                Text("Create account")
            }
            TextButton(onClick = { openUrl(context, Config.FORGOT_PASSWORD_URL) }) {
                Text("Forgot password")
            }
        }
    }
}

@Composable
private fun AccountDetails(account: StoredAccount, busy: Boolean, onLogout: () -> Unit) {
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SectionTitle("Signed in")
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    account.username,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "User ID: ${account.userId}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "Token expires: ${account.expireTime}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        OutlinedButton(
            onClick = { openUrl(context, Config.ACCOUNT_MANAGE_URL) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Outlined.ManageAccounts, contentDescription = null)
            Spacer(Modifier.size(8.dp))
            Text("Manage account")
        }

        Button(
            onClick = onLogout,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Outlined.Logout, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text("Log out")
            }
        }
    }
}