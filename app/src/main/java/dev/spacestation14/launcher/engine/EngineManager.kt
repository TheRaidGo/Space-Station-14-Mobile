package dev.spacestation14.launcher.engine

import android.content.Context
import dev.spacestation14.launcher.Config
import dev.spacestation14.launcher.data.api.RobustApi
import dev.spacestation14.launcher.data.model.ResolvedBuild
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipInputStream

class EngineManager(
    private val context: Context,
    private val http: OkHttpClient,
    private val robustApi: RobustApi
) {
    private val enginesDir: File
        get() = File(context.filesDir, "engines")

    fun installDir(version: String, platform: String): File = File(enginesDir, "$version/$platform")

    @Volatile private var activeCall: okhttp3.Call? = null

    fun cancelActive() {
        runCatching { activeCall?.cancel() }
    }

    fun clearAll() {
        enginesDir.deleteRecursively()
    }

    fun isInstalled(version: String, platform: String): Boolean =
        File(installDir(version, platform), COMPLETE_MARKER).exists()

    fun installedBuilds(): List<String> =
        enginesDir.listFiles().orEmpty()
            .filter { it.isDirectory }
            .flatMap { versionDir ->
                versionDir.listFiles().orEmpty()
                    .filter { it.isDirectory && File(it, COMPLETE_MARKER).exists() }
                    .map { "${versionDir.name}/${it.name}" }
            }

    /** Removes one downloaded engine build ("version/platform"); returns true if it was deleted. */
    fun deleteBuild(build: String): Boolean {
        val parts = build.split('/', limit = 2)
        if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank() ||
            parts[0] == "." || parts[1] == "." || parts[0] == ".." || parts[1] == ".."
        ) return false
        val root = enginesDir.canonicalFile
        val dir = installDir(parts[0], parts[1]).canonicalFile
        if (!dir.path.startsWith(root.path + File.separator)) return false
        val removed = dir.deleteRecursively()
        val versionDir = dir.parentFile
        if (removed && versionDir != null && versionDir.list()?.isEmpty() == true) versionDir.delete()
        return removed
    }

    suspend fun resolve(version: String, platform: String?): ResolvedBuild? {
        val platforms = buildList {
            if (!platform.isNullOrBlank()) add(platform)
            addAll(Config.preferredPlatforms)
        }.distinct()
        return robustApi.resolve(version, platforms)
    }

    suspend fun install(
        build: ResolvedBuild,
        isCancelled: () -> Boolean = { false },
        onProgress: (downloaded: Long, total: Long) -> Unit
    ): File = withContext(Dispatchers.IO) {
        if (isCancelled()) throw IOException("Cancelled by user")
        val dir = installDir(build.version, build.platform)
        if (dir.exists()) dir.deleteRecursively()
        if (!dir.mkdirs() && !dir.exists()) throw IOException("Could not create ${dir.path}")

        val archive = File(context.cacheDir, "engine-${build.version}-${build.platform}.zip")
        try {
            download(build, archive, onProgress, isCancelled)
            extract(archive, dir, isCancelled)
            if (isCancelled()) throw IOException("Cancelled by user")
            File(dir, COMPLETE_MARKER).writeText(build.sha256)
        } catch (e: Exception) {
            if (isCancelled()) {
                runCatching { dir.deleteRecursively() }
                throw IOException("Cancelled by user", e)
            }
            throw e
        } finally {
            if (archive.exists()) archive.delete()
        }

        dir
    }

    private fun download(
        build: ResolvedBuild,
        destination: File,
        onProgress: (Long, Long) -> Unit,
        isCancelled: () -> Boolean
    ) {
        if (isCancelled()) throw IOException("Cancelled by user")
        val request = Request.Builder().url(build.url).build()
        val call = http.newCall(request)
        activeCall = call
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code} while downloading engine")
                val body = response.body ?: throw IOException("Empty engine response")
                val total = body.contentLength()

                val digest = MessageDigest.getInstance("SHA-256")
                body.byteStream().use { input ->
                    FileOutputStream(destination).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var downloaded = 0L
                        while (true) {
                            if (isCancelled()) throw IOException("Cancelled by user")
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloaded += read
                            onProgress(downloaded, total)
                        }
                        output.flush()
                    }
                }

                val actual = digest.digest().joinToString("") { "%02X".format(it) }
                if (!actual.equals(build.sha256, ignoreCase = true)) {
                    destination.delete()
                    throw IOException("Checksum mismatch: expected ${build.sha256}, got $actual")
                }
            }
        } finally {
            if (activeCall === call) activeCall = null
        }
    }

    private fun extract(archive: File, targetDir: File, isCancelled: () -> Boolean) {
        val canonicalTarget = targetDir.canonicalFile
        ZipInputStream(BufferedInputStream(FileInputStream(archive))).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (isCancelled()) throw IOException("Cancelled by user")
                val outFile = File(targetDir, entry.name)
                if (!outFile.canonicalPath.startsWith(canonicalTarget.path + File.separator)) {
                    throw IOException("Blocked zip entry outside target directory: ${entry.name}")
                }

                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { output -> zip.copyTo(output) }
                }

                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
    }

    private companion object {
        const val COMPLETE_MARKER = ".complete"
    }
}