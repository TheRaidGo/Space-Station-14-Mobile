package dev.spacestation14.launcher.data.api

import dev.spacestation14.launcher.Config
import dev.spacestation14.launcher.data.model.ResolvedBuild
import dev.spacestation14.launcher.data.model.RobustVersionInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

class RobustApi(
    private val http: OkHttpClient,
    private val json: Json,
    private val cacheFile: File? = null
) {
    @Volatile
    private var cachedManifest: Map<String, RobustVersionInfo>? = null

    private val serializer =
        MapSerializer(String.serializer(), RobustVersionInfo.serializer())

    suspend fun manifest(force: Boolean = false): Map<String, RobustVersionInfo> =
        withContext(Dispatchers.IO) {
            if (!force) {
                cachedManifest?.let { return@withContext it }
                cacheFile?.takeIf { it.exists() }?.let { file ->
                    runCatching { json.decodeFromString(serializer, file.readText()) }
                        .onSuccess {
                            cachedManifest = it
                            return@withContext it
                        }
                }
            }

            val text = http.newCall(
                Request.Builder()
                    .url(Config.ROBUST_MANIFEST_URL)
                    .header("Accept", "application/json")
                    .build()
            ).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                response.body?.string() ?: throw IOException("Empty manifest")
            }

            val map = json.decodeFromString(serializer, text)
            cachedManifest = map
            cacheFile?.let { runCatching { it.writeText(text) } }
            map
        }

    suspend fun resolve(version: String, platforms: List<String>): ResolvedBuild? =
        withContext(Dispatchers.IO) {
            // The on-disk manifest cache can predate a newly published engine (or its redirect
            // target). If the cached copy cannot resolve the request, refresh it once from the
            // network before reporting the engine as unavailable.
            val cached = manifest()
            resolveFrom(cached, version, platforms)?.let { return@withContext it }
            val fresh = runCatching { manifest(force = true) }.getOrNull() ?: return@withContext null
            resolveFrom(fresh, version, platforms)
        }

    private fun resolveFrom(
        manifest: Map<String, RobustVersionInfo>,
        version: String,
        platforms: List<String>
    ): ResolvedBuild? {
        var current = version
        var info = manifest[current] ?: return null
        var guard = 0
        while (!info.redirect.isNullOrBlank() && guard++ < 16) {
            current = info.redirect!!
            info = manifest[current] ?: return null
        }

        for (platform in platforms) {
            val build = info.platforms[platform] ?: continue
            return ResolvedBuild(
                version = current,
                platform = platform,
                url = build.url,
                sha256 = build.sha256,
                insecure = info.insecure
            )
        }

        return null
    }

    suspend fun versions(): List<String> = manifest().keys.toList()
}