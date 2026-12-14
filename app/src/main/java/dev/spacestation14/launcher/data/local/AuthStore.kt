package dev.spacestation14.launcher.data.local

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.spacestation14.launcher.data.model.StoredAccount
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

private val Context.authDataStore by preferencesDataStore(name = "launcher_auth")

class AuthStore(
    private val context: Context,
    private val json: Json
) {
    private val accountKey = stringPreferencesKey("account")

    val account: Flow<StoredAccount?> = context.authDataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            prefs[accountKey]?.let { raw ->
                runCatching { json.decodeFromString(StoredAccount.serializer(), raw) }.getOrNull()
            }
        }

    suspend fun current(): StoredAccount? = account.first()

    suspend fun save(account: StoredAccount) {
        val raw = json.encodeToString(StoredAccount.serializer(), account)
        context.authDataStore.edit { it[accountKey] = raw }
    }

    suspend fun clear() {
        context.authDataStore.edit { it.remove(accountKey) }
    }
}