package dev.spacestation14.launcher.linux

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Paths
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

class LinuxEnvironment(
    private val context: Context,
    private val http: OkHttpClient
) {
    private val baseDir = File(context.filesDir, "linux")
    val rootfsDir = File(baseDir, "rootfs")
    private val prootDir = File(baseDir, "proot")
    private val tmpDir = File(baseDir, "tmp")
    private val downloadsDir = File(baseDir, "downloads")

    private val contentHttp = http.newBuilder()
        .callTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
        .readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    private val prootBinary: File get() = File(prootDir, "proot")

    private val prootLoader: String
        get() = File(context.applicationInfo.nativeLibraryDir, "libproot-loader.so").absolutePath

    @Volatile private var vncProcess: Process? = null
    @Volatile private var gameProcess: Process? = null
    @Volatile private var activeContentCall: okhttp3.Call? = null
    @Volatile var cancelRequested: Boolean = false
        private set

    /** True while a game client process is alive. */
    val isGameRunning: Boolean get() = gameProcess?.isAlive == true

    /** Forcibly stops the running game client (used when switching servers). */
    fun killGame() {
        runCatching { gameProcess?.destroyForcibly() }
        gameProcess = null
    }

    fun resetCancel() {
        cancelRequested = false
    }

    fun requestCancel() {
        cancelRequested = true
        runCatching { activeContentCall?.cancel() }
        runCatching { vncProcess?.destroyForcibly() }
        vncProcess = null
    }

    fun clearContent() {
        runCatching { File(rootfsDir, "root/.ss14-blobs").deleteRecursively() }
        runCatching { File(rootfsDir, "root/ss14").deleteRecursively() }
        runCatching { File(tmpDir, "ss14_content.zst").delete() }
        runCatching { File(tmpDir, "ss14_content.raw").delete() }
    }

    fun isProotInstalled(): Boolean = prootBinary.exists()

    fun isRootfsInstalled(): Boolean =
        File(rootfsDir, ".distro-installed").exists() &&
            (File(rootfsDir, "bin/bash").exists() || File(rootfsDir, "usr/bin/bash").exists())

    fun installedDistro(): String? =
        File(rootfsDir, ".distro").takeIf { it.exists() }?.readText()?.trim()?.ifBlank { null }

    fun isReady(): Boolean = isProotInstalled() && isRootfsInstalled()

    suspend fun installProot(onLine: (String) -> Unit) = withContext(Dispatchers.IO) {
        prootDir.mkdirs()
        onLine("Установка proot…")
        copyAsset("linux/proot", File(prootDir, "proot"))
        copyAsset("linux/libtalloc.so.2", File(prootDir, "libtalloc.so.2"))
        copyAsset("linux/libandroid-shmem.so", File(prootDir, "libandroid-shmem.so"))
        File(prootDir, "proot").setExecutable(true, false)
        if (!prootBinary.exists()) throw IOException("Не удалось распаковать proot")
        onLine("proot установлен: ${prootBinary.absolutePath}")
    }

    suspend fun installDistro(
        distro: DistroKind,
        force: Boolean,
        onProgress: (Long, Long) -> Unit,
        onLine: (String) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (!force && isRootfsInstalled() && installedDistro() == distro.name) {
            onLine("Rootfs уже установлен (${distro.displayName})")
            return@withContext
        }

        downloadsDir.mkdirs()
        tmpDir.mkdirs()

        if (rootfsDir.exists()) {
            onLine("Удаление старого rootfs…")
            rootfsDir.deleteRecursively()
        }
        rootfsDir.mkdirs()

        val archive = File(downloadsDir, "${distro.name}.tar.gz")
        val part = File(downloadsDir, "${distro.name}.tar.gz.part")
        if (part.exists()) part.delete()
        onLine("Скачивание ${distro.displayName} (~${distro.approxSizeMb} МБ)…")
        download(distro.url, part, onProgress)
        if (archive.exists()) archive.delete()
        if (!part.renameTo(archive)) throw IOException("Не удалось переименовать архив")

        onLine("Распаковка rootfs (может занять несколько минут)…")
        extractTarGz(archive, rootfsDir)
        archive.delete()

        postRootfsConfig(distro, onLine)
        onLine("Rootfs готов.")
    }

    private val packagesMarker: File get() = File(rootfsDir, ".packages-installed")

    suspend fun installPackages(distro: DistroKind, onLine: (String) -> Unit) =
        withContext(Dispatchers.IO) {
            if (packagesMarker.exists()) {
                onLine("Пакеты уже установлены — пропуск apt.")
                return@withContext
            }
            onLine("apt-get update…")
            val update = exec(listOf("/usr/bin/apt-get", "update", "-y"), onLine)
            if (update != 0) onLine("Предупреждение: apt-get update завершился с кодом $update")

            onLine("Установка пакетов (graphics/audio/x11)…")
            val install = exec(
                listOf(
                    "/usr/bin/apt-get", "install", "-y", "--no-install-recommends"
                ) + APT_PACKAGES,
                onLine
            )
            if (install != 0) throw IOException("apt-get install завершился с кодом $install")
            packagesMarker.writeText(distro.name)
            onLine("Пакеты установлены.")
        }

    suspend fun configureGpu(gpu: GpuInfo, onLine: (String) -> Unit) = withContext(Dispatchers.IO) {
        val env = gpuEnv(gpu)
        val script = buildString {
            appendLine("# generated by SS14 Launcher")
            env.forEach { (key, value) -> appendLine("export $key=\"$value\"") }
        }
        val profileDir = File(rootfsDir, "etc/profile.d")
        profileDir.mkdirs()
        File(profileDir, "ss14-gpu.sh").writeText(script)
        onLine("GPU: ${gpu.vendor} (${gpu.driver.name}), renderer=${gpu.renderer ?: "n/a"}")
        env.forEach { (key, value) -> onLine("  $key=$value") }
    }

    fun gpuEnv(gpu: GpuInfo): Map<String, String> {
        val env = mutableMapOf("MESA_NO_ERROR" to "1")

        when (gpu.driver) {
            GpuDriver.TURNIP_ZINK -> {
                env["GALLIUM_DRIVER"] = "zink"
                env["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
                env["MESA_GL_VERSION_OVERRIDE"] = "4.5"
                env["MESA_GLSL_VERSION_OVERRIDE"] = "450"
                findIcd(listOf("freedreno", "turnip"))?.let { env["VK_ICD_FILENAMES"] = it }
            }

            GpuDriver.PANVK_ZINK -> {
                val panvkIcd = findIcd(listOf("panfrost", "panvk"))
                if (panvkIcd != null) {
                    env["GALLIUM_DRIVER"] = "zink"
                    env["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
                    env["VK_ICD_FILENAMES"] = panvkIcd
                } else {
                    env["GALLIUM_DRIVER"] = "panfrost"
                    env["MESA_LOADER_DRIVER_OVERRIDE"] = "panfrost"
                }
            }

            GpuDriver.SOFTWARE -> {
                env["GALLIUM_DRIVER"] = "llvmpipe"
                env["LIBGL_ALWAYS_SOFTWARE"] = "1"
            }
        }
        return env
    }

    private fun rootFile(path: String): File = File(rootfsDir, path.trimStart('/'))

    suspend fun ensureGpuStack(onLine: (String) -> Unit): Boolean = withContext(Dispatchers.IO) {
        val marker = rootFile("$GPU_MESA_PREFIX/bundle.ok")
        val icdLib = rootFile(GPU_ICD_LIB)
        val spirvLib = rootFile(GPU_SPIRV_LIB)
        val eglLib = rootFile(GPU_EGL_LIB)
        val wlClient = rootFile(GPU_WAYLAND_CLIENT)
        if (marker.exists() && icdLib.exists() && spirvLib.exists() && eglLib.exists() && wlClient.exists()) {
            onLine("GPU-стек уже установлен.")
            return@withContext true
        }
        onLine("Установка GPU-стека (Mesa Zink + PanVK-kbase)…")
        runCatching {
            icdLib.parentFile?.mkdirs()
            copyAsset("mesa/libvulkan_panfrost.so", icdLib)
            copyAsset("mesa/libSPIRV-Tools.so", spirvLib)
            copyAsset("mesa/libwayland-client.so.0", wlClient)
            copyAsset("mesa/libwayland-cursor.so.0", rootFile(GPU_WAYLAND_CURSOR))
            copyAsset("mesa/libwayland-egl.so.1", rootFile(GPU_WAYLAND_EGL))
            icdLib.setExecutable(true, false)
            spirvLib.setExecutable(true, false)

            val icdJson = """{"file_format_version":"1.0.1","ICD":{"library_path":"$GPU_ICD_LIB","api_version":"$GPU_API_VERSION"}}"""
            rootFile(GPU_ICD_JSON).let { it.parentFile?.mkdirs(); it.writeText(icdJson) }
            val eglJson = """{"file_format_version":"1.0.0","ICD":{"library_path":"$GPU_EGL_LIB"}}"""
            rootFile(GPU_EGL_JSON).let { it.parentFile?.mkdirs(); it.writeText(eglJson) }

            val bundleTar = File(tmpDir, "mesa-zink.tar.xz")
            copyAsset("mesa/mesa-zink.tar.xz", bundleTar)
            val code = exec(
                listOf("/bin/sh", "-c", "tar -xJf /tmp/mesa-zink.tar.xz -C / && rm -f /tmp/mesa-zink.tar.xz"),
                onLine,
                fakeRoot = false
            )
            if (code != 0) onLine("GPU: распаковка Mesa завершилась с кодом $code")
        }.onFailure { onLine("GPU: ошибка установки — ${it.message}") }

        if (icdLib.exists() && spirvLib.exists() && eglLib.exists() && wlClient.exists()) {
            marker.writeText("ok")
            onLine("GPU-стек установлен: PanVK ${GPU_API_VERSION}, Zink.")
            true
        } else {
            onLine("GPU: не удалось установить драйверы, будет программный рендер.")
            false
        }
    }

    /** Host-side path of the PCM FIFO that the guest PulseAudio pipe-sink writes to. */
    val audioFifo: File get() = File(tmpDir, "ss14-audio.fifo")

    @Volatile private var pulseStarted = false
    private val audioScope =
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    /**
     * Starts the userspace audio path off the critical launch path, exactly like
     * omalauncher: PulseAudio in the guest renders into a raw PCM FIFO via
     * module-pipe-sink; AudioBridge copies that FIFO into an AudioTrack. PulseAudio
     * runs on its own coroutine (with restart backoff) so the game never waits on it.
     */
    fun startAudio(onLine: (String) -> Unit) {
        File(tmpDir, "xdg/pulse").mkdirs()
        File(tmpDir, "pulse.pa").writeText(
            """
            load-module module-native-protocol-unix auth-anonymous=1 socket=/tmp/xdg/pulse/native
            load-module module-pipe-sink file=/tmp/ss14-audio.fifo format=s16le rate=48000 channels=2 sink_name=android sink_properties=device.description=Android
            load-module module-suspend-on-idle timeout=1
            set-default-sink android
            """.trimIndent() + "\n"
        )
        if (pulseStarted) return
        pulseStarted = true
        audioScope.launch {
            if (!rootFile("/usr/bin/pulseaudio").exists()) {
                onLine("Аудио: установка PulseAudio…")
                runCatching {
                    exec(
                        listOf(
                            "/bin/sh", "-lc",
                            "PATH=/usr/sbin:/usr/bin:/sbin:/bin DEBIAN_FRONTEND=noninteractive " +
                                "apt-get install -y --no-install-recommends pulseaudio"
                        ),
                        onLine
                    )
                }
            }
            var backoff = 1000L
            while (true) {
                if (!isReady()) {
                    kotlinx.coroutines.delay(1000)
                    continue
                }
                runCatching {
                    exec(
                        listOf(
                            "/bin/sh", "-c",
                            "mkdir -p /tmp/xdg/pulse && chmod 700 /tmp/xdg/pulse; " +
                                "[ -p /tmp/ss14-audio.fifo ] || mkfifo -m 666 /tmp/ss14-audio.fifo; " +
                                "exec pulseaudio -n -F /tmp/pulse.pa --daemonize=no --use-pid-file=no " +
                                "--exit-idle-time=-1 --disable-shm=yes >/tmp/pulse.log 2>&1"
                        ),
                        onLine,
                        mapOf("XDG_RUNTIME_DIR" to "/tmp/xdg", "PULSE_RUNTIME_PATH" to "/tmp/xdg/pulse"),
                        fakeRoot = false
                    )
                }
                kotlinx.coroutines.delay(backoff)
                backoff = (backoff * 2).coerceAtMost(60_000L)
            }
        }
    }

    suspend fun launch(
        commandLine: String,
        display: String,
        connectUri: String,
        onLine: (String) -> Unit,
        authToken: String? = null,
        authPubKey: String? = null,
        authServer: String? = null,
        authUserId: String? = null,
        username: String? = null,
        resolution: String = "960x540",
        wayland: Boolean = false,
        gpuAccel: Boolean = false,
        audio: Boolean = false
    ): Int = withContext(Dispatchers.IO) {
        val prelude = if (wayland) {
            "mkdir -p /tmp/xdg; chmod 700 /tmp/xdg; "
        } else {
            "mkdir -p /tmp/.X11-unix; " +
                "pkill -x x11vnc >/dev/null 2>&1; pkill -x Xvfb >/dev/null 2>&1; sleep 0.5; " +
                "(Xvfb $display -screen 0 ${resolution}x24 -nolisten tcp >/tmp/xvfb.log 2>&1 &); sleep 1; "
        }
        var command = prelude + commandLine.replace("{connect}", shQuote(connectUri))
        username?.takeIf { it.isNotBlank() }?.let { command += " --username ${shQuote(it)}" }
        val extra = mutableMapOf<String, String>()
        extra["DOTNET_ROLL_FORWARD"] = "LatestMajor"
        extra["DOTNET_CLI_TELEMETRY_OPTOUT"] = "1"
        extra["SDL_AUDIODRIVER"] = "dummy"
        extra["ALSOFT_DRIVERS"] = if (audio) "pulse" else "null"
        if (audio) extra["PULSE_SERVER"] = "unix:/tmp/xdg/pulse/native"
        if (wayland) {
            extra["XDG_RUNTIME_DIR"] = "/tmp/xdg"
            extra["WAYLAND_DISPLAY"] = "wayland-0"
            extra["SDL_VIDEODRIVER"] = "wayland"
        } else {
            extra["DISPLAY"] = display
        }
        if (wayland && gpuAccel) {
            extra["LIBGL_ALWAYS_SOFTWARE"] = "0"
            extra["GALLIUM_DRIVER"] = "zink"
            extra["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
            extra["MESA_VK_WSI_DEBUG"] = "sw"
            extra["LIBGL_DRIVERS_PATH"] = "$GPU_MESA_PREFIX/lib/dri"
            extra["__EGL_VENDOR_LIBRARY_FILENAMES"] = GPU_EGL_JSON
            extra["VK_ICD_FILENAMES"] = GPU_ICD_JSON
            extra["VK_DRIVER_FILES"] = GPU_ICD_JSON
            extra["LD_LIBRARY_PATH"] = "$GPU_MESA_PREFIX/lib:/usr/local/lib64"
        } else {
            extra["LIBGL_ALWAYS_SOFTWARE"] = "1"
            extra["GALLIUM_DRIVER"] = "llvmpipe"
            extra["MESA_GL_VERSION_OVERRIDE"] = "4.5"
            extra["MESA_GLSL_VERSION_OVERRIDE"] = "450"
        }
        authToken?.takeIf { it.isNotBlank() }?.let { extra["ROBUST_AUTH_TOKEN"] = it }
        authPubKey?.takeIf { it.isNotBlank() }?.let { extra["ROBUST_AUTH_PUBKEY"] = it }
        authServer?.takeIf { it.isNotBlank() }?.let { extra["ROBUST_AUTH_SERVER"] = it }
        authUserId?.takeIf { it.isNotBlank() }?.let { extra["ROBUST_AUTH_USERID"] = it }

        val profileDir = File(rootfsDir, "etc/profile.d")
        profileDir.mkdirs()
        File(profileDir, "ss14-gpu.sh").writeText(
            buildString {
                appendLine("# generated by SS14 Launcher (launch)")
                extra.forEach { (key, value) -> appendLine("export $key=\"$value\"") }
            }
        )

        onLine("Запуск: $command")
        exec(listOf("/bin/sh", "-c", command), onLine, extra, fakeRoot = !wayland, trackGame = true)
    }

    suspend fun ensureKeymap(onLine: (String) -> Unit): String? = withContext(Dispatchers.IO) {
        val out = File(tmpDir, "ss14-keymap.xkb")
        if (!out.exists() || out.length() < 100) {
            val code = exec(
                listOf(
                    "/bin/sh", "-c",
                    "xkbcli compile-keymap --layout us > /tmp/ss14-keymap.xkb 2>/tmp/xkb.err"
                ),
                onLine
            )
            if (code != 0 || !out.exists()) {
                onLine("keymap: xkbcli failed (code $code)")
                return@withContext null
            }
        }
        out.absolutePath
    }

    suspend fun ensureVnc(display: String, onLine: (String) -> Unit) = withContext(Dispatchers.IO) {
        if (vncProcess?.isAlive == true) {
            onLine("x11vnc уже запущен на :5900.")
            return@withContext
        }
        if (!isReady()) throw IOException("Linux-окружение не установлено")
        val cmd = buildProotCommand(
            listOf(
                "/usr/bin/x11vnc", "-display", display,
                "-rfbport", "5900", "-nopw", "-forever", "-shared",
                "-noshm", "-no6", "-noxdamage", "-nocursor",
                "-o", "/tmp/x11vnc.log"
            ),
            emptyMap(),
            true
        )
        val pb = ProcessBuilder(cmd)
        pb.redirectErrorStream(true)
        pb.environment().apply {
            put("LD_LIBRARY_PATH", prootDir.absolutePath)
            put("PROOT_TMP_DIR", tmpDir.absolutePath)
            put("PROOT_NO_SECCOMP", "1")
            put("PROOT_LOADER", prootLoader)
            put("TMPDIR", tmpDir.absolutePath)
        }
        val process = pb.start()
        vncProcess = process
        Thread {
            runCatching {
                process.inputStream.bufferedReader().forEachLine { line ->
                    Log.i("SS14Linux", "x11vnc: $line")
                }
            }
        }.apply { isDaemon = true }.start()
        onLine("x11vnc запущен на :5900.")
    }

    suspend fun prepareClient(
        engineDir: File,
        manifestUrl: String?,
        manifestDownloadUrl: String?,
        contentHash: String?,
        contentUrl: String?,
        onProgress: (Long, Long) -> Unit,
        onLine: (String) -> Unit
    ): String {
        syncClient(engineDir, manifestUrl, manifestDownloadUrl, contentHash, contentUrl, onProgress, onLine)
        ensureSdl3(onLine)
        ensureDotnet(onLine)
        return "cd /root/ss14 && /opt/dotnet/dotnet Robust.Client.dll"
    }

    suspend fun syncClient(
        engineDir: File,
        manifestUrl: String?,
        manifestDownloadUrl: String?,
        contentHash: String?,
        contentUrl: String?,
        onProgress: (Long, Long) -> Unit,
        onLine: (String) -> Unit
    ) = withContext(Dispatchers.IO) {
        val clientDir = File(rootfsDir, "root/ss14")
        clientDir.mkdirs()
        val resources = File(clientDir, "Resources")
        val marker = File(clientDir, ".content-hash")
        // v3: a v2 marker may have been written by builds that numbered manifest entries after
        // dropping .pdb, so their blobs were fetched for the wrong indices.
        val hash = "v3:" + contentHash?.trim().orEmpty().ifBlank { "manifest" }
        val haveContent = marker.exists() &&
            marker.readText().trim().equals(hash, ignoreCase = true) &&
            File(resources, "Assemblies/Content.Client.dll").exists() &&
            isValidResourceManifest(File(resources, "manifest.yml"))

        if (!haveContent) {
            onLine("Очистка контента для переустановки…")
            resources.deleteRecursively()
            File(rootfsDir, "root/.ss14-blobs").deleteRecursively()
        }

        onLine("Синхронизация движка в /root/ss14…")
        engineDir.copyRecursively(clientDir, overwrite = true)

        val useZip = !contentUrl.isNullOrBlank()
        val useManifest = !manifestUrl.isNullOrBlank() && !manifestDownloadUrl.isNullOrBlank()
        if (haveContent) {
            onLine("Контент уже установлен ($hash).")
        } else if (useZip) {
            downloadsDir.mkdirs()
            val zip = File(downloadsDir, "content.zip")
            var ok = false
            try {
                onLine("Скачивание контента сервера (zip)…")
                download(contentUrl!!, zip, onProgress)
                onLine("Распаковка контента…")
                extractZip(zip, clientDir)
                marker.writeText(hash)
                ok = true
            } catch (e: Exception) {
                if (cancelRequested) throw IOException("Отменено пользователем")
                onLine("Zip-контент не удался: ${e.message}")
            } finally {
                runCatching { zip.delete() }
            }
            if (!ok) {
                if (useManifest) {
                    onLine("Пробую манифест-протокол…")
                    downloadViaManifest(resources, manifestUrl!!, manifestDownloadUrl!!, onProgress, onLine)
                    marker.writeText(hash)
                } else {
                    throw IOException("Не удалось скачать контент сервера")
                }
            }
        } else if (useManifest) {
            downloadViaManifest(resources, manifestUrl!!, manifestDownloadUrl!!, onProgress, onLine)
            marker.writeText(hash)
        } else {
            onLine("Контент не указан — клиент загрузит его при подключении.")
        }

        // A wrong manifest.yml is what made the client abort with exit 134 and leave a black window.
        val manifest = File(resources, "manifest.yml")
        if (manifest.exists() && !isValidResourceManifest(manifest)) {
            throw IOException(
                "Контент сервера загружен некорректно: Resources/manifest.yml не является YAML-объектом. " +
                    "Скорее всего, сервер обновился во время загрузки — запустите ещё раз."
            )
        }
    }

    /**
     * Robust's client reads /manifest.yml as a YAML mapping. A JSON/YAML list (the shape of a
     * command-permissions file) makes it throw before the first frame, so treat that as broken content.
     */
    private fun isValidResourceManifest(file: File): Boolean {
        if (!file.isFile || file.length() !in 1..(4L * 1024 * 1024)) return false
        val first = runCatching {
            file.useLines { lines -> lines.firstOrNull { it.isNotBlank() } }
        }.getOrNull()?.trimStart() ?: return false
        return first.isNotEmpty() && !first.startsWith("-") && first.contains(':')
    }

    private suspend fun downloadViaManifest(
        resources: File,
        manifestUrl: String,
        manifestDownloadUrl: String,
        onProgress: (Long, Long) -> Unit,
        onLine: (String) -> Unit
    ) {
        try {
            val blobDir = File(rootfsDir, "root/.ss14-blobs")
            blobDir.mkdirs()
            val hashToPaths = ensureBlobs(blobDir, manifestUrl, manifestDownloadUrl, onProgress, onLine)
            materializeBlobs(blobDir, resources, hashToPaths, onLine)
        } catch (e: Exception) {
            if (cancelRequested) throw IOException("Отменено пользователем")
            onLine("Не удалось скачать контент: ${e.message}")
            throw IOException("Не удалось скачать контент сервера: ${e.message}")
        }
    }

    private suspend fun ensureBlobs(
        blobDir: File,
        manifestUrl: String,
        manifestDownloadUrl: String,
        onProgress: (Long, Long) -> Unit,
        onLine: (String) -> Unit
    ): Map<String, List<String>> = withContext(Dispatchers.IO) {
        onLine("Загрузка манифеста контента…")
        val manifestText = contentHttp.newCall(Request.Builder().url(manifestUrl).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} при скачивании манифеста")
            resp.body?.string() ?: throw IOException("Пустой манифест контента")
        }
        val lines = manifestText.lineSequence().toList()
        if (lines.firstOrNull()?.trim() != "Robust Content Manifest 1")
            throw IOException("Неизвестный формат манифеста контента")

        // The download protocol's index is the line position in the full manifest after the header —
        // .pdb lines included. Dropping .pdb before numbering shifts every later index, so the
        // server returns a different file for it. Keep the raw index and only skip .pdb downloads.
        val entries = ArrayList<ManifestEntry>()
        lines.drop(1).forEachIndexed { index, line ->
            if (line.isBlank()) return@forEachIndexed
            val sep = line.indexOf(' ')
            if (sep <= 0) return@forEachIndexed
            val hash = line.substring(0, sep)
            val path = line.substring(sep + 1).trim()
            if (path.isNotEmpty() && !path.endsWith(".pdb", ignoreCase = true)) {
                entries.add(ManifestEntry(index, hash, path))
            }
        }
        if (entries.isEmpty()) throw IOException("Манифест контента пуст")

        val hashToPaths = LinkedHashMap<String, MutableList<String>>()
        for (entry in entries) hashToPaths.getOrPut(entry.hash) { ArrayList() }.add(entry.path)

        // Request blobs in manifest (ascending index) order: the server streams them back in that
        // order, so arbitrary HashMap order would pair data with the wrong hash.
        val seen = HashSet<String>()
        val todoHashes = ArrayList<String>()
        val todoIndices = ArrayList<Int>()
        for (entry in entries) {
            if (seen.add(entry.hash) && !hasBlob(blobDir, entry.hash)) {
                todoHashes.add(entry.hash)
                todoIndices.add(entry.index)
            }
        }

        onLine("Файлов: ${entries.size}, блобов: ${hashToPaths.size}, не хватает: ${todoHashes.size}.")
        if (todoHashes.isEmpty()) {
            onLine("Все блобы уже на диске — скачивание не нужно.")
        } else {
            downloadMissingBlobs(blobDir, manifestDownloadUrl, todoHashes, todoIndices, onProgress, onLine)
        }
        decompressBlobs(blobDir, onLine)
        hashToPaths
    }

    private suspend fun downloadMissingBlobs(
        blobDir: File,
        manifestDownloadUrl: String,
        todoHashes: List<String>,
        todoIndices: List<Int>,
        onProgress: (Long, Long) -> Unit,
        onLine: (String) -> Unit
    ) = withContext(Dispatchers.IO) {
        val bodyBytes = ByteArray(todoIndices.size * 4)
        val bb = ByteBuffer.wrap(bodyBytes).order(ByteOrder.LITTLE_ENDIAN)
        todoIndices.forEach { bb.putInt(it) }
        val media = "application/octet-stream".toMediaType()
        val request = Request.Builder()
            .url(manifestDownloadUrl)
            .header("X-Robust-Download-Protocol", "1")
            .header("Accept-Encoding", "identity")
            .post(bodyBytes.toRequestBody(media))
            .build()

        var totalBytes = 0L
        val call = contentHttp.newCall(request)
        activeContentCall = call
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} при скачивании контента")
                if (resp.header("Content-Encoding")?.contains("zstd") == true)
                    throw IOException("Неожиданное потоковое zstd-сжатие ответа")
                val data = DataInputStream(BufferedInputStream(resp.body?.byteStream()!!, 1 shl 20))
                val flags = data.readIntLe()
                val preCompressed = (flags and 1) != 0
                onLine("Протокол контента: flags=$flags preCompressed=$preCompressed")

                for (k in todoHashes.indices) {
                    if (cancelRequested) throw IOException("Отменено пользователем")
                    val hash = todoHashes[k]
                    val length = data.readIntLe().toLong()
                    val compLen = if (preCompressed) data.readIntLe().toLong() else 0L
                    val storeRaw = !preCompressed || compLen == 0L
                    val target = if (storeRaw) File(blobDir, hash) else File(blobDir, "$hash.zst")
                    val part = File(blobDir, target.name + ".part")
                    FileOutputStream(part).use { out ->
                        copyN(data, out, if (storeRaw) length else compLen)
                    }
                    target.delete()
                    part.renameTo(target)

                    totalBytes += length
                    if (k % 128 == 0 || k == todoHashes.size - 1) {
                        onProgress(totalBytes, 0L)
                        if (k % 512 == 0) onLine("Скачано: ${k + 1}/${todoHashes.size}, ${totalBytes / (1024 * 1024)} МБ")
                    }
                }
            }
        } finally {
            if (activeContentCall === call) activeContentCall = null
        }
        onLine("Скачивание завершено: ~${totalBytes / (1024 * 1024)} МБ.")
    }

    private suspend fun decompressBlobs(blobDir: File, onLine: (String) -> Unit) = withContext(Dispatchers.IO) {
        val zstCount = blobDir.listFiles { f -> f.name.endsWith(".zst") }?.size ?: 0
        if (zstCount == 0) return@withContext
        onLine("Распаковка $zstCount блобов (zstd, параллельно)…")
        val code = exec(
            listOf(
                "/bin/sh", "-c",
                "cd /root/.ss14-blobs && find . -maxdepth 1 -type f -name '*.zst' -print0 | " +
                    "xargs -0 -r -n 64 -P 8 zstd -d -T1 --rm -f -q"
            ),
            onLine
        )
        if (code != 0) throw IOException("zstd завершился с кодом $code")
    }

    private fun materializeBlobs(
        blobDir: File,
        resources: File,
        hashToPaths: Map<String, List<String>>,
        onLine: (String) -> Unit
    ) {
        val total = hashToPaths.values.sumOf { it.size }
        onLine("Материализация $total файлов из кэша…")
        var done = 0
        for ((hash, paths) in hashToPaths) {
            val blob = File(blobDir, hash)
            if (!blob.exists()) throw IOException("Нет блоба $hash")
            for (p in paths) {
                val target = safeChild(resources, p)
                if (target.exists() && target.length() == blob.length()) {
                    done++
                    continue
                }
                target.parentFile?.mkdirs()
                if (target.exists()) target.delete()
                try {
                    Files.createLink(target.toPath(), blob.toPath())
                } catch (e: Exception) {
                    blob.copyTo(target, overwrite = true)
                }
                done++
            }
            if (done / 2000 != (done - paths.size) / 2000) onLine("Материализация: $done/$total")
        }
    }

    private fun hasBlob(blobDir: File, hash: String): Boolean =
        File(blobDir, hash).exists() || File(blobDir, "$hash.zst").exists()

    private fun copyN(input: java.io.InputStream, output: java.io.OutputStream, count: Long) {
        val buf = ByteArray(64 * 1024)
        var remaining = count
        while (remaining > 0) {
            val toRead = minOf(remaining, buf.size.toLong()).toInt()
            val n = input.read(buf, 0, toRead)
            if (n < 0) throw IOException("Неожиданный конец потока контента")
            output.write(buf, 0, n)
            remaining -= n
        }
    }

    private fun safeChild(root: File, relative: String): File {
        val normalized = relative.replace('\\', '/').trimStart('/')
        val out = File(root, normalized)
        val rootPath = root.canonicalFile.path + File.separator
        val outCanonical = out.canonicalFile
        if (!outCanonical.path.startsWith(rootPath)) {
            throw IOException("Небезопасный путь контента: $relative")
        }
        return outCanonical
    }

    private class CountingStream(input: java.io.InputStream) : java.io.FilterInputStream(input) {
        var count: Long = 0
            private set

        override fun read(): Int {
            val b = super.read()
            if (b >= 0) count++
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) count += n
            return n
        }
    }

    private fun DataInputStream.readIntLe(): Int {
        val b = ByteArray(4)
        readFully(b)
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).int
    }

    private suspend fun ensureSdl3(onLine: (String) -> Unit) = withContext(Dispatchers.IO) {
        val so = File(rootfsDir, "usr/lib/aarch64-linux-gnu/libSDL3.so.0")
        if (so.exists()) {
            onLine("SDL3 уже установлен.")
            return@withContext
        }
        onLine("Установка зависимостей SDL3…")
        exec(
            listOf(
                "/bin/sh", "-lc",
                "PATH=/usr/sbin:/usr/bin:/sbin:/bin apt-get install -y --no-install-recommends " +
                    "libdecor-0-0 libdrm2 libgbm1 libpipewire-0.3-0t64 libsndio7.0 " +
                    "libwayland-client0 libwayland-cursor0 libwayland-egl1 libxfixes3 libxss1 " +
                    "libayatana-appindicator3-1 libudev1 libdbus-1-3 libegl1 libgles2 " +
                    "libasound2t64 libpulse0"
            ),
            onLine
        )
        onLine("Скачивание SDL3 (libSDL3)…")
        val debUrl =
            "https://deb.debian.org/debian/pool/main/libs/libsdl3/libsdl3-0_3.2.10+ds-1_arm64.deb"
        val code = exec(
            listOf(
                "/bin/sh", "-lc",
                "curl -fsSL '$debUrl' -o /tmp/sdl3.deb && " +
                    "dpkg-deb -x /tmp/sdl3.deb / && ldconfig"
            ),
            onLine
        )
        if (code != 0 || !so.exists()) {
            throw IOException("Не удалось установить SDL3 (код $code)")
        }
        onLine("SDL3 установлен.")
    }

    private suspend fun ensureDotnet(onLine: (String) -> Unit) = withContext(Dispatchers.IO) {
        if (File(rootfsDir, "opt/dotnet/dotnet").exists()) {
            onLine(".NET runtime уже установлен.")
            return@withContext
        }
        onLine("Установка .NET runtime (linux-arm64)…")
        val script = "mkdir -p /opt/dotnet && " +
            "curl -fsSL https://dot.net/v1/dotnet-install.sh -o /tmp/dotnet-install.sh && " +
            "bash /tmp/dotnet-install.sh --channel 10.0 --runtime dotnet --install-dir /opt/dotnet"
        val code = exec(listOf("/bin/sh", "-lc", script), onLine)
        if (code != 0 || !File(rootfsDir, "opt/dotnet/dotnet").exists()) {
            throw IOException(".NET runtime не установлен (код $code)")
        }
        onLine(".NET runtime установлен.")
    }

    private fun extractZip(archive: File, target: File) {
        val canonicalTarget = target.canonicalFile
        ZipInputStream(BufferedInputStream(FileInputStream(archive))).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val name = normalizeName(entry.name)
                if (name != null) {
                    val outFile = File(target, name)
                    val safe = outFile.canonicalPath.startsWith(canonicalTarget.path + File.separator) ||
                        outFile.canonicalFile == canonicalTarget
                    if (!safe) throw IOException("Заблокирован путь вне target: ${entry.name}")
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { output -> zip.copyTo(output) }
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
    }

    suspend fun exec(
        inner: List<String>,
        onLine: (String) -> Unit,
        extraEnv: Map<String, String> = emptyMap(),
        fakeRoot: Boolean = true,
        trackGame: Boolean = false
    ): Int = withContext(Dispatchers.IO) {
        if (!isReady()) throw IOException("Linux-окружение не установлено")
        baseDir.mkdirs()
        tmpDir.mkdirs()

        val command = buildProotCommand(inner, extraEnv, fakeRoot)
        Log.i("SS14Linux", "exec: " + command.joinToString(" "))
        val processBuilder = ProcessBuilder(command)
        processBuilder.redirectErrorStream(true)
        processBuilder.environment().apply {
            put("LD_LIBRARY_PATH", prootDir.absolutePath)
            put("PROOT_TMP_DIR", tmpDir.absolutePath)
            put("PROOT_NO_SECCOMP", "1")
            put("PROOT_LOADER", prootLoader)
            put("TMPDIR", tmpDir.absolutePath)
        }

        val process = processBuilder.start()
        if (trackGame) gameProcess = process
        try {
            runCatching { process.outputStream.close() }
            process.inputStream.bufferedReader().use { reader ->
                reader.forEachLine { line -> onLine(line) }
            }
            val exitCode = process.waitFor()
            Log.i("SS14Linux", "exit=$exitCode")
            exitCode
        } finally {
            if (gameProcess === process) gameProcess = null
        }
    }

    private fun buildProotCommand(
        inner: List<String>,
        extraEnv: Map<String, String>,
        fakeRoot: Boolean
    ): List<String> {
        val command = mutableListOf(
            prootBinary.absolutePath,
            "--link2symlink"
        )
        if (fakeRoot) command.add("-0")
        command.addAll(
            listOf(
                "-r", rootfsDir.absolutePath,
                "-b", "/dev",
                "-b", "/proc",
                "-b", "/sys",
                "-b", "/dev/urandom:/dev/random",
                "-b", "${tmpDir.absolutePath}:/tmp",
                "-w", "/root",
                "/usr/bin/env", "-i",
                "HOME=/root",
                "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                "TERM=xterm-256color",
                "LANG=C.UTF-8",
                "DEBIAN_FRONTEND=noninteractive",
                "TMPDIR=/tmp"
            )
        )
        extraEnv.forEach { (key, value) -> command.add("$key=$value") }
        command.addAll(inner)
        return command
    }

    suspend fun selfTest(onLine: (String) -> Unit) {
        onLine("SELFTEST echo start")
        val code = runCatching { exec(listOf("/bin/echo", "HELLO"), onLine) }.getOrElse { -999 }
        onLine("SELFTEST echo exit=$code")
    }

    private fun download(
        url: String,
        destination: File,
        onProgress: (Long, Long) -> Unit
    ) {
        val request = Request.Builder().url(url).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} при скачивании $url")
            val body = response.body ?: throw IOException("Пустой ответ при скачивании $url")
            val total = body.contentLength()

            FileOutputStream(destination).use { output ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(128 * 1024)
                    var downloaded = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, total)
                    }
                    output.flush()
                }
            }
        }
    }

    private fun extractTarGz(archive: File, target: File) {
        target.mkdirs()
        val rootCanonical = target.canonicalFile

        GZIPInputStream(BufferedInputStream(FileInputStream(archive))).use { gzip ->
            TarArchiveInputStream(gzip).use { tar ->
                var entry = tar.getNextTarEntry()
                while (entry != null) {
                    extractEntry(tar, entry, target, rootCanonical)
                    entry = tar.getNextTarEntry()
                }
            }
        }
    }

    private fun extractEntry(
        tar: TarArchiveInputStream,
        entry: TarArchiveEntry,
        target: File,
        rootCanonical: File
    ) {
        val name = normalizeName(entry.name) ?: return
        val destination = File(target, name)

        when {
            entry.isSymbolicLink -> {
                destination.parentFile?.mkdirs()
                val link = entry.linkName
                runCatching {
                    Files.deleteIfExists(destination.toPath())
                    Files.createSymbolicLink(destination.toPath(), Paths.get(link))
                }
            }

            entry.isLink -> {
                val linkTarget = normalizeName(entry.linkName)
                if (linkTarget != null) {
                    val source = File(target, linkTarget)
                    destination.parentFile?.mkdirs()
                    runCatching {
                        Files.deleteIfExists(destination.toPath())
                        if (source.exists()) Files.createLink(destination.toPath(), source.toPath())
                        else source.copyTo(destination, overwrite = true)
                    }
                }
            }

            entry.isDirectory -> {
                destination.mkdirs()
                destination.setReadable(true, false)
                destination.setWritable(true, false)
                destination.setExecutable(true, false)
            }

            entry.isFile -> {
                val canonical = destination.canonicalFile
                val rootPath = rootCanonical.path + File.separator
                if (!canonical.path.startsWith(rootPath) && canonical != rootCanonical) {
                    throw IOException("Заблокирован путь вне rootfs: ${entry.name}")
                }
                destination.parentFile?.mkdirs()
                FileOutputStream(destination).use { output -> tar.copyTo(output) }
                applyMode(destination, entry.mode)
            }
        }
    }

    private fun applyMode(file: File, mode: Int) {
        val executable = (mode and 0x49) != 0
        file.setExecutable(executable, false)
        file.setReadable(true, false)
    }

    private fun normalizeName(raw: String): String? {
        var name = raw.replace('\\', '/')
        while (name.startsWith("./")) name = name.substring(2)
        if (name.startsWith("/")) name = name.substring(1)
        if (name.isEmpty() || name == ".") return null
        return name
    }

    private fun postRootfsConfig(distro: DistroKind, onLine: (String) -> Unit) {
        listOf("root", "tmp", "dev", "proc", "sys", "etc/profile.d").forEach {
            val dir = File(rootfsDir, it)
            dir.mkdirs()
            dir.setReadable(true, false)
            dir.setWritable(true, false)
            dir.setExecutable(true, false)
        }
        rootfsDir.setReadable(true, false)
        rootfsDir.setExecutable(true, false)
        File(rootfsDir, "etc/resolv.conf").let { file ->
            file.delete()
            file.writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
        }
        File(rootfsDir, ".distro").writeText(distro.name)
        File(rootfsDir, ".distro-installed").writeText(distro.displayName)
        onLine("DNS настроен: /etc/resolv.conf")
    }

    private fun findIcd(patterns: List<String>): String? {
        val dir = File(rootfsDir, "usr/share/vulkan/icd.d")
        if (!dir.isDirectory) return null
        val match = dir.listFiles()?.firstOrNull { file ->
            patterns.any { file.name.contains(it, ignoreCase = true) }
        } ?: return null
        return "/usr/share/vulkan/icd.d/${match.name}"
    }

    private fun copyAsset(assetPath: String, destination: File) {
        destination.parentFile?.mkdirs()
        context.assets.open(assetPath).use { input ->
            FileOutputStream(destination).use { output -> input.copyTo(output) }
        }
    }

    private fun shQuote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"

    private data class ManifestEntry(val index: Int, val hash: String, val path: String)

    companion object {
        const val GPU_MESA_PREFIX = "/usr/local/omalauncher-mesa"
        const val GPU_ICD_LIB = "/usr/local/lib64/libvulkan_panfrost.so"
        const val GPU_SPIRV_LIB = "/usr/local/lib64/libSPIRV-Tools.so"
        const val GPU_ICD_JSON = "/usr/local/share/vulkan/icd.d/panfrost_icd.aarch64.json"
        const val GPU_EGL_JSON = "/usr/local/share/glvnd/egl_vendor.d/50_mesa.json"
        const val GPU_EGL_LIB = "$GPU_MESA_PREFIX/lib/libEGL_mesa.so"
        const val GPU_WAYLAND_CLIENT = "/usr/local/lib64/libwayland-client.so.0"
        const val GPU_WAYLAND_CURSOR = "/usr/local/lib64/libwayland-cursor.so.0"
        const val GPU_WAYLAND_EGL = "/usr/local/lib64/libwayland-egl.so.1"
        const val GPU_API_VERSION = "1.4.363"
    }
}