package dev.spacestation14.launcher.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.spacestation14.launcher.BuildConfig
import dev.spacestation14.launcher.Config
import dev.spacestation14.launcher.data.local.AppSettings
import dev.spacestation14.launcher.data.local.KeyboardSettings
import dev.spacestation14.launcher.di.AppContainer
import dev.spacestation14.launcher.i18n.Key
import dev.spacestation14.launcher.i18n.LocalStrings
import dev.spacestation14.launcher.ui.components.ScreenHeader
import dev.spacestation14.launcher.ui.components.SectionTitle
import dev.spacestation14.launcher.ui.components.Ss14ConfirmDialog
import dev.spacestation14.launcher.ui.factoryOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val installed: List<String> = emptyList()
)

class SettingsViewModel(private val container: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(SettingsUiState())
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            container.settingsStore.settings.collect { settings ->
                // Engine build listing walks the filesystem; keep it off the main thread.
                val installed = withContext(Dispatchers.IO) { container.engineManager.installedBuilds() }
                _state.update {
                    it.copy(settings = settings, installed = installed)
                }
            }
        }
    }

    fun setHubUrl(url: String) {
        viewModelScope.launch { container.settingsStore.setHubUrl(url) }
    }

    fun setContentCredentials(user: String, password: String) {
        viewModelScope.launch { container.settingsStore.setContentCredentials(user, password) }
    }

    fun setPlatform(platform: String?) {
        viewModelScope.launch { container.settingsStore.setPlatform(platform) }
    }

    fun setGameUrl(url: String) {
        viewModelScope.launch { container.settingsStore.setGameUrl(url) }
    }

    fun setControlsEnabled(enabled: Boolean) {
        viewModelScope.launch { container.settingsStore.setControlsEnabled(enabled) }
    }

    fun setRussianKeyboard(enabled: Boolean) {
        viewModelScope.launch { container.settingsStore.setRussianKeyboard(enabled) }
    }

    fun setPerformanceMode(enabled: Boolean) {
        viewModelScope.launch { container.settingsStore.setPerformanceMode(enabled) }
    }

    fun setGameAudio(enabled: Boolean) {
        viewModelScope.launch { container.settingsStore.setGameAudio(enabled) }
    }

    fun setFpsCounter(enabled: Boolean) {
        viewModelScope.launch { container.settingsStore.setFpsCounter(enabled) }
    }

    fun setShowWelcome(enabled: Boolean) {
        viewModelScope.launch { container.settingsStore.setShowWelcome(enabled) }
    }

    fun setKeyboardSettings(value: KeyboardSettings) {
        viewModelScope.launch { container.settingsStore.setKeyboardSettings(value) }
    }

    fun clearAll() {
        viewModelScope.launch {
            container.linuxEnvironment.clearContent()
            container.engineManager.clearAll()
            _state.update { it.copy(installed = container.engineManager.installedBuilds()) }
        }
    }

    fun clearClientFiles() {
        viewModelScope.launch { container.linuxEnvironment.clearContent() }
    }

    fun clearEngines() {
        viewModelScope.launch {
            container.engineManager.clearAll()
            _state.update { it.copy(installed = container.engineManager.installedBuilds()) }
        }
    }

    fun deleteBuild(build: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { container.engineManager.deleteBuild(build) }
            val installed = withContext(Dispatchers.IO) { container.engineManager.installedBuilds() }
            _state.update { it.copy(installed = installed) }
        }
    }

    fun setResolution(resolution: String) {
        viewModelScope.launch { container.settingsStore.setResolution(resolution) }
    }

    fun setGpuAcceleration(enabled: Boolean) {
        viewModelScope.launch { container.settingsStore.setGpuAcceleration(enabled) }
    }

    fun setGpuComposition(enabled: Boolean) {
        viewModelScope.launch { container.settingsStore.setGpuComposition(enabled) }
    }

    fun setRmbMode(mode: String) {
        viewModelScope.launch { container.settingsStore.setRmbMode(mode) }
    }

    fun setRmbInterval(ms: Int) {
        viewModelScope.launch { container.settingsStore.setRmbInterval(ms) }
    }

    fun setScrollEmulation(enabled: Boolean) {
        viewModelScope.launch { container.settingsStore.setScrollEmulation(enabled) }
    }

    fun setHandButton(enabled: Boolean) {
        viewModelScope.launch { container.settingsStore.setHandButton(enabled) }
    }

    fun resetDefaults() {
        viewModelScope.launch { container.settingsStore.resetToDefaults() }
    }

    fun setLanguage(language: String) {
        viewModelScope.launch { container.settingsStore.setLanguage(language) }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(container: AppContainer) {
    val viewModel: SettingsViewModel = viewModel(factory = factoryOf { SettingsViewModel(container) })
    val s = LocalStrings.current
    val state by viewModel.state.collectAsStateWithLifecycle()

    var hubUrl by remember(state.settings.hubUrl) { mutableStateOf(state.settings.hubUrl) }
    var contentUser by remember(state.settings.contentUser) { mutableStateOf(state.settings.contentUser) }
    var contentPass by remember(state.settings.contentPass) { mutableStateOf(state.settings.contentPass) }
    var contentSaved by remember { mutableStateOf(false) }
    var gameUrl by remember(state.settings.gameUrl) { mutableStateOf(state.settings.gameUrl) }
    var logsOpen by remember { mutableStateOf(false) }
    // 1 = delete client content, 2 = delete engine builds; both ask before wiping anything.
    var pendingClear by remember { mutableStateOf(0) }
    var pendingDeleteBuild by remember { mutableStateOf<String?>(null) }

    pendingDeleteBuild?.let { build ->
        Ss14ConfirmDialog(
            title = s[Key.SETTINGS_DELETE_BUILD],
            message = s[Key.SETTINGS_DELETE_BUILD_CONFIRM].format(build),
            confirmText = s[Key.SETTINGS_DELETE_BUILD],
            onConfirm = {
                viewModel.deleteBuild(build)
                pendingDeleteBuild = null
            },
            onDismiss = { pendingDeleteBuild = null }
        )
    }

    if (pendingClear != 0) {
        Ss14ConfirmDialog(
            title = if (pendingClear == 1) s[Key.SETTINGS_CLEAR_CLIENT] else s[Key.SETTINGS_CLEAR_ENGINES],
            message = if (pendingClear == 1) {
                s[Key.SETTINGS_CLEAR_CLIENT_CONFIRM]
            } else {
                s[Key.SETTINGS_CLEAR_ENGINES_CONFIRM]
            },
            confirmText = s[Key.CLEAR],
            onConfirm = {
                if (pendingClear == 1) viewModel.clearClientFiles() else viewModel.clearEngines()
                pendingClear = 0
            },
            onDismiss = { pendingClear = 0 }
        )
    }

    if (logsOpen) {
        LogArchiveDialog(container.logArchive) { logsOpen = false }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(title = s[Key.SETTINGS_TITLE])

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            SectionTitle(s[Key.SETTINGS_LANGUAGE])
            Text(
                s[Key.SETTINGS_LANGUAGE_SYSTEM_DESC],
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "system" to s[Key.SETTINGS_LANGUAGE_SYSTEM],
                    "en" to "English",
                    "ru" to "Русский"
                ).forEach { (value, label) ->
                    FilterChip(
                        selected = state.settings.language == value,
                        onClick = { viewModel.setLanguage(value) },
                        label = { Text(label) }
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(s[Key.SETTINGS_WELCOME], fontWeight = FontWeight.Medium)
                    Text(
                        s[Key.SETTINGS_WELCOME_DESC],
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.settings.showWelcome,
                    onCheckedChange = { viewModel.setShowWelcome(it) }
                )
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()

            SectionTitle(s[Key.SETTINGS_SERVER_HUB])
            Text(
                s[Key.SETTINGS_SERVER_HUB_DESC],
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = hubUrl,
                onValueChange = { hubUrl = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(s[Key.SETTINGS_HUB_URL]) }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { viewModel.setHubUrl(hubUrl) },
                    enabled = hubUrl.trim() != state.settings.hubUrl && hubUrl.isNotBlank()
                ) {
                    Text(s[Key.SAVE])
                }
                TextButton(onClick = { hubUrl = Config.HUB_URL }) {
                    Text(s[Key.RESET_DEFAULT])
                }
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()

            SectionTitle(s[Key.SETTINGS_CONTENT_AUTH])
            Text(
                s[Key.SETTINGS_CONTENT_AUTH_DESC],
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = contentUser,
                onValueChange = { contentUser = it; contentSaved = false },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(s[Key.SETTINGS_CONTENT_USER]) }
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = contentPass,
                onValueChange = { contentPass = it; contentSaved = false },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(s[Key.SETTINGS_CONTENT_PASS]) }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = {
                        viewModel.setContentCredentials(contentUser, contentPass)
                        contentSaved = true
                    },
                    enabled = contentUser.trim() != state.settings.contentUser ||
                        contentPass != state.settings.contentPass
                ) {
                    Text(s[Key.SAVE])
                }
                if (contentSaved) {
                    Text(
                        s[Key.SETTINGS_CONTENT_SAVED],
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()

            SectionTitle(s[Key.SETTINGS_RESOLUTION])
            Text(
                s[Key.SETTINGS_RESOLUTION_DESC],
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("1280x720", "960x540", "854x480", "640x360", "native").forEach { res ->
                    FilterChip(
                        selected = state.settings.resolution == res,
                        onClick = { viewModel.setResolution(res) },
                        label = {
                            Text(
                                if (res == "native") s[Key.SETTINGS_RESOLUTION_NATIVE] else res
                            )
                        }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()

            SectionTitle(s[Key.SETTINGS_GPU_TITLE])
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(s[Key.SETTINGS_GPU_TITLE], fontWeight = FontWeight.Medium)
                    Text(
                        s[Key.SETTINGS_GPU_DESC],
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.settings.gpuAcceleration,
                    onCheckedChange = { viewModel.setGpuAcceleration(it) }
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(s[Key.SETTINGS_GPU_COMP_TITLE], fontWeight = FontWeight.Medium)
                    Text(
                        s[Key.SETTINGS_GPU_COMP_DESC],
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.settings.gpuComposition,
                    onCheckedChange = { viewModel.setGpuComposition(it) }
                )
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()

            SectionTitle(s[Key.SETTINGS_GAME_SURFACE])
            Text(
                s[Key.SETTINGS_GAME_SURFACE_DESC],
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = gameUrl,
                onValueChange = { gameUrl = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(s[Key.SETTINGS_GAME_URL]) }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { viewModel.setGameUrl(gameUrl) },
                    enabled = gameUrl.trim() != state.settings.gameUrl
                ) {
                    Text(s[Key.SAVE])
                }
                TextButton(onClick = { gameUrl = "" }) {
                    Text(s[Key.CLEAR])
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(s[Key.SETTINGS_PERF_TITLE], fontWeight = FontWeight.Medium)
                    Text(
                        s[Key.SETTINGS_PERF_DESC],
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.settings.performanceMode,
                    onCheckedChange = { viewModel.setPerformanceMode(it) }
                )
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(s[Key.SETTINGS_GAME_AUDIO], fontWeight = FontWeight.Medium)
                    Text(
                        s[Key.SETTINGS_GAME_AUDIO_DESC],
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.settings.gameAudio,
                    onCheckedChange = { viewModel.setGameAudio(it) }
                )
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(s[Key.SETTINGS_FPS_COUNTER], fontWeight = FontWeight.Medium)
                    Text(
                        s[Key.SETTINGS_FPS_COUNTER_DESC],
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.settings.fpsCounter,
                    onCheckedChange = { viewModel.setFpsCounter(it) }
                )
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()

            SectionTitle(s[Key.SETTINGS_DEFAULTS])
            Text(
                s[Key.SETTINGS_DEFAULTS_DESC],
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = { viewModel.resetDefaults() }) {
                Text(s[Key.SETTINGS_DEFAULTS_BUTTON])
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()

            SectionTitle(s[Key.SETTINGS_LOGS])
            Text(
                s[Key.SETTINGS_LOGS_DESC],
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = { logsOpen = true }) {
                Text(s[Key.SETTINGS_LOGS_OPEN])
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()

            SectionTitle(s[Key.SETTINGS_INSTALLED_BUILDS])
            if (state.installed.isEmpty()) {
                Text(
                    s[Key.SETTINGS_NO_BUILDS],
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                state.installed.forEach { build ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        Text(
                            build,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(onClick = { pendingDeleteBuild = build }) {
                            Text(s[Key.SETTINGS_DELETE_BUILD])
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { pendingClear = 1 },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(s[Key.SETTINGS_CLEAR_CLIENT])
                }
                OutlinedButton(
                    onClick = { pendingClear = 2 },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(s[Key.SETTINGS_CLEAR_ENGINES])
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                s[Key.SETTINGS_CLEAR_HINT],
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()

            SectionTitle(s[Key.SETTINGS_ABOUT])
            Text(
                s[Key.SETTINGS_ABOUT_DESC],
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(4.dp))
            Text(
                s[Key.SETTINGS_VERSION].format(BuildConfig.DISPLAY_VERSION_NAME),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                SettingsLightLine()
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
