package dev.spacestation14.launcher.data.local

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.spacestation14.launcher.data.model.StoredAccount
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private val Context.authDataStore by preferencesDataStore(name = "launcher_auth")

/** Every account saved on this device, plus which one is currently used for launching. */
data class StoredAccounts(
    val accounts: List<StoredAccount> = emptyList(),
    val activeId: String? = null
) {
    val active: StoredAccount?
        get() = accounts.firstOrNull { it.userId == activeId } ?: accounts.firstOrNull()
}

class AuthStore(
    private val context: Context,
    private val json: Json
) {
    private val accountsKey = stringPreferencesKey("accounts")
    private val activeKey = stringPreferencesKey("active_user_id")

    /** Single-account storage from older versions; read once, then migrated into [accountsKey]. */
    private val legacyAccountKey = stringPreferencesKey("account")

    private val serializer = ListSerializer(StoredAccount.serializer())

    val state: Flow<StoredAccounts> = context.authDataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs -> decode(prefs) }

    /** The account currently used for launching, or null when no account is saved. */
    val account: Flow<StoredAccount?> = state.map { it.active }

    suspend fun current(): StoredAccount? = state.first().active

    suspend fun all(): List<StoredAccount> = state.first().accounts

    /**
     * Adds the account (or replaces it by user id) and makes it the active one. Used both for a
     * fresh login and for silently refreshed tokens.
     */
    suspend fun save(account: StoredAccount) {
        context.authDataStore.edit { prefs ->
            val accounts = upsert(decode(prefs).accounts, account)
            write(prefs, accounts, account.userId)
        }
    }

    /** Stores a refreshed token without changing which account is active. */
    suspend fun update(account: StoredAccount) {
        context.authDataStore.edit { prefs ->
            val current = decode(prefs)
            write(prefs, upsert(current.accounts, account), current.activeId ?: account.userId)
        }
    }

    suspend fun switchTo(userId: String) {
        context.authDataStore.edit { prefs ->
            val current = decode(prefs)
            if (current.accounts.none { it.userId == userId }) return@edit
            write(prefs, current.accounts, userId)
        }
    }

    suspend fun remove(userId: String) {
        context.authDataStore.edit { prefs ->
            val current = decode(prefs)
            val accounts = current.accounts.filterNot { it.userId == userId }
            val activeId =
                if (current.activeId == userId) accounts.firstOrNull()?.userId else current.activeId
            write(prefs, accounts, activeId)
        }
    }

    suspend fun clear() {
        context.authDataStore.edit { prefs ->
            prefs.remove(accountsKey)
            prefs.remove(activeKey)
            prefs.remove(legacyAccountKey)
        }
    }

    private fun upsert(
        accounts: List<StoredAccount>,
        account: StoredAccount
    ): List<StoredAccount> = accounts.filterNot { it.userId == account.userId } + account

    private fun write(
        prefs: MutablePreferences,
        accounts: List<StoredAccount>,
        activeId: String?
    ) {
        if (accounts.isEmpty()) {
            prefs.remove(accountsKey)
        } else {
            prefs[accountsKey] = json.encodeToString(serializer, accounts)
        }
        if (activeId == null || accounts.none { it.userId == activeId }) {
            prefs.remove(activeKey)
        } else {
            prefs[activeKey] = activeId
        }
        prefs.remove(legacyAccountKey)
    }

    private fun decode(prefs: androidx.datastore.preferences.core.Preferences): StoredAccounts {
        val stored = prefs[accountsKey]
            ?.let { raw -> runCatching { json.decodeFromString(serializer, raw) }.getOrNull() }
            .orEmpty()
        // Migrate the old single-account value the first time the new list is read.
        val accounts = stored.ifEmpty {
            prefs[legacyAccountKey]
                ?.let { raw -> runCatching { json.decodeFromString(StoredAccount.serializer(), raw) }.getOrNull() }
                ?.let { listOf(it) }
                .orEmpty()
        }
        val activeId = prefs[activeKey] ?: accounts.firstOrNull()?.userId
        return StoredAccounts(accounts, activeId)
    }
}
