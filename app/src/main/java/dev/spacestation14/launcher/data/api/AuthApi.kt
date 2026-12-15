package dev.spacestation14.launcher.data.api

import dev.spacestation14.launcher.Config
import dev.spacestation14.launcher.data.model.AuthDenyResponse
import dev.spacestation14.launcher.data.model.AuthRequest
import dev.spacestation14.launcher.data.model.AuthResponse
import dev.spacestation14.launcher.data.model.AuthResult
import dev.spacestation14.launcher.data.model.LogoutRequest
import dev.spacestation14.launcher.data.model.RefreshRequest
import dev.spacestation14.launcher.data.model.RefreshResponse
import dev.spacestation14.launcher.data.model.StoredAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

class AuthApi(
    private val http: OkHttpClient,
    private val json: Json
) {
    suspend fun authenticate(
        username: String,
        password: String,
        tfaCode: String? = null,
    ): AuthResult =
        withContext(Dispatchers.IO) {
            try {
                val payload = json.encodeToString(
                    AuthRequest.serializer(),
                    AuthRequest(
                        username = username,
                        password = password,
                        tfaCode = tfaCode?.trim()?.takeIf { it.isNotEmpty() }
                    )
                )
                val request = Request.Builder()
                    .url(Config.AUTH_URL + "api/auth/authenticate")
                    .post(payload.toRequestBody(JSON_MEDIA))
                    .build()

                http.newCall(request).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    when {
                        response.isSuccessful -> {
                            val r = json.decodeFromString(AuthResponse.serializer(), text)
                            AuthResult.Success(
                                StoredAccount(
                                    token = r.token,
                                    username = r.username,
                                    userId = r.userId,
                                    expireTime = r.expireTime
                                )
                            )
                        }

                        response.code == 401 -> {
                            val deny = runCatching {
                                json.decodeFromString(AuthDenyResponse.serializer(), text)
                            }.getOrNull()
                            AuthResult.Failure(
                                deny?.errors?.takeIf { it.isNotEmpty() }
                                    ?: listOf("Invalid username or password."),
                                deny?.code ?: "InvalidCredentials"
                            )
                        }

                        else -> AuthResult.Failure(
                            listOf("Authentication server returned HTTP ${response.code}."),
                            "UnknownError"
                        )
                    }
                }
            } catch (e: Exception) {
                AuthResult.Failure(
                    listOf(e.message ?: "Connection error to authentication server."),
                    "UnknownError"
                )
            }
        }

    /**
     * Refreshes the login token. Returns the new token and expiry, or null if the token expired.
     */
    suspend fun refresh(token: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        try {
            val payload = json.encodeToString(RefreshRequest.serializer(), RefreshRequest(token))
            val request = Request.Builder()
                .url(Config.AUTH_URL + "api/auth/refresh")
                .post(payload.toRequestBody(JSON_MEDIA))
                .build()

            http.newCall(request).execute().use { response ->
                if (response.code == 401) return@withContext null
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val text = response.body?.string().orEmpty()
                val r = json.decodeFromString(RefreshResponse.serializer(), text)
                r.newToken to r.expireTime
            }
        } catch (e: Exception) {
            null
        }
    }

    suspend fun ping(token: String): Boolean = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(Config.AUTH_URL + "api/auth/ping")
            .header("Authorization", "SS14Auth $token")
            .get()
            .build()

        http.newCall(request).execute().use { response ->
            when {
                response.isSuccessful -> true
                response.code == 401 -> false
                else -> throw IOException("HTTP ${response.code}")
            }
        }
    }

    suspend fun logout(token: String) = withContext(Dispatchers.IO) {
        try {
            val payload = json.encodeToString(LogoutRequest.serializer(), LogoutRequest(token))
            val request = Request.Builder()
                .url(Config.AUTH_URL + "api/auth/logout")
                .post(payload.toRequestBody(JSON_MEDIA))
                .build()
            http.newCall(request).execute().close()
        } catch (_: Exception) {
            // Token will simply expire on its own.
        }
    }
}