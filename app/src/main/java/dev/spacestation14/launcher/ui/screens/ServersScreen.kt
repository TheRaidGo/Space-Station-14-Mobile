package dev.spacestation14.launcher.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.spacestation14.launcher.data.local.AppSettings
import dev.spacestation14.launcher.data.model.HubServerListEntry
import dev.spacestation14.launcher.data.model.displayName
import dev.spacestation14.launcher.data.model.filterIsEighteenPlus
import dev.spacestation14.launcher.data.model.filterIsWhitelisted
import dev.spacestation14.launcher.data.model.filterLanguages
import dev.spacestation14.launcher.data.model.filterRegions
import dev.spacestation14.launcher.data.model.filterRolePlayLevels
import dev.spacestation14.launcher.data.model.mergeFavoriteMetadata
import dev.spacestation14.launcher.di.AppContainer
import dev.spacestation14.launcher.i18n.Key
import dev.spacestation14.launcher.i18n.LocalStrings
import dev.spacestation14.launcher.i18n.Strings
import dev.spacestation14.launcher.ui.components.LoadingState
import dev.spacestation14.launcher.ui.components.MessageState
import dev.spacestation14.launcher.ui.components.ScreenHeader
import dev.spacestation14.launcher.ui.components.Ss14MiniButton
import dev.spacestation14.launcher.ui.components.roundLabel
import dev.spacestation14.launcher.ui.factoryOf
import dev.spacestation14.launcher.ui.theme.Ss14Colors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

private const val FILTER_UNSPECIFIED = "\u0000unspecified"

data class ServerFilterState(
    val languages: Set<String> = emptySet(),
    val regions: Set<String> = emptySet(),
    val rolePlay: Set<String> = emptySet(),
    /** null = any, true = 18+ only, false = no 18+ only. */
    val eighteenPlus: Boolean? = null,
    /** null = any, true = whitelisted only, false = no whitelist only. */
    val whitelist: Boolean? = null,
    val hideEmpty: Boolean = false,
    val hideFull: Boolean = false,
    val minPlayers: Int? = null,
    val maxPlayers: Int? = null
) {
    val activeCount: Int
        get() = languages.size + regions.size + rolePlay.size +
            (if (eighteenPlus != null) 1 else 0) +
            (if (whitelist != null) 1 else 0) +
            (if (hideEmpty) 1 else 0) +
            (if (hideFull) 1 else 0) +
            (if (minPlayers != null) 1 else 0) +
            (if (maxPlayers != null) 1 else 0)

    fun matches(entry: HubServerListEntry): Boolean {
        val status = entry.statusData

        if (!matchesCategory(languages, entry.filterLanguages())) return false
        if (!matchesCategory(regions, entry.filterRegions())) return false
        if (!matchesCategory(rolePlay, entry.filterRolePlayLevels())) return false

        eighteenPlus?.let { if (entry.filterIsEighteenPlus() != it) return false }
        whitelist?.let { if (entry.filterIsWhitelisted() != it) return false }

        if (hideEmpty && status.players == 0) return false
        if (hideFull && status.softMaxPlayers > 0 && status.players >= status.softMaxPlayers) return false
        minPlayers?.let { if (status.players < it) return false }
        maxPlayers?.let { if (status.players > it) return false }
        return true
    }

    private fun matchesCategory(selected: Set<String>, values: List<String>): Boolean {
        if (selected.isEmpty()) return true
        if (values.isEmpty()) return FILTER_UNSPECIFIED in selected
        return values.any { it in selected }
    }
}

data class ServersUiState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val error: String? = null,
    val servers: List<HubServerListEntry> = emptyList(),
    val query: String = "",
    val filters: ServerFilterState = ServerFilterState()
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
            viewModelScope.launch {
                container.settingsStore.syncFavoriteEntries(cached)
            }
        }
    }

    fun onQueryChange(query: String) {
        _state.update { it.copy(query = query) }
    }

    fun toggleLanguage(value: String) {
        _state.update { it.copy(filters = it.filters.copy(languages = it.filters.languages.toggled(value))) }
    }

    fun toggleRegion(value: String) {
        _state.update { it.copy(filters = it.filters.copy(regions = it.filters.regions.toggled(value))) }
    }

    fun toggleRolePlay(value: String) {
        _state.update { it.copy(filters = it.filters.copy(rolePlay = it.filters.rolePlay.toggled(value))) }
    }

    fun setEighteenPlus(value: Boolean) {
        _state.update {
            it.copy(
                filters = it.filters.copy(
                    eighteenPlus = if (it.filters.eighteenPlus == value) null else value
                )
            )
        }
    }

    fun setWhitelist(value: Boolean) {
        _state.update {
            it.copy(
                filters = it.filters.copy(
                    whitelist = if (it.filters.whitelist == value) null else value
                )
            )
        }
    }

    fun setHideEmpty(enabled: Boolean) {
        _state.update { it.copy(filters = it.filters.copy(hideEmpty = enabled)) }
    }

    fun setHideFull(enabled: Boolean) {
        _state.update { it.copy(filters = it.filters.copy(hideFull = enabled)) }
    }

    fun setMinPlayers(raw: String) {
        val value = raw.filter { it.isDigit() }.take(5).toIntOrNull()
        _state.update { it.copy(filters = it.filters.copy(minPlayers = value)) }
    }

    fun setMaxPlayers(raw: String) {
        val value = raw.filter { it.isDigit() }.take(5).toIntOrNull()
        _state.update { it.copy(filters = it.filters.copy(maxPlayers = value)) }
    }

    fun resetFilters() {
        _state.update { it.copy(filters = ServerFilterState()) }
    }

    fun refresh() {
        viewModelScope.launch {
            _state.update {
                it.copy(refreshing = true, loading = it.servers.isEmpty(), error = null)
            }
            val hubUrl = container.settingsStore.current().hubUrl
            val result = container.serverRepository.refresh(hubUrl)
            val servers = container.serverRepository.servers.value
            if (result.isSuccess) {
                runCatching { container.settingsStore.syncFavoriteEntries(servers) }
            }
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

private fun Set<String>.toggled(value: String): Set<String> =
    if (value in this) this - value else this + value

private data class ServerFilterOptions(
    val languages: List<String>,
    val regions: List<String>,
    val rolePlay: List<String>
)

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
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
    var filtersOpen by rememberSaveable { mutableStateOf(false) }

    val liveByAddress = remember(state.servers) { state.servers.associateBy { it.address } }
    val allEntries = remember(state.servers, settings.favoriteEntries) {
        val live = state.servers.map { entry ->
            entry.mergeFavoriteMetadata(settings.favoriteEntries[entry.address])
        }
        val offlineFavorites = settings.favoriteEntries.values
            .filter { it.address !in liveByAddress }
            .sortedBy { (it.statusData.name ?: it.address).lowercase() }
        live + offlineFavorites
    }
    val options = remember(allEntries, state.filters) {
        val languages = (
            allEntries.flatMap { it.filterLanguages() } +
                state.filters.languages.filter { it != FILTER_UNSPECIFIED }
            ).distinct().sorted()
        val regions = (
            allEntries.flatMap { it.filterRegions() } +
                state.filters.regions.filter { it != FILTER_UNSPECIFIED }
            ).distinct().sorted()
        val presentRp = (
            allEntries.flatMap { it.filterRolePlayLevels() } +
                state.filters.rolePlay.filter { it != FILTER_UNSPECIFIED }
            ).toSet()
        val knownRp = listOf("none", "low", "med", "high")
        val rolePlay = knownRp.filter { it in presentRp } + presentRp.filter { it !in knownRp }.sorted()
        ServerFilterOptions(languages, regions, rolePlay)
    }
    val filtered = remember(allEntries, state.query, state.filters) {
        allEntries.filter { entry ->
            state.filters.matches(entry) && matchesQuery(entry, state.query)
        }
    }
    val filtersActive = state.filters.activeCount > 0 || state.query.isNotBlank()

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

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = filtersOpen,
                onClick = { filtersOpen = !filtersOpen },
                label = { Text(s[Key.SERVERS_FILTERS_COUNT].format(filtered.size, allEntries.size)) },
                leadingIcon = {
                    Icon(
                        Icons.Outlined.Tune,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
            )
            if (state.filters.activeCount > 0) {
                TextButton(onClick = viewModel::resetFilters) {
                    Text(s[Key.SERVERS_FILTERS_RESET])
                }
            }
        }

        if (filtersOpen) {
            ServerFiltersPanel(
                filters = state.filters,
                options = options,
                onToggleLanguage = viewModel::toggleLanguage,
                onToggleRegion = viewModel::toggleRegion,
                onToggleRolePlay = viewModel::toggleRolePlay,
                onEighteenPlus = viewModel::setEighteenPlus,
                onWhitelist = viewModel::setWhitelist,
                onHideEmpty = viewModel::setHideEmpty,
                onHideFull = viewModel::setHideFull,
                onMinPlayers = viewModel::setMinPlayers,
                onMaxPlayers = viewModel::setMaxPlayers
            )
        }

        Spacer(Modifier.height(4.dp))
        TableHeader()

        Box(Modifier.fillMaxWidth().weight(1f)) {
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
                    message = when {
                        state.query.isNotBlank() -> s[Key.SERVERS_EMPTY_QUERY].format(state.query)
                        filtersActive -> s[Key.SERVERS_FILTERS_EMPTY]
                        else -> s[Key.SERVERS_EMPTY_HUB]
                    }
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
                            isOffline = entry.address !in liveByAddress,
                            onClick = { onServerClick(entry) },
                            onToggleFavorite = {
                                scope.launch { container.settingsStore.toggleFavorite(entry) }
                            },
                            onLaunch = {
                                val title = entry.statusData.name?.takeIf { it.isNotBlank() } ?: entry.address
                                container.launchController.start(entry.address, title)
                            }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ServerFiltersPanel(
    filters: ServerFilterState,
    options: ServerFilterOptions,
    onToggleLanguage: (String) -> Unit,
    onToggleRegion: (String) -> Unit,
    onToggleRolePlay: (String) -> Unit,
    onEighteenPlus: (Boolean) -> Unit,
    onWhitelist: (Boolean) -> Unit,
    onHideEmpty: (Boolean) -> Unit,
    onHideFull: (Boolean) -> Unit,
    onMinPlayers: (String) -> Unit,
    onMaxPlayers: (String) -> Unit
) {
    val s = LocalStrings.current
    val russian = s.isRussian
    val locale = remember(russian) { Locale.forLanguageTag(if (russian) "ru" else "en") }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .heightIn(max = 220.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterSectionTitle(s[Key.SERVERS_FILTERS_LANGUAGE])
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                options.languages.forEach { code ->
                    FilterChip(
                        selected = code in filters.languages,
                        onClick = { onToggleLanguage(code) },
                        label = { Text(languageLabel(code, locale)) }
                    )
                }
                FilterChip(
                    selected = FILTER_UNSPECIFIED in filters.languages,
                    onClick = { onToggleLanguage(FILTER_UNSPECIFIED) },
                    label = { Text(s[Key.SERVERS_FILTERS_UNSPECIFIED]) }
                )
            }

            FilterSectionTitle(s[Key.SERVERS_FILTERS_REGION])
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                options.regions.forEach { code ->
                    FilterChip(
                        selected = code in filters.regions,
                        onClick = { onToggleRegion(code) },
                        label = { Text(regionLabel(code, russian)) }
                    )
                }
                FilterChip(
                    selected = FILTER_UNSPECIFIED in filters.regions,
                    onClick = { onToggleRegion(FILTER_UNSPECIFIED) },
                    label = { Text(s[Key.SERVERS_FILTERS_UNSPECIFIED]) }
                )
            }

            FilterSectionTitle(s[Key.SERVERS_FILTERS_RP])
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                options.rolePlay.forEach { code ->
                    FilterChip(
                        selected = code in filters.rolePlay,
                        onClick = { onToggleRolePlay(code) },
                        label = { Text(rolePlayLabel(code, s)) }
                    )
                }
                FilterChip(
                    selected = FILTER_UNSPECIFIED in filters.rolePlay,
                    onClick = { onToggleRolePlay(FILTER_UNSPECIFIED) },
                    label = { Text(s[Key.SERVERS_FILTERS_UNSPECIFIED]) }
                )
            }

            FilterSectionTitle(s[Key.SERVERS_FILTERS_AGE])
            YesNoChips(
                value = filters.eighteenPlus,
                yes = s[Key.SERVERS_FILTERS_YES],
                no = s[Key.SERVERS_FILTERS_NO],
                onChange = onEighteenPlus
            )

            FilterSectionTitle(s[Key.SERVERS_FILTERS_WHITELIST])
            YesNoChips(
                value = filters.whitelist,
                yes = s[Key.SERVERS_FILTERS_YES],
                no = s[Key.SERVERS_FILTERS_NO],
                onChange = onWhitelist
            )

            FilterSectionTitle(s[Key.SERVERS_FILTERS_PLAYER_COUNT])
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                FilterChip(
                    selected = filters.hideEmpty,
                    onClick = { onHideEmpty(!filters.hideEmpty) },
                    label = { Text(s[Key.SERVERS_FILTERS_HIDE_EMPTY]) }
                )
                FilterChip(
                    selected = filters.hideFull,
                    onClick = { onHideFull(!filters.hideFull) },
                    label = { Text(s[Key.SERVERS_FILTERS_HIDE_FULL]) }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = filters.minPlayers?.toString().orEmpty(),
                    onValueChange = onMinPlayers,
                    modifier = Modifier.weight(1f),
                    label = { Text(s[Key.SERVERS_FILTERS_MIN_PLAYERS]) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                OutlinedTextField(
                    value = filters.maxPlayers?.toString().orEmpty(),
                    onValueChange = onMaxPlayers,
                    modifier = Modifier.weight(1f),
                    label = { Text(s[Key.SERVERS_FILTERS_MAX_PLAYERS]) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
            }
        }
    }
}

@Composable
private fun FilterSectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = Ss14Colors.NanoGold
    )
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun YesNoChips(
    value: Boolean?,
    yes: String,
    no: String,
    onChange: (Boolean) -> Unit
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        FilterChip(
            selected = value == true,
            onClick = { onChange(true) },
            label = { Text(yes) }
        )
        FilterChip(
            selected = value == false,
            onClick = { onChange(false) },
            label = { Text(no) }
        )
    }
}

private fun matchesQuery(entry: HubServerListEntry, query: String): Boolean {
    if (query.isBlank()) return true
    return entry.statusData.displayName().contains(query, ignoreCase = true) ||
        entry.address.contains(query, ignoreCase = true) ||
        (entry.statusData.map?.contains(query, ignoreCase = true) == true) ||
        entry.allTagsForSearch().any { it.contains(query, ignoreCase = true) }
}

private fun HubServerListEntry.allTagsForSearch(): List<String> =
    (statusData.tags.orEmpty() + inferredTags).distinctBy { it.lowercase() }

private fun languageLabel(code: String, locale: Locale): String {
    val display = Locale.forLanguageTag(code).getDisplayLanguage(locale)
    return display.takeIf { it.isNotBlank() && !it.equals(code, ignoreCase = true) }
        ?.replaceFirstChar { it.uppercase(locale) }
        ?: code.uppercase(locale)
}

private val REGION_LABELS: Map<String, Pair<String, String>> = mapOf(
    "af_c" to ("Africa Central" to "Центральная Африка"),
    "af_n" to ("Africa North" to "Северная Африка"),
    "af_s" to ("Africa South" to "Южная Африка"),
    "ata" to ("Antarctica" to "Антарктика"),
    "as_e" to ("Asia East" to "Восточная Азия"),
    "as_n" to ("Asia North" to "Северная Азия"),
    "as_se" to ("Asia South East" to "Юго-Восточная Азия"),
    "am_c" to ("Central America" to "Центральная Америка"),
    "eu_e" to ("Europe East" to "Восточная Европа"),
    "eu_w" to ("Europe West" to "Западная Европа"),
    "grl" to ("Greenland" to "Гренландия"),
    "ind" to ("India" to "Индия"),
    "me" to ("Middle East" to "Ближний Восток"),
    "luna" to ("The Moon" to "Луна"),
    "am_n_c" to ("NA Central" to "Центр. Северная Америка"),
    "am_n_e" to ("NA East" to "Вост. Северная Америка"),
    "am_n_w" to ("NA West" to "Зап. Северная Америка"),
    "oce" to ("Oceania" to "Океания"),
    "am_s_e" to ("SA East" to "Вост. Южная Америка"),
    "am_s_s" to ("SA South" to "Южная Южная Америка"),
    "am_s_w" to ("SA West" to "Зап. Южная Америка")
)

private fun regionLabel(code: String, russian: Boolean): String =
    REGION_LABELS[code]?.let { if (russian) it.second else it.first } ?: code.uppercase()

private fun rolePlayLabel(code: String, s: Strings): String = when (code) {
    "none" -> s[Key.SERVERS_RP_NONE]
    "low" -> s[Key.SERVERS_RP_LOW]
    "med" -> s[Key.SERVERS_RP_MEDIUM]
    "high" -> s[Key.SERVERS_RP_HIGH]
    else -> code.uppercase()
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
    isOffline: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onLaunch: () -> Unit
) {
    val s = LocalStrings.current
    val status = entry.statusData
    val background = if (index % 2 == 0) Ss14Colors.Stripe else Ss14Colors.ListBackground
    val title = status.name?.takeIf { it.isNotBlank() } ?: entry.address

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
                    title,
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    if (isOffline) s[Key.SERVERS_OFFLINE] else roundLabel(status.runLevel),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isOffline) MaterialTheme.colorScheme.error else Ss14Colors.SubText,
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
            if (isOffline) "—"
            else if (status.softMaxPlayers > 0) "${status.players}/${status.softMaxPlayers}" else "${status.players}",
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
