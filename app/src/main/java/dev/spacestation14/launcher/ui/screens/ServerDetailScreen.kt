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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.spacestation14.launcher.data.local.AppSettings
import dev.spacestation14.launcher.data.model.ServerAuth
import dev.spacestation14.launcher.data.model.mergeFavoriteMetadata
import dev.spacestation14.launcher.data.model.ServerInfo
import dev.spacestation14.launcher.data.model.displayName
import dev.spacestation14.launcher.di.AppContainer
import dev.spacestation14.launcher.i18n.I18n
import dev.spacestation14.launcher.i18n.Key
import dev.spacestation14.launcher.i18n.LocalStrings
import dev.spacestation14.launcher.i18n.Strings
import dev.spacestation14.launcher.ui.components.LoadingState
import dev.spacestation14.launcher.ui.components.MessageState
import dev.spacestation14.launcher.ui.components.PlayerBadge
import dev.spacestation14.launcher.ui.components.ScreenHeader
import dev.spacestation14.launcher.ui.components.SectionTitle
import dev.spacestation14.launcher.ui.components.TagChip
import dev.spacestation14.launcher.ui.components.roundLabel
import dev.spacestation14.launcher.ui.connectToServer
import dev.spacestation14.launcher.ui.factoryOf
import dev.spacestation14.launcher.ui.openUrl
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ServerDetailViewModel(
    private val container: AppContainer,
    val address: String
) : ViewModel() {

    sealed interface InstallState {
        data object Idle : InstallState
        data object Resolving : InstallState
        data class Downloading(val downloaded: Long, val total: Long) : InstallState
        data class Done(val version: String, val platform: String) : InstallState
        data class Failed(val message: String) : InstallState
    }

    data class UiState(
        val loading: Boolean = true,
        val error: String? = null,
        val info: ServerInfo? = null,
        val install: InstallState = InstallState.Idle
    )

    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            val hubUrl = container.settingsStore.current().hubUrl
            val result = runCatching { container.serverRepository.serverInfo(hubUrl, address) }
            _state.update {
                it.copy(
                    loading = false,
                    info = result.getOrNull(),
                    error = result.exceptionOrNull()?.message
                )
            }
        }
    }

    fun installEngine() {
        val engineVersion = _state.value.info?.build?.engineVersion ?: return
        viewModelScope.launch {
            _state.update { it.copy(install = InstallState.Resolving) }
            try {
                val platform = container.settingsStore.current().platform
                val build = container.engineManager.resolve(engineVersion, platform)
                if (build == null) {
                    _state.update {
                        it.copy(
                            install = InstallState.Failed(
                                I18n.current[Key.SERVER_DETAIL_NO_BUILD].format(engineVersion)
                            )
                        )
                    }
                    return@launch
                }

                _state.update { it.copy(install = InstallState.Downloading(0, -1)) }
                container.engineManager.install(build) { downloaded, total ->
                    _state.update {
                        it.copy(install = InstallState.Downloading(downloaded, total))
                    }
                }
                _state.update {
                    it.copy(install = InstallState.Done(build.version, build.platform))
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        install = InstallState.Failed(
                            e.message ?: I18n.current[Key.SERVER_DETAIL_INSTALL_FAILED]
                        )
                    )
                }
            }
        }
    }
}

@Composable
fun ServerDetailScreen(
    container: AppContainer,
    address: String,
    onBack: () -> Unit,
    onPlayInLauncher: (String, String?) -> Unit
) {
    val viewModel: ServerDetailViewModel = viewModel(
        key = address,
        factory = factoryOf { ServerDetailViewModel(container, address) }
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    val s = LocalStrings.current
    val settings by container.settingsStore.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val servers by container.serverRepository.servers.collectAsStateWithLifecycle()
    val entry = remember(address, servers, settings.favoriteEntries) {
        val saved = settings.favoriteEntries[address]
        servers.firstOrNull { it.address == address }?.mergeFavoriteMetadata(saved) ?: saved
    }
    val context = LocalContext.current

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            title = entry?.statusData?.name?.takeIf { it.isNotBlank() } ?: address,
            subtitle = address,
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = s[Key.SERVER_DETAIL_BACK])
                }
            }
        )

        when {
            state.loading -> LoadingState(s[Key.SERVER_DETAIL_LOADING])

            state.error != null -> MessageState(
                title = s[Key.SERVER_DETAIL_ERROR_TITLE],
                message = state.error,
                actionLabel = s[Key.RETRY],
                onAction = viewModel::load
            )

            else -> {
                val info = state.info
                val connectTarget = info?.connectAddress?.takeIf { it.isNotBlank() } ?: address
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    if (entry != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PlayerBadge(
                                entry.statusData.players,
                                entry.statusData.softMaxPlayers
                            )
                            Spacer(Modifier.width(8.dp))
                            TagChip(roundLabel(entry.statusData.runLevel))
                            entry.statusData.map?.let {
                                Spacer(Modifier.width(8.dp))
                                TagChip(s[Key.SERVER_DETAIL_MAP].format(it))
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }

                    info?.auth?.let { auth ->
                        TagChip(authModeLabel(auth, s))
                        Spacer(Modifier.height(12.dp))
                    }

                    if (!info?.desc.isNullOrBlank()) {
                        SectionTitle(s[Key.SERVER_DETAIL_DESCRIPTION])
                        Text(info?.desc.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(12.dp))
                    }

                    Button(
                        onClick = {
                            val title = entry?.statusData?.name?.takeIf { it.isNotBlank() } ?: address
                            onPlayInLauncher(connectTarget, title)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text(s[Key.SERVER_DETAIL_PLAY_LAUNCHER])
                    }

                    Spacer(Modifier.height(8.dp))

                    OutlinedButton(
                        onClick = {
                            connectToServer(context, connectTarget)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.OpenInNew, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text(s[Key.SERVER_DETAIL_OPEN_CLIENT])
                    }

                    Spacer(Modifier.height(16.dp))
                    SectionTitle(s[Key.SERVER_DETAIL_GAME_BUILD])
                    ServerBuildCard(info)

                    Spacer(Modifier.height(16.dp))

                    val links = info?.links.orEmpty()
                    if (links.isNotEmpty()) {
                        Spacer(Modifier.height(16.dp))
                        SectionTitle(s[Key.SERVER_DETAIL_LINKS])
                        links.forEach { link ->
                            OutlinedButton(
                                onClick = { openUrl(context, link.url) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp)
                            ) {
                                Text(link.name)
                                Spacer(Modifier.weight(1f))
                                Icon(Icons.Outlined.OpenInNew, contentDescription = null)
                            }
                        }
                    }

                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun ServerBuildCard(info: ServerInfo?) {
    val s = LocalStrings.current
    val build = info?.build
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            InfoRow(s[Key.SERVER_DETAIL_ENGINE_VERSION], build?.engineVersion ?: s[Key.SERVER_DETAIL_UNKNOWN])
            InfoRow(s[Key.SERVER_DETAIL_FORK], build?.forkId ?: "robust-toolbox")
            InfoRow(s[Key.SERVER_DETAIL_BUILD], build?.version ?: s[Key.SERVER_DETAIL_UNKNOWN])
            build?.hash?.let { InfoRow(s[Key.SERVER_DETAIL_HASH], it.take(16) + "…") }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(120.dp)
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun InstallEngineSection(
    state: ServerDetailViewModel.InstallState,
    engineVersion: String?,
    onInstall: () -> Unit
) {
    val s = LocalStrings.current
    SectionTitle(s[Key.SERVER_DETAIL_ENGINE_INSTALL])
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(16.dp)) {
            when (state) {
                is ServerDetailViewModel.InstallState.Idle -> {
                    Text(
                        if (engineVersion != null) {
                            s[Key.SERVER_DETAIL_ENGINE_INSTALL_DESC].format(engineVersion)
                        } else {
                            s[Key.SERVER_DETAIL_ENGINE_NO_VERSION]
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = onInstall, enabled = engineVersion != null) {
                        Icon(Icons.Outlined.Download, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text(s[Key.SERVER_DETAIL_INSTALL_ENGINE])
                    }
                }

                is ServerDetailViewModel.InstallState.Resolving -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(s[Key.SERVER_DETAIL_RESOLVING])
                    }
                }

                is ServerDetailViewModel.InstallState.Downloading -> {
                    val download = state
                    Text(
                        if (download.total > 0) {
                            s[Key.SERVER_DETAIL_DOWNLOADING_PERCENT].format((download.downloaded * 100 / download.total).toInt())
                        } else {
                            s[Key.SERVER_DETAIL_DOWNLOADING_MB].format((download.downloaded / 1024 / 1024).toInt())
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    if (download.total > 0) {
                        LinearProgressIndicator(
                            progress = { download.downloaded.toFloat() / download.total.toFloat() },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }

                is ServerDetailViewModel.InstallState.Done -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Outlined.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(s[Key.SERVER_DETAIL_ENGINE_INSTALLED].format(state.version, state.platform))
                    }
                }

                is ServerDetailViewModel.InstallState.Failed -> {
                    Text(
                        state.message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = onInstall) { Text(s[Key.RETRY]) }
                }
            }
        }
    }
}

private fun authModeLabel(auth: ServerAuth, s: Strings): String = when (auth.mode) {
    ServerAuth.MODE_OPTIONAL -> s[Key.SERVER_DETAIL_AUTH_OPTIONAL]
    ServerAuth.MODE_REQUIRED -> s[Key.SERVER_DETAIL_AUTH_REQUIRED]
    ServerAuth.MODE_DISABLED -> s[Key.SERVER_DETAIL_AUTH_DISABLED]
    else -> s[Key.SERVER_DETAIL_AUTH_UNKNOWN]
}