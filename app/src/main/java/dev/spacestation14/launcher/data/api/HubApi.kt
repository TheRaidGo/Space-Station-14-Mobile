package dev.spacestation14.launcher.data.api

import dev.spacestation14.launcher.data.model.HubServerListEntry
import dev.spacestation14.launcher.data.model.ServerInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class HubApi(
    private val http: OkHttpClient,
    private val json: Json
) {
    suspend fun getServers(hubUrl: String): List<HubServerListEntry> = withContext(Dispatchers.IO) {
        val base = hubUrl.trimEnd('/')
        val body = fetch("$base/api/servers")
        json.decodeFromString(ListSerializer(HubServerListEntry.serializer()), body)
    }

    suspend fun getServerInfo(hubUrl: String, address: String): ServerInfo = withContext(Dispatchers.IO) {
        val base = hubUrl.trimEnd('/')
        val encoded = URLEncoder.encode(address, "UTF-8")
        val body = fetch("$base/api/servers/info?url=$encoded")
        json.decodeFromString(ServerInfo.serializer(), body)
    }

    /**
     * Cancellable HTTP request. A blocking OkHttp `execute()` ignores coroutine cancellation
     * (including the server-info polling loop), so use the async callback API instead.
     */
    private suspend fun fetch(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .build()
        val call = http.newCall(request)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { runCatching { call.cancel() } }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { r ->
                        try {
                            if (!r.isSuccessful) throw IOException("HTTP ${r.code} for $url")
                            val body = r.body?.string() ?: throw IOException("Empty response from $url")
                            if (continuation.isActive) continuation.resume(body)
                        } catch (e: Exception) {
                            if (continuation.isActive) continuation.resumeWithException(e)
                        }
                    }
                }
            })
        }
    }
}