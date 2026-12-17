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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.spacestation14.launcher.data.model.NewsItem
import dev.spacestation14.launcher.data.local.AppSettings
import dev.spacestation14.launcher.data.model.displayName
import dev.spacestation14.launcher.data.model.mergeFavoriteMetadata
import dev.spacestation14.launcher.di.AppContainer
import dev.spacestation14.launcher.i18n.Key
import dev.spacestation14.launcher.i18n.LocalStrings
import dev.spacestation14.launcher.ui.components.SectionTitle
import dev.spacestation14.launcher.ui.components.Ss14MiniButton
import dev.spacestation14.launcher.ui.factoryOf
import dev.spacestation14.launcher.ui.openUrl
import dev.spacestation14.launcher.ui.theme.Ss14Colors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
    val news: List<NewsItem> = emptyList(),
    val linuxReady: Boolean = false,
    val loading: Boolean = true
)

class HomeViewModel(private val container: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(HomeUiState())
    val state = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            val hubUrl = container.settingsStore.current().hubUrl
            container.serverRepository.refresh(hubUrl)
            container.settingsStore.syncFavoriteEntries(container.serverRepository.servers.value)
            val news = runCatching { container.newsApi.fetch() }.getOrDefault(emptyList()).take(4)
            val ready = container.linuxEnvironment.isReady()
            _state.update { it.copy(news = news, linuxReady = ready, loading = false) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    container: AppContainer,
    onPlay: () -> Unit,
    onOpenNews: () -> Unit,
    onOpenLinux: () -> Unit,
    onOpenAccount: () -> Unit,
    onOpenServer: (String) -> Unit
) {
    val viewModel: HomeViewModel = viewModel(factory = factoryOf { HomeViewModel(container) })
    val s = LocalStrings.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val servers by container.serverRepository.servers.collectAsStateWithLifecycle()
    val settings by container.settingsStore.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val liveByAddress = remember(servers) { servers.associateBy { it.address } }
    val favoriteServers = remember(servers, settings.favoriteEntries) {
        settings.favoriteEntries.values
            .map { saved -> liveByAddress[saved.address]?.mergeFavoriteMetadata(saved) ?: saved }
            .sortedWith(
                compareByDescending<dev.spacestation14.launcher.data.model.HubServerListEntry> {
                    liveByAddress.containsKey(it.address)
                }.thenByDescending { it.statusData.players }
            )
    }
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(
                    Brush.linearGradient(
                        listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                            MaterialTheme.colorScheme.surface
                        )
                    )
                )
                .padding(22.dp)
        ) {
            Column {
                Text(
                    "SPACE STATION 14",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = Ss14Colors.Foreground
                )
                Text(
                    s[Key.HOME_TAGLINE],
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = onPlay, modifier = Modifier.height(46.dp)) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null)
                        Spacer(Modifier.size(6.dp))
                        Text(s[Key.HOME_PLAY], fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = onOpenNews, modifier = Modifier.height(46.dp)) {
                        Text(s[Key.TAB_NEWS])
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard(s[Key.HOME_STAT_SERVERS_N], servers.size.toString(), Modifier.weight(1f), onPlay)
            StatCard(s[Key.HOME_STAT_NEWS_N], state.news.size.toString(), Modifier.weight(1f), onOpenNews)
            StatCard(
                s[Key.HOME_LINUX],
                if (state.linuxReady) s[Key.HOME_READY] else s[Key.HOME_NOT_READY],
                Modifier.weight(1f),
                onOpenLinux
            )
        }

        Spacer(Modifier.height(6.dp))
        if (favoriteServers.isNotEmpty()) {
            SectionTitle(s[Key.HOME_FAVORITES])
            favoriteServers.forEach { entry ->
                val isOnline = liveByAddress.containsKey(entry.address)
                val title = entry.statusData.name?.takeIf { it.isNotBlank() } ?: entry.address
                Card(
                    onClick = { onOpenServer(entry.address) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                if (isOnline) entry.address
                                else "${entry.address} · ${s[Key.SERVERS_OFFLINE]}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            if (isOnline) "${entry.statusData.players}" else "—",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (isOnline) Ss14Colors.NanoGold else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(10.dp))
                        Ss14MiniButton(
                            text = s[Key.HOME_JOIN],
                            onClick = {
                                container.launchController.start(entry.address, title)
                            },
                            modifier = Modifier.width(80.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }

        SectionTitle(s[Key.HOME_LATEST_NEWS])
        if (state.news.isEmpty()) {
            Text(
                if (state.loading) s[Key.LOADING] else s[Key.HOME_NO_NEWS],
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            state.news.forEach { item ->
                Card(
                    onClick = { openUrl(context, item.link) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            item.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        item.published?.let {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                it,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))
        OutlinedButton(onClick = onOpenAccount, modifier = Modifier.fillMaxWidth()) {
            Text(s[Key.HOME_ACCOUNT_BUTTON])
        }
        Spacer(Modifier.height(24.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatCard(name: String, value: String, modifier: Modifier, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(
                value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Ss14Colors.NanoGold
            )
            Text(
                name,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}