package dev.spacestation14.launcher.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.spacestation14.launcher.data.model.HubServerListEntry
import dev.spacestation14.launcher.data.local.AppSettings
import dev.spacestation14.launcher.data.model.displayName
import dev.spacestation14.launcher.data.model.isEighteenPlus
import dev.spacestation14.launcher.data.model.isWhitelisted
import dev.spacestation14.launcher.data.model.languages
import dev.spacestation14.launcher.data.model.region
import dev.spacestation14.launcher.di.AppContainer
import dev.spacestation14.launcher.i18n.Key
import dev.spacestation14.launcher.i18n.LocalStrings
import dev.spacestation14.launcher.ui.components.LoadingState
import dev.spacestation14.launcher.ui.components.MessageState
import dev.spacestation14.launcher.ui.components.PlayerBadge
import dev.spacestation14.launcher.ui.components.ScreenHeader
import dev.spacestation14.launcher.ui.components.Ss14MiniButton
import dev.spacestation14.launcher.ui.components.roundLabel
import dev.spacestation14.launcher.ui.factoryOf
import dev.spacestation14.launcher.ui.theme.Ss14Colors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ServersUiState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val error: String? = null,
    val servers: List<HubServerListEntry> = emptyList(),
    val query: String = ""
)

class ServersViewModel(private val container: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(ServersUiState())
    val state = _state.asStateFlow()

    init {
        val cached = container.serverRepository.servers.value
        if (cached.isEmpty()) {
            refresh()
        } else {
            _state.update { it.copy(loading = false, servers = cached) }
        }
    }

    fun onQueryChange(query: String) {
        _state.update { it.copy(query = query) }
    }

    fun refresh() {
        viewModelScope.launch {
            _state.update {
                it.copy(refreshing = true, loading = it.servers.isEmpty(), error = null)
            }
            val hubUrl = container.settingsStore.current().hubUrl
            val result = container.serverRepository.refresh(hubUrl)
            val servers = container.serverRepository.servers.value
            _state.update {
                it.copy(
                    refreshing = false,
                    loading = false,
                    servers = servers,
                    error = result.exceptionOrNull()?.message
                )
            }
        }
    }
}

@Composable
fun ServersScreen(
    container: AppContainer,
    onServerClick: (HubServerListEntry) -> Unit
) {
    val viewModel: ServersViewModel = viewModel(factory = factoryOf { ServersViewModel(container) })
    val s = LocalStrings.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings by container.settingsStore.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val favorites = settings.favoriteServers
    val scope = rememberCoroutineScope()

    val filtered = remember(state.servers, state.query) {
        if (state.query.isBlank()) {
            state.servers
        } else {
            state.servers.filter { entry ->
                entry.statusData.displayName().contains(state.query, ignoreCase = true) ||
                    entry.address.contains(state.query, ignoreCase = true) ||
                    (entry.statusData.map?.contains(state.query, ignoreCase = true) == true)
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            title = s[Key.SERVERS_TITLE],
            subtitle = if (state.loading) s[Key.LOADING]
            else s[Key.SERVERS_ONLINE].format(state.servers.size)
        ) {
            if (state.refreshing) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            IconButton(onClick = viewModel::refresh, enabled = !state.refreshing) {
                Icon(Icons.Outlined.Refresh, contentDescription = s[Key.SERVERS_REFRESH])
            }
        }

        OutlinedTextField(
            value = state.query,
            onValueChange = viewModel::onQueryChange,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            placeholder = { Text(s[Key.SERVERS_SEARCH]) },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(10.dp)
        )

        Spacer(Modifier.height(10.dp))
        TableHeader()

        when {
            state.loading -> LoadingState(s[Key.SERVERS_LOADING])

            state.error != null && state.servers.isEmpty() -> MessageState(
                title = s[Key.SERVERS_ERROR_TITLE],
                message = state.error,
                actionLabel = s[Key.RETRY],
                onAction = viewModel::refresh
            )

            filtered.isEmpty() -> MessageState(
                title = s[Key.SERVERS_EMPTY_TITLE],
                message = if (state.query.isBlank()) s[Key.SERVERS_EMPTY_HUB]
                else s[Key.SERVERS_EMPTY_QUERY].format(state.query)
            )

            else -> LazyColumn(Modifier.fillMaxSize().background(Ss14Colors.ListBackground)) {
                itemsIndexed(
                    filtered,
                    key = { _, entry -> entry.address },
                    contentType = { _, _ -> "server" }
                ) { index, entry ->
                    ServerRow(
                        index = index,
                        entry = entry,
                        isFavorite = favorites.contains(entry.address),
                        onClick = { onServerClick(entry) },
                        onToggleFavorite = {
                            scope.launch { container.settingsStore.toggleFavorite(entry.address) }
                        },
                        onLaunch = { container.launchController.start(entry.address, entry.statusData.displayName()) }
                    )
                }
            }
        }
    }
}

@Composable
private fun TableHeader() {
    val s = LocalStrings.current
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                s[Key.SERVERS_COL_SERVER],
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = Ss14Colors.SubText
            )
            Text(
                s[Key.SERVERS_COL_PLAYERS],
                modifier = Modifier.width(56.dp),
                style = MaterialTheme.typography.labelSmall,
                color = Ss14Colors.SubText,
                textAlign = TextAlign.End
            )
            Spacer(Modifier.width(104.dp))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ss14Colors.Separator))
    }
}

@Composable
private fun ServerRow(
    index: Int,
    entry: HubServerListEntry,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onLaunch: () -> Unit
) {
    val s = LocalStrings.current
    val status = entry.statusData
    val background = if (index % 2 == 0) Ss14Colors.Stripe else Ss14Colors.ListBackground

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(background)
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 12.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    status.displayName(),
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    roundLabel(status.runLevel),
                    style = MaterialTheme.typography.labelSmall,
                    color = Ss14Colors.SubText,
                    maxLines = 1
                )
            }
            Text(
                listOfNotNull(status.map?.takeIf { it.isNotBlank() }, entry.address).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = Ss14Colors.SubText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Text(
            if (status.softMaxPlayers > 0) "${status.players}/${status.softMaxPlayers}" else "${status.players}",
            modifier = Modifier.width(56.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = Ss14Colors.Foreground,
            textAlign = TextAlign.End
        )

        Spacer(Modifier.width(8.dp))
        IconButton(onClick = onToggleFavorite, modifier = Modifier.size(40.dp)) {
            Icon(
                imageVector = if (isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                contentDescription = if (isFavorite) s[Key.SERVERS_FAV_REMOVE] else s[Key.SERVERS_FAV_ADD],
                tint = if (isFavorite) Ss14Colors.NanoGold else Ss14Colors.SubText
            )
        }
        Ss14MiniButton(
            text = s[Key.SERVERS_JOIN],
            onClick = onLaunch,
            modifier = Modifier.width(80.dp)
        )
    }
}

private fun dev.spacestation14.launcher.data.model.ServerStatus.rolePlayLabel(): String? {
    val rp = tags?.firstOrNull { it.startsWith("rp:", ignoreCase = true) }?.substringAfter(':') ?: return null
    return "RP ${rp.uppercase()}"
}