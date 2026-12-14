package dev.spacestation14.launcher.data.api

import dev.spacestation14.launcher.data.model.HubServerListEntry
import dev.spacestation14.launcher.data.model.ServerInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder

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

    private fun fetch(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .build()

        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $url")
            return response.body?.string() ?: throw IOException("Empty response from $url")
        }
    }
}