package dev.spacestation14.launcher.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.spacestation14.launcher.Config
import dev.spacestation14.launcher.data.model.HubServerListEntry
import dev.spacestation14.launcher.data.model.mergeFavoriteMetadata
import dev.spacestation14.launcher.linux.DistroKind
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore by preferencesDataStore(name = "launcher_settings")

data class AppSettings(
    val hubUrl: String = Config.HUB_URL,
    val platform: String? = null,
    val gameUrl: String = "",
    val controlsEnabled: Boolean = true,
    val launchCommand: String = "",
    val favoriteServers: Set<String> = emptySet(),
    /** Last known hub entry for each favorite, so offline favorites stay visible. */
    val favoriteEntries: Map<String, HubServerListEntry> = emptyMap(),
    val resolution: String = "960x540",
    /** Null until the user picks one; resolution keeps an existing rootfs' distro. */
    val distro: DistroKind? = null,
    val gpuAcceleration: Boolean = true,
    val language: String = "system",
    val russianKeyboard: Boolean = true,
    val performanceMode: Boolean = false,
    val gpuComposition: Boolean = false,
    /** How a right click is produced: "double_tap" or "button". */
    val rmbMode: String = "double_tap",
    /** Max pause between two taps for the second one to count as a right click. */
    val rmbIntervalMs: Int = 300,
    /** Two-finger scroll wheel emulation (one finger pinned, the other swipes). */
    val scrollEmulation: Boolean = true,
    /** HTTP Basic credentials for servers whose content CDN is a private fork. */
    val contentUser: String = "",
    val contentPass: String = "",
    /** On-screen hand button that presses the X key (swap hands). */
    val handButton: Boolean = true,
    /** Game audio (PulseAudio + OpenAL) is independent of the performance switch. */
    val gameAudio: Boolean = true,
    /** Show a small FPS counter over the game. Off by default. */
    val fpsCounter: Boolean = false,
    /** Show the developer's welcome dialog when the launcher starts. */
    val showWelcome: Boolean = true
)

class SettingsStore(private val context: Context) {

    private object Keys {
        val HUB_URL = stringPreferencesKey("hub_url")
        val PLATFORM = stringPreferencesKey("platform")
        val GAME_URL = stringPreferencesKey("game_url")
        val CONTROLS_ENABLED = booleanPreferencesKey("controls_enabled")
        val LAUNCH_COMMAND = stringPreferencesKey("launch_command")
        val FAVORITE_SERVERS = stringSetPreferencesKey("favorite_servers")
        val FAVORITE_SERVER_DATA = stringPreferencesKey("favorite_servers_data")
        val RESOLUTION = stringPreferencesKey("resolution")
        val DISTRO = stringPreferencesKey("distro")
        val GPU_ACCELERATION = booleanPreferencesKey("gpu_acceleration")
        val LANGUAGE = stringPreferencesKey("language")
        val RUSSIAN_KEYBOARD = booleanPreferencesKey("russian_keyboard")
        val PERFORMANCE_MODE = booleanPreferencesKey("performance_mode")
        val GPU_COMPOSITION = booleanPreferencesKey("gpu_composition")
        val RMB_MODE = stringPreferencesKey("rmb_mode")
        val RMB_INTERVAL = androidx.datastore.preferences.core.intPreferencesKey("rmb_interval_ms")
        val SCROLL_EMULATION = booleanPreferencesKey("scroll_emulation")
        val CONTENT_USER = stringPreferencesKey("content_user")
        val CONTENT_PASS = stringPreferencesKey("content_pass")
        val HAND_BUTTON = booleanPreferencesKey("hand_button")
        val GAME_AUDIO = booleanPreferencesKey("game_audio")
        val FPS_COUNTER = booleanPreferencesKey("fps_counter")
        val SHOW_WELCOME = booleanPreferencesKey("show_welcome")
        val KEYBOARD = stringPreferencesKey("keyboard_settings")
    }

    val settings: Flow<AppSettings> = context.settingsDataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            val favoriteAddresses = prefs[Keys.FAVORITE_SERVERS] ?: emptySet()
            val storedFavorites = decodeFavoriteEntries(prefs[Keys.FAVORITE_SERVER_DATA])
            val favoriteEntries = buildMap {
                favoriteAddresses.forEach { address ->
                    put(address, storedFavorites[address] ?: HubServerListEntry(address = address))
                }
            }
            AppSettings(
                hubUrl = prefs[Keys.HUB_URL] ?: Config.HUB_URL,
                platform = prefs[Keys.PLATFORM],
                gameUrl = prefs[Keys.GAME_URL] ?: "",
                controlsEnabled = prefs[Keys.CONTROLS_ENABLED] ?: true,
                launchCommand = prefs[Keys.LAUNCH_COMMAND] ?: "",
                favoriteServers = favoriteEntries.keys,
                favoriteEntries = favoriteEntries,
                resolution = prefs[Keys.RESOLUTION] ?: "960x540",
                distro = prefs[Keys.DISTRO]?.let { name ->
                    DistroKind.entries.firstOrNull { it.name == name }
                },
                gpuAcceleration = prefs[Keys.GPU_ACCELERATION] ?: true,
                language = prefs[Keys.LANGUAGE] ?: "system",
                russianKeyboard = prefs[Keys.RUSSIAN_KEYBOARD] ?: true,
                performanceMode = prefs[Keys.PERFORMANCE_MODE] ?: false,
                gpuComposition = prefs[Keys.GPU_COMPOSITION] ?: false,
                rmbMode = prefs[Keys.RMB_MODE] ?: "double_tap",
                rmbIntervalMs = prefs[Keys.RMB_INTERVAL] ?: 300,
                scrollEmulation = prefs[Keys.SCROLL_EMULATION] ?: true,
                contentUser = prefs[Keys.CONTENT_USER] ?: "",
                contentPass = prefs[Keys.CONTENT_PASS] ?: "",
                handButton = prefs[Keys.HAND_BUTTON] ?: true,
                gameAudio = prefs[Keys.GAME_AUDIO] ?: true,
                fpsCounter = prefs[Keys.FPS_COUNTER] ?: false,
                showWelcome = prefs[Keys.SHOW_WELCOME] ?: true
            )
        }

    suspend fun current(): AppSettings = settings.first()

    suspend fun setHubUrl(url: String) {
        context.settingsDataStore.edit { it[Keys.HUB_URL] = url.trim() }
    }

    suspend fun setPlatform(platform: String?) {
        context.settingsDataStore.edit { prefs ->
            if (platform.isNullOrBlank()) prefs.remove(Keys.PLATFORM)
            else prefs[Keys.PLATFORM] = platform
        }
    }

    suspend fun setGameUrl(url: String) {
        context.settingsDataStore.edit { it[Keys.GAME_URL] = url.trim() }
    }

    suspend fun setControlsEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.CONTROLS_ENABLED] = enabled }
    }

    suspend fun setLaunchCommand(command: String) {
        context.settingsDataStore.edit { it[Keys.LAUNCH_COMMAND] = command.trim() }
    }

    suspend fun toggleFavorite(entry: HubServerListEntry) {
        context.settingsDataStore.edit { prefs ->
            val current = prefs[Keys.FAVORITE_SERVERS] ?: emptySet()
            val stored = decodeFavoriteEntries(prefs[Keys.FAVORITE_SERVER_DATA]).toMutableMap()
            if (current.contains(entry.address)) {
                prefs[Keys.FAVORITE_SERVERS] = current - entry.address
                stored.remove(entry.address)
            } else {
                prefs[Keys.FAVORITE_SERVERS] = current + entry.address
                stored[entry.address] = entry.mergeFavoriteMetadata(stored[entry.address])
            }
            prefs[Keys.FAVORITE_SERVER_DATA] = favoriteJson.encodeToString(stored.values.toList())
        }
    }

    /** Refresh the saved metadata of favorites that are online, keeping offline ones intact. */
    suspend fun syncFavoriteEntries(servers: List<HubServerListEntry>) {
        if (servers.isEmpty()) return
        context.settingsDataStore.edit { prefs ->
            val favoriteAddresses = prefs[Keys.FAVORITE_SERVERS] ?: return@edit
            if (favoriteAddresses.isEmpty()) return@edit
            val live = servers.associateBy { it.address }
            val stored = decodeFavoriteEntries(prefs[Keys.FAVORITE_SERVER_DATA]).toMutableMap()
            var changed = false
            val orphans = stored.keys.toList().filter { it !in favoriteAddresses }
            orphans.forEach { stored.remove(it); changed = true }
            favoriteAddresses.forEach { address ->
                val entry = live[address] ?: return@forEach
                val merged = entry.mergeFavoriteMetadata(stored[address])
                if (stored[address] != merged) {
                    stored[address] = merged
                    changed = true
                }
            }
            if (changed) {
                prefs[Keys.FAVORITE_SERVER_DATA] = favoriteJson.encodeToString(stored.values.toList())
            }
        }
    }

    suspend fun setResolution(resolution: String) {
        context.settingsDataStore.edit { it[Keys.RESOLUTION] = resolution.trim() }
    }

    suspend fun setDistro(distro: DistroKind) {
        context.settingsDataStore.edit { it[Keys.DISTRO] = distro.name }
    }

    suspend fun setGpuAcceleration(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.GPU_ACCELERATION] = enabled }
    }

    suspend fun setLanguage(language: String) {
        context.settingsDataStore.edit { it[Keys.LANGUAGE] = language.trim() }
    }

    suspend fun setRussianKeyboard(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.RUSSIAN_KEYBOARD] = enabled }
    }

    private val keyboardJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val favoriteJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun decodeFavoriteEntries(raw: String?): Map<String, HubServerListEntry> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            favoriteJson.decodeFromString<List<HubServerListEntry>>(raw)
        }.getOrDefault(emptyList()).associateBy { it.address }
    }

    val keyboardSettings: Flow<KeyboardSettings> = context.settingsDataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            prefs[Keys.KEYBOARD]?.let { raw ->
                runCatching { keyboardJson.decodeFromString<KeyboardSettings>(raw) }.getOrNull()
            } ?: KeyboardSettings()
        }

    suspend fun setKeyboardSettings(value: KeyboardSettings) {
        context.settingsDataStore.edit { it[Keys.KEYBOARD] = keyboardJson.encodeToString(value) }
    }

    suspend fun setPerformanceMode(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.PERFORMANCE_MODE] = enabled }
    }

    suspend fun setGpuComposition(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.GPU_COMPOSITION] = enabled }
    }

    suspend fun setRmbMode(mode: String) {
        context.settingsDataStore.edit { it[Keys.RMB_MODE] = mode.trim() }
    }

    suspend fun setRmbInterval(ms: Int) {
        context.settingsDataStore.edit { it[Keys.RMB_INTERVAL] = ms.coerceIn(100, 1500) }
    }

    suspend fun setScrollEmulation(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.SCROLL_EMULATION] = enabled }
    }

    suspend fun setContentCredentials(user: String, password: String) {
        context.settingsDataStore.edit {
            it[Keys.CONTENT_USER] = user.trim()
            it[Keys.CONTENT_PASS] = password
        }
    }

    suspend fun setHandButton(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.HAND_BUTTON] = enabled }
    }

    suspend fun setGameAudio(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.GAME_AUDIO] = enabled }
    }

    suspend fun setFpsCounter(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.FPS_COUNTER] = enabled }
    }

    suspend fun setShowWelcome(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.SHOW_WELCOME] = enabled }
    }

    /** Wipe every stored preference so the launcher falls back to its built-in defaults. */
    suspend fun resetToDefaults() {
        context.settingsDataStore.edit { it.clear() }
    }
}