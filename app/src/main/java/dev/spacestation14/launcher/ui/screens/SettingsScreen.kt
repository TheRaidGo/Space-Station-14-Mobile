package dev.spacestation14.launcher.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import dev.spacestation14.launcher.ui.components.KeyboardSettingsPanel
import dev.spacestation14.launcher.ui.components.ScreenHeader
import dev.spacestation14.launcher.ui.components.SectionTitle
import dev.spacestation14.launcher.ui.factoryOf
import dev.spacestation14.launcher.ui.openUrl
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
                _state.update {
                    it.copy(
                        settings = settings,
                        installed = container.engineManager.installedBuilds()
                    )
                }
            }
        }
    }

    fun setHubUrl(url: String) {
        viewModelScope.launch { container.settingsStore.setHubUrl(url) }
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

    fun setResolution(resolution: String) {
        viewModelScope.launch { container.settingsStore.setResolution(resolution) }
    }

    fun setGpuAcceleration(enabled: Boolean) {
        viewModelScope.launch { container.settingsStore.setGpuAcceleration(enabled) }
    }

    fun setGpuComposition(enabled: Boolean) {
        viewModelScope.launch { container.settingsStore.setGpuComposition(enabled) }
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
    val keyboard by container.settingsStore.keyboardSettings
        .collectAsStateWithLifecycle(initialValue = KeyboardSettings())
    val context = LocalContext.current

    var hubUrl by remember(state.settings.hubUrl) { mutableStateOf(state.settings.hubUrl) }
    var gameUrl by remember(state.settings.gameUrl) { mutableStateOf(state.settings.gameUrl) }
    var logsOpen by remember { mutableStateOf(false) }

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

            SectionTitle(s[Key.SETTINGS_DOWNLOAD_PLATFORM])
            Text(
                s[Key.SETTINGS_DOWNLOAD_PLATFORM_DESC],
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = state.settings.platform == null,
                    onClick = { viewModel.setPlatform(null) },
                    label = { Text(s[Key.SETTINGS_AUTO]) }
                )
                Config.preferredPlatforms.forEach { platform ->
                    FilterChip(
                        selected = state.settings.platform == platform,
                        onClick = { viewModel.setPlatform(platform) },
                        label = { Text(platform) }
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
                listOf("1280x720", "960x540", "854x480", "640x360").forEach { res ->
                    FilterChip(
                        selected = state.settings.resolution == res,
                        onClick = { viewModel.setResolution(res) },
                        label = { Text(res) }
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
                    Text(s[Key.SETTINGS_TOUCH_TITLE], fontWeight = FontWeight.Medium)
                    Text(
                        s[Key.SETTINGS_TOUCH_DESC],
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.settings.controlsEnabled,
                    onCheckedChange = { viewModel.setControlsEnabled(it) }
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(s[Key.SETTINGS_RUSSIAN_KEYBOARD], fontWeight = FontWeight.Medium)
                    Text(
                        s[Key.SETTINGS_RUSSIAN_KEYBOARD_DESC],
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.settings.russianKeyboard,
                    onCheckedChange = { viewModel.setRussianKeyboard(it) }
                )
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

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()

            KeyboardSettingsPanel(
                settings = keyboard,
                onChange = { viewModel.setKeyboardSettings(it) }
            )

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
                    Text(
                        build,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { viewModel.clearClientFiles() },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(s[Key.SETTINGS_CLEAR_CLIENT])
                }
                OutlinedButton(
                    onClick = { viewModel.clearEngines() },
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

            SectionTitle(s[Key.SETTINGS_LINKS])
            SettingsLink(s[Key.SETTINGS_WEBSITE], Config.WEBSITE_URL)
            SettingsLink("Discord", Config.DISCORD_URL)
            SettingsLink(s[Key.SETTINGS_MANAGE_ACCOUNT], Config.ACCOUNT_MANAGE_URL)

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()

            SectionTitle(s[Key.SETTINGS_ABOUT])
            Text(
                s[Key.SETTINGS_ABOUT_DESC],
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(4.dp))
            Text(
                s[Key.SETTINGS_VERSION].format(BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsLink(title: String, url: String) {
    val context = LocalContext.current
    Card(
        onClick = { openUrl(context, url) },
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Medium)
                Text(
                    url,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            Icon(
                Icons.Outlined.OpenInNew,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}