package dev.spacestation14.launcher.data.repo

import dev.spacestation14.launcher.data.api.AuthApi
import dev.spacestation14.launcher.data.local.AuthStore
import dev.spacestation14.launcher.data.model.AuthResult
import dev.spacestation14.launcher.data.model.StoredAccount
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class AccountRepository(
    private val api: AuthApi,
    private val store: AuthStore
) {
    /** The account used for launching. */
    val account: Flow<StoredAccount?> = store.account

    /** Every account saved on this device. */
    val accounts: Flow<List<StoredAccount>> = store.state.map { it.accounts }

    suspend fun current(): StoredAccount? = store.current()

    suspend fun all(): List<StoredAccount> = store.all()

    suspend fun login(username: String, password: String, tfaCode: String? = null): AuthResult {
        val result = api.authenticate(username, password, tfaCode)
        if (result is AuthResult.Success) store.save(result.account)
        return result
    }

    /** Makes an already saved account the one used for launching. */
    suspend fun switchTo(userId: String) {
        store.switchTo(userId)
        validateAndRefresh()
    }

    /** Logs out and forgets the account currently used for launching. */
    suspend fun logout() {
        val account = store.current() ?: return
        // Forget it locally first so the list updates even if the server is unreachable.
        store.remove(account.userId)
        api.logout(account.token)
    }

    /** Logs out and forgets one specific account, leaving the others untouched. */
    suspend fun removeAccount(account: StoredAccount) {
        store.remove(account.userId)
        api.logout(account.token)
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
                    store.update(updated)
                    updated
                } else {
                    store.remove(account.userId)
                    null
                }
            }
        } catch (e: Exception) {
            account
        }
    }
}
