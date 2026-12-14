package dev.spacestation14.launcher.data.repo

import dev.spacestation14.launcher.data.api.AuthApi
import dev.spacestation14.launcher.data.local.AuthStore
import dev.spacestation14.launcher.data.model.AuthResult
import dev.spacestation14.launcher.data.model.StoredAccount
import kotlinx.coroutines.flow.Flow

class AccountRepository(
    private val api: AuthApi,
    private val store: AuthStore
) {
    val account: Flow<StoredAccount?> = store.account

    suspend fun current(): StoredAccount? = store.current()

    suspend fun login(username: String, password: String): AuthResult {
        val result = api.authenticate(username, password)
        if (result is AuthResult.Success) store.save(result.account)
        return result
    }

    suspend fun logout() {
        store.current()?.let { api.logout(it.token) }
        store.clear()
    }

    /**
     * Verifies the current token and silently refreshes it when needed.
     * Returns the (possibly refreshed) account, or null if it expired.
     */
    suspend fun validateAndRefresh(): StoredAccount? {
        val account = store.current() ?: return null

        return try {
            if (api.ping(account.token)) {
                account
            } else {
                val refreshed = api.refresh(account.token)
                if (refreshed != null) {
                    val updated = account.copy(token = refreshed.first, expireTime = refreshed.second)
                    store.save(updated)
                    updated
                } else {
                    store.clear()
                    null
                }
            }
        } catch (e: Exception) {
            account
        }
    }
}