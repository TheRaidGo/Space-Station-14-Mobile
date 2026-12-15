package dev.spacestation14.launcher.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.Alignment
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
    val accounts: List<StoredAccount> = emptyList(),
    val busy: Boolean = false,
    val error: String? = null,
    val loaded: Boolean = false,
    /** The server asked for a 2FA code: reveal the code field and explain why. */
    val needsTfa: Boolean = false,
    /** The login form is open on top of existing accounts (adding another one). */
    val adding: Boolean = false
)

class AccountViewModel(private val container: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(AccountUiState())
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            container.authStore.state.collect { stored ->
                _state.update {
                    it.copy(account = stored.active, accounts = stored.accounts, loaded = true)
                }
            }
        }
        viewModelScope.launch {
            container.accountRepository.validateAndRefresh()
        }
    }

    fun login(username: String, password: String, tfaCode: String) {
        if (username.isBlank() || password.isBlank()) {
            _state.update { it.copy(error = "Enter both a username and a password.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            try {
                when (val result = container.accountRepository.login(username.trim(), password, tfaCode)) {
                    is AuthResult.Success -> {
                        container.logArchive.append("auth: OK as ${result.account.username}")
                        _state.update { it.copy(busy = false, needsTfa = false, adding = false) }
                    }
                    is AuthResult.Failure -> {
                        // The server sometimes denies with an empty error list; never leave the user
                        // with a blank message, and keep the reason code so it can be reported.
                        val lines = result.errors.map { it.trim() }.filter { it.isNotEmpty() }
                        val base = lines.joinToString("\n").ifBlank { "Login failed." }
                        val text = if (result.code.isBlank() || result.code == "None") base else "$base (${result.code})"
                        container.logArchive.append("auth: failed code=${result.code} errors=${result.errors.joinToString(" | ")}")
                        _state.update {
                            it.copy(
                                busy = false,
                                error = text,
                                needsTfa = it.needsTfa ||
                                    result.code.contains("tfa", ignoreCase = true) ||
                                    lines.any { l -> l.contains("tfa", ignoreCase = true) || l.contains("factor", ignoreCase = true) }
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                container.logArchive.append("auth: exception ${e.javaClass.simpleName}: ${e.message}")
                _state.update {
                    it.copy(busy = false, error = "Login error: ${e.message ?: e.javaClass.simpleName}")
                }
            }
        }
    }

    fun switchTo(userId: String) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            try {
                container.accountRepository.switchTo(userId)
            } catch (e: Exception) {
                _state.update { it.copy(error = "Switch failed: ${e.message ?: e.javaClass.simpleName}") }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun remove(account: StoredAccount) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            try {
                container.accountRepository.removeAccount(account)
            } catch (e: Exception) {
                _state.update { it.copy(error = "Remove failed: ${e.message ?: e.javaClass.simpleName}") }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun logout() {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            try {
                container.accountRepository.logout()
            } catch (e: Exception) {
                _state.update { it.copy(error = "Logout failed: ${e.message ?: e.javaClass.simpleName}") }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun addAccount() {
        _state.update { it.copy(adding = true, error = null, needsTfa = false) }
    }

    fun cancelAdd() {
        _state.update { it.copy(adding = false, error = null, needsTfa = false) }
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
            state.account == null || state.adding -> LoginForm(
                state = state,
                onLogin = viewModel::login,
                onClearError = viewModel::clearError,
                onCancel = if (state.accounts.isNotEmpty()) viewModel::cancelAdd else null
            )
            else -> AccountDetails(
                active = state.account!!,
                accounts = state.accounts,
                busy = state.busy,
                error = state.error,
                onSwitch = viewModel::switchTo,
                onRemove = viewModel::remove,
                onAddAccount = viewModel::addAccount,
                onLogout = viewModel::logout
            )
        }
    }
}

@Composable
private fun LoginForm(
    state: AccountUiState,
    onLogin: (String, String, String) -> Unit,
    onClearError: () -> Unit,
    onCancel: (() -> Unit)?
) {
    val context = LocalContext.current
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var tfaCode by rememberSaveable { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (state.accounts.isNotEmpty()) {
            Text(
                "Add another account. Saved accounts can be switched without entering the password again.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Text(
                "Sign in with your Space Station 14 account. Your launcher token is stored locally on this device.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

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
                imeAction = if (state.needsTfa) ImeAction.Next else ImeAction.Done
            ),
            modifier = Modifier.fillMaxWidth()
        )

        if (state.needsTfa) {
            OutlinedTextField(
                value = tfaCode,
                onValueChange = { tfaCode = it; if (state.error != null) onClearError() },
                label = { Text("2FA code") },
                supportingText = { Text("The 6-digit code from your authenticator app.") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }

        state.error?.let { error ->
            Text(
                text = error,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }

        Button(
            onClick = { onLogin(username, password, tfaCode) },
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (state.busy) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Text("Log in")
            }
        }

        if (onCancel != null) {
            OutlinedButton(
                onClick = onCancel,
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Cancel")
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
private fun AccountDetails(
    active: StoredAccount,
    accounts: List<StoredAccount>,
    busy: Boolean,
    error: String?,
    onSwitch: (String) -> Unit,
    onRemove: (StoredAccount) -> Unit,
    onAddAccount: () -> Unit,
    onLogout: () -> Unit
) {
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
                    active.username,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "User ID: ${active.userId}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "Token expires: ${active.expireTime}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        error?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }

        SectionTitle("Accounts")
        accounts.forEach { account ->
            AccountRow(
                account = account,
                active = account.userId == active.userId,
                busy = busy,
                onSwitch = { onSwitch(account.userId) },
                onRemove = { onRemove(account) }
            )
        }

        OutlinedButton(
            onClick = onAddAccount,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Add account")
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
        Text(
            "Log out removes the current account from this device.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun AccountRow(
    account: StoredAccount,
    active: Boolean,
    busy: Boolean,
    onSwitch: () -> Unit,
    onRemove: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (active) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surface
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    account.username,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    if (active) "Active · ${account.userId}" else account.userId,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (active) {
                Text(
                    "In use",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            } else {
                TextButton(onClick = onSwitch, enabled = !busy) {
                    Text("Switch")
                }
                TextButton(onClick = onRemove, enabled = !busy) {
                    Text("Remove")
                }
            }
        }
    }
}
