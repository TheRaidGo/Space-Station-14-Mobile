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

    suspend fun resolve(version: String, platform: String?): ResolvedBuild? {
        val platforms = buildList {
            if (!platform.isNullOrBlank()) add(platform)
            addAll(Config.preferredPlatforms)
        }.distinct()
        return robustApi.resolve(version, platforms)
    }

    suspend fun install(
        build: ResolvedBuild,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val dir = installDir(build.version, build.platform)
        if (dir.exists()) dir.deleteRecursively()
        if (!dir.mkdirs() && !dir.exists()) throw IOException("Could not create ${dir.path}")

        val archive = File(context.cacheDir, "engine-${build.version}-${build.platform}.zip")
        try {
            download(build, archive, onProgress)
            extract(archive, dir)
            File(dir, COMPLETE_MARKER).writeText(build.sha256)
        } finally {
            if (archive.exists()) archive.delete()
        }

        dir
    }

    private fun download(build: ResolvedBuild, destination: File, onProgress: (Long, Long) -> Unit) {
        val request = Request.Builder().url(build.url).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} while downloading engine")
            val body = response.body ?: throw IOException("Empty engine response")
            val total = body.contentLength()

            val digest = MessageDigest.getInstance("SHA-256")
            body.byteStream().use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = 0L
                    while (true) {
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
    }

    private fun extract(archive: File, targetDir: File) {
        val canonicalTarget = targetDir.canonicalFile
        ZipInputStream(BufferedInputStream(FileInputStream(archive))).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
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