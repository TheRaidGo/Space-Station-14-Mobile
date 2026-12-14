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
import dev.spacestation14.launcher.di.AppContainer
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

    fun setDisplayBackend(backend: String) {
        viewModelScope.launch { container.settingsStore.setDisplayBackend(backend) }
    }

    fun setGpuAcceleration(enabled: Boolean) {
        viewModelScope.launch { container.settingsStore.setGpuAcceleration(enabled) }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(container: AppContainer) {
    val viewModel: SettingsViewModel = viewModel(factory = factoryOf { SettingsViewModel(container) })
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var hubUrl by remember(state.settings.hubUrl) { mutableStateOf(state.settings.hubUrl) }
    var gameUrl by remember(state.settings.gameUrl) { mutableStateOf(state.settings.gameUrl) }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(title = "Settings")

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            SectionTitle("Server hub")
            Text(
                "Hub API used to fetch the public server list.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = hubUrl,
                onValueChange = { hubUrl = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Hub URL") }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { viewModel.setHubUrl(hubUrl) },
                    enabled = hubUrl.trim() != state.settings.hubUrl && hubUrl.isNotBlank()
                ) {
                    Text("Save")
                }
                TextButton(onClick = { hubUrl = Config.HUB_URL }) {
                    Text("Reset to default")
                }
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()

            SectionTitle("Download platform")
            Text(
                "Preferred runtime identifier when installing game builds. Auto picks the best available build.",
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
                    label = { Text("Auto") }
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

            SectionTitle("Resolution")
            Text(
                "Рендер игры и стрим в этом разрешении. Ниже — быстрее.",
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

            SectionTitle("Game display")
            Text(
                "VNC — стабильно (софт-рендер, стрим пикселей). Wayland — экспериментально (нативный композитор).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("vnc" to "VNC", "wayland" to "Wayland").forEach { (value, label) ->
                    FilterChip(
                        selected = state.settings.displayBackend == value,
                        onClick = { viewModel.setDisplayBackend(value) },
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
                    Text("GPU acceleration (Wayland)", fontWeight = FontWeight.Medium)
                    Text(
                        "Mesa Zink через PanVK-kbase на Mali/Adreno. Сильно повышает FPS. " +
                            "Работает только в режиме Wayland; при сбое — программный рендер.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.settings.gpuAcceleration,
                    onCheckedChange = { viewModel.setGpuAcceleration(it) }
                )
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()

            SectionTitle("Game surface")
            Text(
                "The launcher opens this URL as a playable surface with the touch controls. " +
                    "Use {connect} to insert the selected server's ss14:// address.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = gameUrl,
                onValueChange = { gameUrl = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Game URL") }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { viewModel.setGameUrl(gameUrl) },
                    enabled = gameUrl.trim() != state.settings.gameUrl
                ) {
                    Text("Save")
                }
                TextButton(onClick = { gameUrl = "" }) {
                    Text("Clear")
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Touch controls", fontWeight = FontWeight.Medium)
                    Text(
                        "Show the WASD joystick, look pad and action buttons while playing.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.settings.controlsEnabled,
                    onCheckedChange = { viewModel.setControlsEnabled(it) }
                )
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()

            SectionTitle("Installed engine builds")
            if (state.installed.isEmpty()) {
                Text(
                    "No engine builds installed yet.",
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
                    Text("Удалить файлы клиента")
                }
                OutlinedButton(
                    onClick = { viewModel.clearEngines() },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Удалить движки")
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Файлы клиента — скачанный контент серверов. Движки — скачанные сборки Robust.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()

            SectionTitle("Links")
            SettingsLink("Website", Config.WEBSITE_URL)
            SettingsLink("Discord", Config.DISCORD_URL)
            SettingsLink("Manage account", Config.ACCOUNT_MANAGE_URL)

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()

            SectionTitle("About")
            Text(
                "Native Android launcher for Space Station 14.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Version ${BuildConfig.VERSION_NAME}",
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