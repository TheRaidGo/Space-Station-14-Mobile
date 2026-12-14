package dev.spacestation14.launcher.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.spacestation14.launcher.Config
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
    val resolution: String = "960x540",
    val gpuAcceleration: Boolean = true,
    val language: String = "system",
    val russianKeyboard: Boolean = true,
    val performanceMode: Boolean = false,
    val gpuComposition: Boolean = false
)

class SettingsStore(private val context: Context) {

    private object Keys {
        val HUB_URL = stringPreferencesKey("hub_url")
        val PLATFORM = stringPreferencesKey("platform")
        val GAME_URL = stringPreferencesKey("game_url")
        val CONTROLS_ENABLED = booleanPreferencesKey("controls_enabled")
        val LAUNCH_COMMAND = stringPreferencesKey("launch_command")
        val FAVORITE_SERVERS = stringSetPreferencesKey("favorite_servers")
        val RESOLUTION = stringPreferencesKey("resolution")
        val GPU_ACCELERATION = booleanPreferencesKey("gpu_acceleration")
        val LANGUAGE = stringPreferencesKey("language")
        val RUSSIAN_KEYBOARD = booleanPreferencesKey("russian_keyboard")
        val PERFORMANCE_MODE = booleanPreferencesKey("performance_mode")
        val GPU_COMPOSITION = booleanPreferencesKey("gpu_composition")
        val KEYBOARD = stringPreferencesKey("keyboard_settings")
    }

    val settings: Flow<AppSettings> = context.settingsDataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            AppSettings(
                hubUrl = prefs[Keys.HUB_URL] ?: Config.HUB_URL,
                platform = prefs[Keys.PLATFORM],
                gameUrl = prefs[Keys.GAME_URL] ?: "",
                controlsEnabled = prefs[Keys.CONTROLS_ENABLED] ?: true,
                launchCommand = prefs[Keys.LAUNCH_COMMAND] ?: "",
                favoriteServers = prefs[Keys.FAVORITE_SERVERS] ?: emptySet(),
                resolution = prefs[Keys.RESOLUTION] ?: "960x540",
                gpuAcceleration = prefs[Keys.GPU_ACCELERATION] ?: true,
                language = prefs[Keys.LANGUAGE] ?: "system",
                russianKeyboard = prefs[Keys.RUSSIAN_KEYBOARD] ?: true,
                performanceMode = prefs[Keys.PERFORMANCE_MODE] ?: false,
                gpuComposition = prefs[Keys.GPU_COMPOSITION] ?: false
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

    suspend fun toggleFavorite(address: String) {
        context.settingsDataStore.edit { prefs ->
            val current = prefs[Keys.FAVORITE_SERVERS] ?: emptySet()
            prefs[Keys.FAVORITE_SERVERS] =
                if (current.contains(address)) current - address else current + address
        }
    }

    suspend fun setResolution(resolution: String) {
        context.settingsDataStore.edit { it[Keys.RESOLUTION] = resolution.trim() }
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

    /** Wipe every stored preference so the launcher falls back to its built-in defaults. */
    suspend fun resetToDefaults() {
        context.settingsDataStore.edit { it.clear() }
    }
}