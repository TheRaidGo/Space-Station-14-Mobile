package dev.spacestation14.launcher.linux

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
import java.util.Collections
import java.util.Properties
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

class LinuxEnvironment(
    private val context: Context,
    private val http: OkHttpClient,
    /** Called when the guest asks to open a link; the UI confirms it with the user first. */
    private val onOpenUrl: (String) -> Unit = {}
) {
    private val baseDir = File(context.filesDir, "linux")
    val rootfsDir = File(baseDir, "rootfs")
    private val prootDir = File(baseDir, "proot")
    private val tmpDir = File(baseDir, "tmp")
    private val downloadsDir = File(baseDir, "downloads")

    private val openBridge = OpenBridge(tmpDir, rootfsDir, onOpenUrl)

    init {
        openBridge.start()
    }

    private val contentHttp = http.newBuilder()
        .callTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
        .readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
        // OkHttp's default is 5 requests per host: the blob protocol issues many parallel POSTs to
        // the same CDN, so that limit throttled the whole download.
        .connectionPool(okhttp3.ConnectionPool(16, 5, java.util.concurrent.TimeUnit.MINUTES))
        .dispatcher(okhttp3.Dispatcher().apply {
            // Faster than OkHttp's 5-per-host default, but not enough to saturate a phone.
            maxRequests = 16
            maxRequestsPerHost = 12
        })
        .build()

    private val prootBinary: File get() = File(prootDir, "proot")

    private val prootLoader: String
        get() = File(context.applicationInfo.nativeLibraryDir, "libproot-loader.so").absolutePath

    @Volatile private var gameProcess: Process? = null
    private val activeCalls = Collections.synchronizedList(mutableListOf<okhttp3.Call>())
    private val activeProcesses = Collections.synchronizedList(mutableListOf<Process>())
    @Volatile var cancelRequested: Boolean = false
        private set

    /**
     * Host-side Resources directory of the server currently being launched. Each server build
     * keeps its own materialized Resources tree under /root/.ss14-contents/<key>, so switching
     * servers never redownloads content; proot binds this directory over /root/ss14/Resources.
     */
    @Volatile private var activeResources: File? = null

    private val clientDir: File get() = File(rootfsDir, "root/ss14")
    private val contentsDir: File get() = File(rootfsDir, "root/.ss14-contents")
    private val blobDir: File get() = File(rootfsDir, "root/.ss14-blobs")

    /** True while a game client process is alive. */
    val isGameRunning: Boolean get() = gameProcess?.isAlive == true

    /** Forcibly stops the running game client (used when switching servers). */
    fun killGame() {
        runCatching { gameProcess?.destroyForcibly() }
        gameProcess = null
    }

    fun resetCancel() {
        cancelRequested = false
        activeCalls.clear()
        activeProcesses.clear()
    }

    fun requestCancel() {
        // Flip the flag first so in-flight loops and process launches see the cancellation
        // immediately, then abort every blocking network call and guest process.
        cancelRequested = true
        val calls = synchronized(activeCalls) { activeCalls.toList().also { activeCalls.clear() } }
        calls.forEach { runCatching { it.cancel() } }
        val processes = synchronized(activeProcesses) { activeProcesses.toList().also { activeProcesses.clear() } }
        processes.forEach { runCatching { it.destroyForcibly() } }
    }

    fun clearContent() {
        activeResources = null
        runCatching { File(rootfsDir, "root/.ss14-blobs").deleteRecursively() }
        runCatching { File(rootfsDir, "root/.ss14-contents").deleteRecursively() }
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
        onLine("Installing proot…")
        copyAsset("linux/proot", File(prootDir, "proot"))
        copyAsset("linux/libtalloc.so.2", File(prootDir, "libtalloc.so.2"))
        copyAsset("linux/libandroid-shmem.so", File(prootDir, "libandroid-shmem.so"))
        File(prootDir, "proot").setExecutable(true, false)
        if (!prootBinary.exists()) throw IOException("Could not extract proot")
        onLine("proot installed: ${prootBinary.absolutePath}")
    }

    suspend fun installDistro(
        distro: DistroKind,
        force: Boolean,
        onProgress: (Long, Long) -> Unit,
        onLine: (String) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (!force && isRootfsInstalled() && installedDistro() == distro.name) {
            onLine("Rootfs already installed (${distro.displayName})")
            return@withContext
        }

        downloadsDir.mkdirs()
        tmpDir.mkdirs()

        if (rootfsDir.exists()) {
            onLine("Removing old rootfs…")
            rootfsDir.deleteRecursively()
        }
        rootfsDir.mkdirs()

        val archive = File(downloadsDir, "${distro.name}.tar.gz")
        val part = File(downloadsDir, "${distro.name}.tar.gz.part")
        if (part.exists()) part.delete()
        onLine("Downloading ${distro.displayName} (~${distro.approxSizeMb} MB archive, ~${distro.approxInstalledSizeMb} MB installed)…")
        download(distro.url, part, onProgress)
        if (archive.exists()) archive.delete()
        if (!part.renameTo(archive)) throw IOException("Could not rename archive")

        onLine("Extracting rootfs (may take a few minutes)…")
        extractTarGz(archive, rootfsDir)
        archive.delete()

        postRootfsConfig(distro, onLine)
        onLine("Rootfs ready.")
    }

    private val packagesMarker: File get() = File(rootfsDir, ".packages-installed")

    suspend fun installPackages(distro: DistroKind, onLine: (String) -> Unit) =
        withContext(Dispatchers.IO) {
            if (packagesMarker.exists()) {
                onLine("Packages already installed — skipping apt.")
                return@withContext
            }
            onLine("apt-get update…")
            val update = exec(listOf("/usr/bin/apt-get", "update", "-y"), onLine)
            if (update != 0) onLine("Warning: apt-get update exited with code $update")

            onLine("Installing packages (graphics/audio/wayland)…")
            val packages = if (distro == DistroKind.UBUNTU_2404_MINIMAL) {
                APT_PACKAGES_MINIMAL
            } else {
                APT_PACKAGES
            }
            var install = exec(
                listOf(
                    "/usr/bin/apt-get", "install", "-y", "--no-install-recommends"
                ) + packages,
                onLine
            )
            if (install != 0) {
                // Half-finished dpkg runs make every later apt call fail with code 100. Repair
                // the package database and retry once before giving up.
                onLine("apt-get install failed (code $install) — repairing package database…")
                exec(listOf("/usr/bin/dpkg", "--configure", "-a"), onLine)
                exec(listOf("/usr/bin/apt-get", "install", "-f", "-y"), onLine)
                install = exec(
                    listOf(
                        "/usr/bin/apt-get", "install", "-y", "--no-install-recommends"
                    ) + packages,
                    onLine
                )
            }
            if (install != 0) throw IOException("apt-get install exited with code $install")
            onLine("Cleaning package caches (minimal rootfs):")
            val clean = exec(
                listOf(
                    "/bin/sh", "-lc",
                    "PATH=/usr/sbin:/usr/bin:/sbin:/bin apt-get clean && rm -rf /var/lib/apt/lists/*"
                ),
                onLine
            )
            if (clean != 0) onLine("Warning: apt cleanup exited with code $clean")
            packagesMarker.writeText(distro.name)
            onLine("Packages installed.")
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
        val env = mutableMapOf(
            "MESA_NO_ERROR" to "1",
            // Keep one persistent shader/pipeline cache file in HOME/.cache; the prelude
            // creates /root/.cache/mesa_shader_cache and it survives content updates.
            "MESA_DISK_CACHE_SINGLE_FILE" to "1",
            "MESA_SHADER_CACHE_MAX_SIZE" to "1G"
        )

        when (gpu.driver) {
            GpuDriver.TURNIP_ZINK -> {
                env["GALLIUM_DRIVER"] = "zink"
                env["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
                env["MESA_GL_VERSION_OVERRIDE"] = "4.5"
                env["MESA_GLSL_VERSION_OVERRIDE"] = "450"
                env["LIBGL_DRIVERS_PATH"] = "$GPU_MESA_PREFIX/lib/dri"
                env["__EGL_VENDOR_LIBRARY_FILENAMES"] = GPU_EGL_JSON
                env["VK_ICD_FILENAMES"] = TURNIP_ICD_JSON
                env["VK_DRIVER_FILES"] = TURNIP_ICD_JSON
            }

            GpuDriver.PANVK_ZINK -> {
                env["GALLIUM_DRIVER"] = "zink"
                env["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
                env["LIBGL_DRIVERS_PATH"] = "$GPU_MESA_PREFIX/lib/dri"
                env["__EGL_VENDOR_LIBRARY_FILENAMES"] = GPU_EGL_JSON
                env["VK_ICD_FILENAMES"] = PANVK_ICD_JSON
                env["VK_DRIVER_FILES"] = PANVK_ICD_JSON
            }

            GpuDriver.SOFTWARE -> {
                env["GALLIUM_DRIVER"] = "llvmpipe"
                env["LIBGL_ALWAYS_SOFTWARE"] = "1"
            }
        }
        return env
    }

    private fun rootFile(path: String): File = File(rootfsDir, path.trimStart('/'))

    /**
     * Installs the driver for [gpu] plus the shared patched Mesa (Zink on wl_shm).
     * Returns false when no hardware driver can be installed; the caller then uses llvmpipe.
     */
    suspend fun ensureGpuStack(gpu: GpuInfo, onLine: (String) -> Unit): Boolean = withContext(Dispatchers.IO) {
        if (gpu.driver == GpuDriver.SOFTWARE) {
            onLine("GPU: ${gpu.vendor} has no usable hardware driver; using software rendering.")
            return@withContext false
        }
        onLine("Installing GPU stack (${gpu.vendor}, ${gpu.driver.name}, Mesa Zink)…")
        installProbeTools(onLine)
        val zink = ensureZinkBundle(onLine)
        val driver = when (gpu.driver) {
            GpuDriver.PANVK_ZINK -> ensurePanVk(onLine)
            GpuDriver.TURNIP_ZINK -> ensureTurnip(onLine)
            GpuDriver.SOFTWARE -> false
        }
        val probe = zink && driver && probeGpu(gpu, onLine)
        if (probe) {
            onLine("GPU stack installed: ${gpu.vendor}, Zink.")
            true
        } else {
            onLine("GPU: driver probe failed; using software rendering.")
            false
        }
    }

    private suspend fun installProbeTools(onLine: (String) -> Unit) {
        runCatching {
            exec(
                listOf(
                    "/bin/sh", "-lc",
                    "command -v eglinfo >/dev/null 2>&1 && command -v vulkaninfo >/dev/null 2>&1 || " +
                        "PATH=/usr/sbin:/usr/bin:/sbin:/bin DEBIAN_FRONTEND=noninteractive " +
                        "apt-get install -y --no-install-recommends mesa-utils vulkan-tools || " +
                        "(PATH=/usr/sbin:/usr/bin:/sbin:/bin DEBIAN_FRONTEND=noninteractive apt-get update -y && " +
                        "PATH=/usr/sbin:/usr/bin:/sbin:/bin DEBIAN_FRONTEND=noninteractive " +
                        "apt-get install -y --no-install-recommends mesa-utils vulkan-tools)"
                ),
                onLine
            )
        }
    }

    private suspend fun probeGpu(gpu: GpuInfo, onLine: (String) -> Unit): Boolean {
        val env = gpuEnv(gpu).toMutableMap()
        env["LD_LIBRARY_PATH"] = "$GPU_MESA_PREFIX/lib:/usr/local/lib64"
        val code = exec(
            listOf(
                "/bin/sh", "-c",
                "unset LIBGL_ALWAYS_SOFTWARE; command -v eglinfo >/dev/null || exit 127; " +
                    "eglinfo -B -p surfaceless 2>/dev/null | grep -q 'renderer: zink'"
            ),
            onLine,
            env,
            fakeRoot = false
        )
        if (code != 0) onLine("GPU: eglinfo did not see Zink (code $code).")
        return code == 0
    }

    private suspend fun ensureZinkBundle(onLine: (String) -> Unit): Boolean {
        val marker = rootFile(ZINK_MARKER)
        val eglLib = rootFile(GPU_EGL_LIB)
        val gallium = rootFile("$GPU_MESA_PREFIX/lib/libgallium-27.0.0-devel.so")
        val wlClient = rootFile(GPU_WAYLAND_CLIENT)
        if (marker.exists() && eglLib.exists() && gallium.exists() && wlClient.exists()) return true

        runCatching {
            copyAsset("mesa/libwayland-client.so.0", wlClient)
            copyAsset("mesa/libwayland-cursor.so.0", rootFile(GPU_WAYLAND_CURSOR))
            copyAsset("mesa/libwayland-egl.so.1", rootFile(GPU_WAYLAND_EGL))
            val eglJson = """{"file_format_version":"1.0.0","ICD":{"library_path":"$GPU_EGL_LIB"}}"""
            rootFile(GPU_EGL_JSON).let { it.parentFile?.mkdirs(); it.writeText(eglJson) }

            val bundleTar = File(tmpDir, "mesa-zink.tar.xz")
            copyAsset("mesa/mesa-zink.tar.xz", bundleTar)
            val code = exec(
                listOf("/bin/sh", "-c", "tar -xJf /tmp/mesa-zink.tar.xz -C / && rm -f /tmp/mesa-zink.tar.xz"),
                onLine,
                fakeRoot = false
            )
            if (code != 0) onLine("GPU: Mesa extraction exited with code $code")
            val oldGallium = rootFile("$GPU_MESA_PREFIX/lib/libgallium-26.2.4.so")
            if (gallium.exists() && oldGallium.exists()) runCatching { oldGallium.delete() }
        }.onFailure { onLine("GPU: Mesa install error - ${it.message}") }

        return if (eglLib.exists() && gallium.exists() && wlClient.exists()) {
            marker.writeText("ok")
            true
        } else {
            false
        }
    }

    private fun ensurePanVk(onLine: (String) -> Unit): Boolean {
        val marker = rootFile(PANVK_MARKER)
        val lib = rootFile(GPU_PANVK_LIB)
        val spirv = rootFile(GPU_SPIRV_LIB)
        if (marker.exists() && lib.exists() && spirv.exists()) return true

        runCatching {
            lib.parentFile?.mkdirs()
            copyAsset("mesa/libvulkan_panfrost.so", lib)
            copyAsset("mesa/libSPIRV-Tools.so", spirv)
            lib.setExecutable(true, false)
            spirv.setExecutable(true, false)
            writeIcd(PANVK_ICD_JSON, GPU_PANVK_LIB, GPU_API_VERSION)
        }.onFailure { onLine("GPU: PanVK — ${it.message}") }

        return if (lib.exists() && spirv.exists()) {
            marker.writeText("ok")
            true
        } else {
            false
        }
    }

    private suspend fun ensureTurnip(onLine: (String) -> Unit): Boolean {
        val marker = rootFile(TURNIP_MARKER)
        val lib = rootFile(GPU_TURNIP_LIB)
        if (marker.exists() && lib.exists()) return true

        onLine("GPU: installing Turnip (Adreno)…")
        runCatching {
            exec(
                listOf(
                    "/bin/sh", "-lc",
                    "PATH=/usr/sbin:/usr/bin:/sbin:/bin DEBIAN_FRONTEND=noninteractive " +
                        "apt-get install -y --no-install-recommends libxcb-keysyms1 spirv-tools || " +
                        "(PATH=/usr/sbin:/usr/bin:/sbin:/bin DEBIAN_FRONTEND=noninteractive apt-get update -y && " +
                        "PATH=/usr/sbin:/usr/bin:/sbin:/bin DEBIAN_FRONTEND=noninteractive " +
                        "apt-get install -y --no-install-recommends libxcb-keysyms1 spirv-tools)"
                ),
                onLine
            )
        }.onFailure { onLine("GPU: Turnip dependencies — ${it.message}") }

        runCatching {
            val pkg = File(tmpDir, "turnip.pkg.tar.xz")
            download(TURNIP_URL, pkg) { _, _ -> }
            val pkgHash = sha256(pkg)
            if (!pkgHash.equals(TURNIP_PACKAGE_SHA, ignoreCase = true)) {
                throw IOException("Turnip: bad package checksum ($pkgHash)")
            }
            val code = exec(
                listOf(
                    "/bin/sh", "-c",
                    "rm -rf /tmp/turnip && mkdir -p /tmp/turnip && " +
                        "tar -xJf /tmp/turnip.pkg.tar.xz -C /tmp/turnip usr/lib/libvulkan_freedreno.so"
                ),
                onLine,
                fakeRoot = false
            )
            if (code != 0) throw IOException("Turnip: extraction exited with code $code")
            val extracted = File(tmpDir, "turnip/usr/lib/libvulkan_freedreno.so")
            if (!extracted.exists()) throw IOException("Turnip: library not found")
            val libHash = sha256(extracted)
            if (!libHash.equals(TURNIP_LIB_SHA, ignoreCase = true)) {
                throw IOException("Turnip: bad library checksum ($libHash)")
            }
            lib.parentFile?.mkdirs()
            extracted.copyTo(lib, overwrite = true)
            lib.setExecutable(true, false)
            writeIcd(TURNIP_ICD_JSON, GPU_TURNIP_LIB, TURNIP_API_VERSION)
            pkg.delete()
            File(tmpDir, "turnip").deleteRecursively()
            File(tmpDir, "turnip.pkg.tar.xz").delete()
        }.onFailure { onLine("GPU: Turnip — ${it.message}") }

        return if (lib.exists()) {
            marker.writeText("ok")
            true
        } else {
            false
        }
    }

    private fun writeIcd(path: String, libraryPath: String, apiVersion: String) {
        val json = """{"file_format_version":"1.0.1","ICD":{"library_path":"$libraryPath","api_version":"$apiVersion"}}"""
        rootFile(path).let { it.parentFile?.mkdirs(); it.writeText(json) }
    }

    private fun sha256(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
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
            set-default-sink android
            """.trimIndent() + "\n"
        )
        // OpenAL Soft defaults to a 512-frame period and 3 periods (~32 ms total at 48 kHz).
        // Under proot the guest mixer thread can be delayed longer than that while the game
        // renders, which underruns the PulseAudio stream and sounds like choppy audio even
        // when the game itself is running at 30 FPS. Use a larger mix-ahead (6 * 1024 frames,
        // ~128 ms at 48 kHz) and mix directly at the pipe-sink rate to avoid an extra resample.
        File(tmpDir, "alsoft.conf").writeText(
            """
            [general]
            frequency = 48000
            period_size = 1024
            periods = 6
            """.trimIndent() + "\n"
        )
        if (pulseStarted) return
        pulseStarted = true
        audioScope.launch {
            if (!rootFile("/usr/bin/pulseaudio").exists()) {
                onLine("Audio: installing PulseAudio…")
                runCatching {
                    exec(
                        listOf(
                            "/bin/sh", "-lc",
                            "PATH=/usr/sbin:/usr/bin:/sbin:/bin DEBIAN_FRONTEND=noninteractive " +
                                "apt-get install -y --no-install-recommends pulseaudio || " +
                                "(PATH=/usr/sbin:/usr/bin:/sbin:/bin DEBIAN_FRONTEND=noninteractive apt-get update -y && " +
                                "PATH=/usr/sbin:/usr/bin:/sbin:/bin DEBIAN_FRONTEND=noninteractive " +
                                "apt-get install -y --no-install-recommends pulseaudio)"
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
                        fakeRoot = false,
                        cancelable = false
                    )
                }
                kotlinx.coroutines.delay(backoff)
                backoff = (backoff * 2).coerceAtMost(60_000L)
            }
        }
    }

    suspend fun launch(
        commandLine: String,
        connectUri: String,
        onLine: (String) -> Unit,
        authToken: String? = null,
        authPubKey: String? = null,
        authServer: String? = null,
        authUserId: String? = null,
        username: String? = null,
        gpuAccel: Boolean = false,
        gpuDriver: GpuDriver = GpuDriver.SOFTWARE,
        audio: Boolean = false,
        performance: Boolean = false,
        isCancelled: () -> Boolean = { false }
    ): Int = withContext(Dispatchers.IO) {
        // Networks change between launches; pick up the DNS servers Android is using right now.
        refreshDns(onLine)
        val prelude = "mkdir -p /tmp/xdg /root/.cache/mesa_shader_cache; chmod 700 /tmp/xdg; "
        var command = prelude + commandLine.replace("{connect}", shQuote(connectUri))
        username?.takeIf { it.isNotBlank() }?.let { command += " --username ${shQuote(it)}" }
        val extra = mutableMapOf<String, String>()
        extra["DOTNET_ROLL_FORWARD"] = "LatestMajor"
        extra["DOTNET_CLI_TELEMETRY_OPTOUT"] = "1"
        extra["DOTNET_TieredPGO"] = "1"
        extra["DOTNET_TC_QuickJitForLoops"] = "1"
        // Workstation GC only (server GC spawns per-core heaps/threads), a fixed 32 MB gen0
        // budget to cut collection frequency, and no background GC thread competing for CPU.
        extra["DOTNET_gcServer"] = "0"
        extra["DOTNET_gcConcurrent"] = "0"
        extra["DOTNET_GCgen0size"] = "0x2000000"
        // glibc spawns one malloc arena per thread by default; Mesa is thread-heavy and each arena
        // costs memory on a phone. Two arenas keeps allocation contention low without bloat.
        extra["MALLOC_ARENA_MAX"] = "2"
        extra["SDL_AUDIODRIVER"] = "dummy"
        extra["ALSOFT_DRIVERS"] = if (audio) "pulse" else "null"
        if (audio) {
            extra["PULSE_SERVER"] = "unix:/tmp/xdg/pulse/native"
            extra["ALSOFT_CONF"] = "/tmp/alsoft.conf"
        }
        extra["XDG_RUNTIME_DIR"] = "/tmp/xdg"
        extra["XDG_SESSION_TYPE"] = "wayland"
        extra["WAYLAND_DISPLAY"] = "wayland-0"
        extra["SDL_VIDEODRIVER"] = "wayland"
        // Persistent Mesa disk cache: one cache file instead of thousands of little ones, and a
        // 1 GB cap so shader compiles survive between launches without filling the rootfs.
        extra["MESA_DISK_CACHE_SINGLE_FILE"] = "1"
        extra["MESA_SHADER_CACHE_MAX_SIZE"] = "1G"
        // MESA_SHADER_CACHE_DIR is not overridden: Mesa's default cache already lives in the
        // persistent rootfs home, so shader compiles survive between launches.
        if (gpuAccel) {
            val icd = when (gpuDriver) {
                GpuDriver.TURNIP_ZINK -> TURNIP_ICD_JSON
                GpuDriver.PANVK_ZINK -> PANVK_ICD_JSON
                GpuDriver.SOFTWARE -> PANVK_ICD_JSON
            }
            extra["LIBGL_ALWAYS_SOFTWARE"] = "0"
            extra["GALLIUM_DRIVER"] = "zink"
            extra["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
            extra["LIBGL_DRIVERS_PATH"] = "$GPU_MESA_PREFIX/lib/dri"
            extra["__EGL_VENDOR_LIBRARY_FILENAMES"] = GPU_EGL_JSON
            extra["VK_ICD_FILENAMES"] = icd
            extra["VK_DRIVER_FILES"] = icd
            extra["LD_LIBRARY_PATH"] = "$GPU_MESA_PREFIX/lib:/usr/local/lib64"
        } else {
            extra["LIBGL_ALWAYS_SOFTWARE"] = "1"
            extra["GALLIUM_DRIVER"] = "llvmpipe"
            extra["MESA_GL_VERSION_OVERRIDE"] = "4.5"
            extra["MESA_GLSL_VERSION_OVERRIDE"] = "450"
            extra["LP_NUM_THREADS"] = (Runtime.getRuntime().availableProcessors() - 1)
                .coerceIn(2, 4).toString()
            extra["GALLIUM_THREAD"] = "1"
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

        onLine("Launch: $command")
        exec(
            listOf("/bin/sh", "-c", command),
            onLine,
            extra,
            fakeRoot = false,
            trackGame = true,
            isCancelled = isCancelled
        )
    }

    suspend fun ensureKeymap(onLine: (String) -> Unit): String? = withContext(Dispatchers.IO) {
        val out = File(tmpDir, "ss14-keymap.xkb")
        if (!out.exists() || out.length() < 100) {
            val code = exec(
                listOf(
                    "/bin/sh", "-c",
                    "timeout 30 xkbcli compile-keymap --layout us > /tmp/ss14-keymap.xkb 2>/tmp/xkb.err"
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

    suspend fun prepareClient(
        engineDir: File,
        manifestUrl: String?,
        manifestDownloadUrl: String?,
        contentHash: String?,
        contentUrl: String?,
        onProgress: (Long, Long) -> Unit,
        onLine: (String) -> Unit
    ): String {
        if (cancelRequested) throw IOException("Cancelled by user")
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
        clientDir.mkdirs()
        contentsDir.mkdirs()
        val engineStamp = engineDir.absolutePath
        val key = contentCacheKey(contentHash, manifestUrl, manifestDownloadUrl, contentUrl)
        val contentDir = File(contentsDir, key)
        val resources = File(contentDir, "Resources")
        val marker = File(contentDir, ".content-hash")
        val engineMarker = File(contentDir, ".engine-path")
        val hashesFile = File(contentDir, ".hashes")
        contentDir.mkdirs()

        // Shared engine files (everything except Resources) stay in /root/ss14 and are reused
        // by every server; the active content directory supplies /root/ss14/Resources.
        val sharedEngineMarker = File(clientDir, ".engine-path")
        val sharedEngineOk = sharedEngineMarker.exists() &&
            sharedEngineMarker.readText().trim() == engineStamp &&
            File(clientDir, "Robust.Client.dll").exists()
        if (!sharedEngineOk) {
            onLine("Syncing engine to /root/ss14…")
            engineDir.listFiles()?.forEach { entry ->
                if (entry.name == "Resources") return@forEach
                val target = File(clientDir, entry.name)
                if (entry.isDirectory) entry.copyRecursively(target, overwrite = true)
                else entry.copyTo(target, overwrite = true)
            }
            runCatching { File(clientDir, "Resources").deleteRecursively() }
            sharedEngineMarker.writeText(engineStamp)
        } else {
            onLine("Engine files already in place — skipping the full copy.")
        }
        // Keep the mount point alive for proot's -b <content>/Resources:/root/ss14/Resources.
        File(clientDir, "Resources").mkdirs()

        // v3: a v2 marker may have been written by builds that numbered manifest entries after
        // dropping .pdb, so their blobs were fetched for the wrong indices. Do not bump this for
        // the zip-extraction fix: valid manifest caches stay reusable, while older zip caches are
        // rejected by the Resources content checks below and rebuilt once.
        val hash = "v3:" + contentHash?.trim().orEmpty().ifBlank { "manifest" }
        val engineMatches = engineMarker.exists() && engineMarker.readText().trim() == engineStamp
        // Stock engine resources are copied into each content tree; older builds could wipe them
        // while refreshing content, so treat them as part of a valid cached installation.
        val haveEngineResources = engineMatches &&
            File(resources, "Shaders/Internal/default-sprite.swsl").exists() &&
            File(resources, "EngineFonts/NotoSans/NotoSans-Regular.ttf").exists()
        val hashMatches = marker.exists() && marker.readText().trim().equals(hash, ignoreCase = true)
        val haveContent = hashMatches &&
            haveEngineResources &&
            File(resources, "Assemblies/Content.Client.dll").exists() &&
            isValidResourceManifest(File(resources, "manifest.yml"))

        if (!haveContent) {
            if (hashMatches) {
                onLine("Refreshing cached content for engine update…")
            } else {
                onLine("Preparing content cache for this server…")
            }
            // Clear the whole cache entry, not just Resources: older builds extracted a content
            // zip at the cache root, and those stray files would otherwise stay behind forever.
            contentDir.deleteRecursively()
            contentDir.mkdirs()
            marker.delete()
            resources.mkdirs()
            // Engine resources live inside Resources too; copy them before materializing server
            // content so the content directory is a complete /root/ss14/Resources tree.
            val engineResources = File(engineDir, "Resources")
            if (engineResources.isDirectory) {
                engineResources.copyRecursively(resources, overwrite = true)
            }
            engineMarker.writeText(engineStamp)
            onLine("Reusing cached blobs where possible…")
        }

        val useZip = !contentUrl.isNullOrBlank()
        val useManifest = !manifestUrl.isNullOrBlank() && !manifestDownloadUrl.isNullOrBlank()
        var currentHashes: Set<String>? = if (haveContent) readHashSet(hashesFile) else null
        if (haveContent) {
            onLine("Content already installed ($hash).")
        } else if (useManifest) {
            // Manifest first: blobs are content-addressed (so a server update only downloads what
            // changed) and the blob endpoint stays public on private-fork CDNs where the zip
            // download answers 401. The zip is kept as a fallback for servers without a manifest.
            var done = false
            try {
                val hashes = downloadViaManifest(resources, manifestUrl!!, manifestDownloadUrl!!, onProgress, onLine)
                if (cancelRequested) throw IOException("Cancelled by user")
                hashesFile.writeText(hashes.joinToString("\n"))
                marker.writeText(hash)
                currentHashes = hashes
                done = true
            } catch (e: Exception) {
                if (cancelRequested) throw IOException("Cancelled by user")
                if (!useZip) throw e
                onLine("Manifest protocol failed: ${e.message}")
            }
            if (!done) {
                try {
                    onLine("Falling back to the content zip…")
                    downloadZip(contentUrl!!, resources, onProgress, onLine)
                    if (cancelRequested) throw IOException("Cancelled by user")
                    hashesFile.delete()
                    currentHashes = emptySet()
                    marker.writeText(hash)
                } catch (e: Exception) {
                    if (cancelRequested) throw IOException("Cancelled by user")
                    throw IOException("Could not download server content: ${e.message}")
                }
            }
        } else if (useZip) {
            try {
                downloadZip(contentUrl!!, resources, onProgress, onLine)
                if (cancelRequested) throw IOException("Cancelled by user")
                hashesFile.delete()
                currentHashes = emptySet()
                marker.writeText(hash)
            } catch (e: Exception) {
                if (cancelRequested) throw IOException("Cancelled by user")
                throw IOException("Could not download server content: ${e.message}")
            }
        } else {
            onLine("No content URL; the client will download it on connect.")
        }

        // A wrong manifest.yml is what made the client abort with exit 134 and leave a black window.
        val manifest = File(resources, "manifest.yml")
        if (manifest.exists() && !isValidResourceManifest(manifest)) {
            // Drop the broken cached copy so the next attempt starts clean.
            marker.delete()
            throw IOException(
                "Server content is invalid: Resources/manifest.yml is not a YAML mapping. " +
                    "The server probably updated during the download — try again."
            )
        }

        activeResources = resources
        contentDir.setLastModified(System.currentTimeMillis())
        evictOldContents(key, currentHashes, onLine)
    }

    /** Stable directory key per server content build; reuses one cache entry across launches. */
    private fun contentCacheKey(
        contentHash: String?,
        manifestUrl: String?,
        manifestDownloadUrl: String?,
        contentUrl: String?
    ): String {
        val identity = if (!contentHash.isNullOrBlank()) {
            contentHash.trim()
        } else {
            listOf(manifestUrl, manifestDownloadUrl, contentUrl).joinToString("|") { it.orEmpty() }
        }
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    private fun readHashSet(file: File): Set<String> {
        if (!file.isFile) return emptySet()
        return runCatching {
            file.readLines().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        }.getOrDefault(emptySet())
    }

    /**
     * Keeps the most recently used content databases and drops blobs that are no longer
     * referenced by any of them. Blobs shared between retained servers are preserved.
     */
    private fun evictOldContents(
        currentKey: String,
        currentHashes: Set<String>?,
        onLine: (String) -> Unit
    ) {
        val dirs = contentsDir.listFiles()?.filter { it.isDirectory } ?: return
        val current = dirs.firstOrNull { it.name == currentKey }
        val others = dirs.filter { it.name != currentKey }.sortedByDescending { it.lastModified() }
        val keepOthers = (MAX_CACHED_CONTENTS - 1).coerceAtLeast(0)
        var evicted = 0
        for (dir in others.drop(keepOthers)) {
            if (runCatching { dir.deleteRecursively() }.getOrDefault(false)) evicted++
        }
        if (evicted > 0) onLine("Removed $evicted old cached server content(s)")

        val retained = others.take(keepOthers) + listOfNotNull(current)
        val keepBlobs = HashSet<String>()
        for (dir in retained) {
            if (dir.name == currentKey && currentHashes != null) {
                keepBlobs.addAll(currentHashes)
            } else {
                keepBlobs.addAll(readHashSet(File(dir, ".hashes")))
            }
        }
        var removed = 0
        blobDir.listFiles()?.forEach { file ->
            if (file.name !in keepBlobs && file.delete()) removed++
        }
        if (removed > 0) onLine("Removed $removed unreferenced cached blobs")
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

    /** Legacy path: one content zip whose root is the Resources tree (no top-level Resources/). */
    private fun downloadZip(
        url: String,
        resourcesDir: File,
        onProgress: (Long, Long) -> Unit,
        onLine: (String) -> Unit
    ) {
        downloadsDir.mkdirs()
        val tag = partialFileTag(url)
        val zip = File(downloadsDir, "content-$tag.partial")
        val meta = File(downloadsDir, "content-$tag.partial.meta")
        pruneStaleDownloads(setOf(zip.name, meta.name))
        try {
            onLine("Downloading server content (zip)…")
            downloadResumable(url, zip, meta, onProgress, onLine)
            if (cancelRequested) throw IOException("Cancelled by user")
            onLine("Extracting content…")
            resourcesDir.mkdirs()
            try {
                extractZip(zip, resourcesDir, onProgress, onLine)
            } catch (e: Exception) {
                // A corrupt or mismatched archive must not poison the resume cache. Keep a
                // completed zip when the user merely cancelled during extraction.
                if (!cancelRequested) {
                    runCatching { zip.delete() }
                    runCatching { meta.delete() }
                }
                throw e
            }
            runCatching { zip.delete() }
            runCatching { meta.delete() }
        } finally {
            // On cancellation/network failure keep the .partial and its metadata for the next
            // launch; only a completed extraction (or a corrupt archive) removes them.
        }
    }

    private data class PartialDownloadMeta(
        val url: String,
        val etag: String?,
        val lastModified: String?,
        val total: Long
    )

    private fun partialFileTag(url: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(url.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    private fun readPartialMeta(file: File): PartialDownloadMeta? {
        if (!file.isFile) return null
        return runCatching {
            val props = Properties()
            file.inputStream().use { props.load(it) }
            val url = props.getProperty("url") ?: return null
            PartialDownloadMeta(
                url = url,
                etag = props.getProperty("etag")?.takeIf { it.isNotBlank() },
                lastModified = props.getProperty("lastModified")?.takeIf { it.isNotBlank() },
                total = props.getProperty("total")?.toLongOrNull() ?: -1L
            )
        }.getOrNull()
    }

    private fun writePartialMeta(file: File, meta: PartialDownloadMeta) {
        val props = Properties()
        props.setProperty("url", meta.url)
        meta.etag?.let { props.setProperty("etag", it) }
        meta.lastModified?.let { props.setProperty("lastModified", it) }
        props.setProperty("total", meta.total.toString())
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.outputStream().use { props.store(it, "SS14 content zip resume metadata") }
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) {
                file.outputStream().use { props.store(it, "SS14 content zip resume metadata") }
                tmp.delete()
            }
        }
    }

    /** Drop abandoned partial downloads older than a week and legacy content.zip leftovers. */
    private fun pruneStaleDownloads(keep: Set<String>) {
        val cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
        val files = downloadsDir.listFiles() ?: return
        for (file in files) {
            val name = file.name
            if (name == "content.zip") {
                runCatching { file.delete() }
                continue
            }
            if (!name.endsWith(".partial") && !name.endsWith(".partial.meta")) continue
            if (name in keep) continue
            if (name.endsWith(".partial.meta")) {
                val partialName = name.removeSuffix(".meta")
                val partial = File(downloadsDir, partialName)
                if (!partial.isFile()) {
                    runCatching { file.delete() }
                    continue
                }
            }
            if (file.lastModified() < cutoff) runCatching { file.delete() }
        }
    }

    private data class ContentRange(val start: Long, val total: Long)

    private fun parseContentRange(value: String?): ContentRange? {
        if (value == null) return null
        val match = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""").matchEntire(value.trim()) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val total = match.groupValues[3].toLongOrNull() ?: -1L
        return ContentRange(start, total)
    }

    /**
     * Downloads a content zip with HTTP Range resume. The partial file and its ETag/Last-Modified
     * validator live in [downloadsDir] keyed by URL, so canceling or killing the app during a
     * multi-hundred-MB download resumes from the bytes already on disk instead of starting over.
     */
    private fun downloadResumable(
        url: String,
        partial: File,
        metaFile: File,
        onProgress: (Long, Long) -> Unit,
        onLine: (String) -> Unit
    ) {
        var meta = readPartialMeta(metaFile)?.takeIf { it.url == url }
        if (!partial.isFile) {
            runCatching { metaFile.delete() }
            meta = null
        } else if (meta == null || (meta.etag == null && meta.lastModified == null)) {
            // Without a validator a changed file at the same URL could be spliced into the
            // old prefix; start over instead of risking a corrupt archive.
            runCatching { partial.delete() }
            runCatching { metaFile.delete() }
            meta = null
        }
        var resumeFrom = if (meta != null) partial.length() else 0L
        if (resumeFrom > 0) {
            onLine("Resuming content download from ${resumeFrom / (1024 * 1024)} MB…")
        }
        var resetOnce = false
        while (true) {
            if (cancelRequested) throw IOException("Cancelled by user")
            val builder = Request.Builder()
                .url(url)
                .withContentAuth()
                // Ranged bytes are zip data: never let OkHttp transparently gzip them.
                .header("Accept-Encoding", "identity")
            if (resumeFrom > 0) {
                builder.header("Range", "bytes=$resumeFrom-")
                (meta?.etag ?: meta?.lastModified)?.let { builder.header("If-Range", it) }
            }
            val call = contentHttp.newCall(builder.build())
            activeCalls += call
            var retry = false
            try {
                call.execute().use { response ->
                    if (response.code == 401 || response.code == 403) throw contentAuthRequired(response.code)
                    val currentMeta = meta
                    if (response.code == 416) {
                        if (currentMeta != null && currentMeta.total > 0 &&
                            partial.isFile && partial.length() == currentMeta.total
                        ) {
                            onLine("Reusing downloaded content zip…")
                            onProgress(currentMeta.total, currentMeta.total)
                            return
                        }
                        if (resetOnce) throw IOException("HTTP 416 downloading $url")
                        resetOnce = true
                        runCatching { partial.delete() }
                        runCatching { metaFile.delete() }
                        meta = null
                        resumeFrom = 0
                        retry = true
                        return@use
                    }
                    val append = resumeFrom > 0 && response.code == 206
                    if (resumeFrom > 0 && response.code != 206) {
                        // Range unsupported or If-Range detected a changed file: restart clean.
                        runCatching { partial.delete() }
                        runCatching { metaFile.delete() }
                        meta = null
                        resumeFrom = 0
                    }
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code} downloading $url")
                    val body = response.body ?: throw IOException("Empty response downloading $url")
                    val responseEtag = response.header("ETag")?.takeIf { it.isNotBlank() }
                    if (append && currentMeta?.etag != null && responseEtag != null && responseEtag != currentMeta.etag) {
                        if (resetOnce) throw IOException("Content zip changed while resuming $url")
                        resetOnce = true
                        runCatching { partial.delete() }
                        runCatching { metaFile.delete() }
                        meta = null
                        resumeFrom = 0
                        retry = true
                        return@use
                    }
                    val responseTotal = if (append) {
                        val range = parseContentRange(response.header("Content-Range"))
                        if (range == null || range.start != resumeFrom ||
                            (range.total > 0 && currentMeta != null && currentMeta.total > 0 &&
                                range.total != currentMeta.total)
                        ) {
                            if (resetOnce) throw IOException("Bad Content-Range while resuming $url")
                            resetOnce = true
                            runCatching { partial.delete() }
                            runCatching { metaFile.delete() }
                            meta = null
                            resumeFrom = 0
                            retry = true
                            return@use
                        }
                        range.total
                    } else {
                        response.header("Content-Length")?.toLongOrNull()
                            ?: body.contentLength().takeIf { it >= 0 }
                            ?: -1L
                    }
                    val updatedMeta = PartialDownloadMeta(
                        url = url,
                        etag = responseEtag ?: meta?.etag,
                        lastModified = response.header("Last-Modified")?.takeIf { it.isNotBlank() } ?: meta?.lastModified,
                        total = responseTotal
                    )
                    if (updatedMeta.etag != null || updatedMeta.lastModified != null) {
                        writePartialMeta(metaFile, updatedMeta)
                    }
                    meta = updatedMeta
                    val startAt = if (append) resumeFrom else 0L
                    var downloaded = startAt
                    if (responseTotal > 0) onProgress(downloaded, responseTotal)
                    FileOutputStream(partial, append).use { output ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(128 * 1024)
                            while (true) {
                                if (cancelRequested) throw IOException("Cancelled by user")
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                downloaded += read
                                onProgress(downloaded, responseTotal)
                            }
                            output.flush()
                        }
                    }
                    if (responseTotal > 0 && downloaded != responseTotal) {
                        throw IOException(
                            "Incomplete content download ($downloaded/$responseTotal bytes); " +
                                "the next attempt will resume."
                        )
                    }
                    onProgress(downloaded, if (responseTotal > 0) responseTotal else downloaded)
                    return
                }
            } finally {
                activeCalls.remove(call)
            }
            if (!retry) throw IOException("Content download ended unexpectedly")
        }
    }

    private suspend fun downloadViaManifest(
        resources: File,
        manifestUrl: String,
        manifestDownloadUrl: String,
        onProgress: (Long, Long) -> Unit,
        onLine: (String) -> Unit
    ): Set<String> {
        try {
            blobDir.mkdirs()
            val hashToPaths = ensureBlobs(blobDir, manifestUrl, manifestDownloadUrl, onProgress, onLine)
            materializeBlobs(blobDir, resources, hashToPaths, onLine)
            return hashToPaths.keys
        } catch (e: Exception) {
            if (cancelRequested) throw IOException("Cancelled by user")
            onLine("Could not download content: ${e.message}")
            throw IOException("Could not download server content: ${e.message}")
        }
    }

    private suspend fun ensureBlobs(
        blobDir: File,
        manifestUrl: String,
        manifestDownloadUrl: String,
        onProgress: (Long, Long) -> Unit,
        onLine: (String) -> Unit
    ): Map<String, List<String>> = withContext(Dispatchers.IO) {
        onLine("Downloading content manifest…")
        val manifestCall = contentHttp.newCall(
            Request.Builder().url(manifestUrl).withContentAuth().build()
        )
        activeCalls += manifestCall
        val manifestText = try {
            if (cancelRequested) throw IOException("Cancelled by user")
            manifestCall.execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) throw contentAuthRequired(resp.code)
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} downloading manifest")
                resp.body?.string() ?: throw IOException("Empty content manifest")
            }
        } finally {
            activeCalls.remove(manifestCall)
        }
        if (cancelRequested) throw IOException("Cancelled by user")
        val lines = manifestText.lineSequence().toList()
        if (lines.firstOrNull()?.trim() != "Robust Content Manifest 1")
            throw IOException("Unknown content manifest format")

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
        if (entries.isEmpty()) throw IOException("Content manifest is empty")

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

        onLine("Files: ${entries.size}, blobs: ${hashToPaths.size}, missing: ${todoHashes.size}.")
        if (todoHashes.isEmpty()) {
            onLine("All blobs are already on disk — no download needed.")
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
        val totalBytes = AtomicLong(0)
        val lastReport = AtomicLong(0)
        val batches = mutableListOf<Pair<List<String>, List<Int>>>()
        val chunk = 384
        var start = 0
        while (start < todoHashes.size) {
            val end = minOf(start + chunk, todoHashes.size)
            batches += todoHashes.subList(start, end) to todoIndices.subList(start, end)
            start = end
        }
        onLine("Downloading ${todoHashes.size} blobs in ${batches.size} parallel batches…")
        try {
            batches.map { (hashes, indices) ->
                async(Dispatchers.IO) {
                    if (cancelRequested) throw IOException("Cancelled by user")
                    val bodyBytes = ByteArray(indices.size * 4)
                    val bb = ByteBuffer.wrap(bodyBytes).order(ByteOrder.LITTLE_ENDIAN)
                    indices.forEach { bb.putInt(it) }
                    val request = Request.Builder()
                        .url(manifestDownloadUrl)
                        .withContentAuth()
                        .header("X-Robust-Download-Protocol", "1")
                        .header("Accept-Encoding", "identity")
                        .post(bodyBytes.toRequestBody("application/octet-stream".toMediaType()))
                        .build()
                    val call = contentHttp.newCall(request)
                    activeCalls += call
                    try {
                        if (cancelRequested) throw IOException("Cancelled by user")
                        call.execute().use { resp ->
                            if (resp.code == 401 || resp.code == 403) throw contentAuthRequired(resp.code)
                            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} downloading content")
                            if (resp.header("Content-Encoding")?.contains("zstd") == true)
                                throw IOException("Unexpected streaming zstd response")
                            val data = DataInputStream(BufferedInputStream(resp.body?.byteStream()!!, 1 shl 20))
                            val flags = data.readIntLe()
                            val preCompressed = (flags and 1) != 0
                            var seen = 0
                            for (hash in hashes) {
                                if (cancelRequested) throw IOException("Cancelled by user")
                                val length = data.readIntLe().toLong()
                                val compLen = if (preCompressed) data.readIntLe().toLong() else 0L
                                val storeRaw = !preCompressed || compLen == 0L
                                val target = if (storeRaw) File(blobDir, hash) else File(blobDir, "$hash.zst")
                                val part = File(blobDir, target.name + ".part")
                                try {
                                    FileOutputStream(part).use { out -> copyN(data, out, if (storeRaw) length else compLen) }
                                    if (cancelRequested) throw IOException("Cancelled by user")
                                    target.delete()
                                    part.renameTo(target)
                                } catch (e: Exception) {
                                    part.delete()
                                    throw e
                                }

                                val downloaded = totalBytes.addAndGet(length)
                                val previous = lastReport.get()
                                if (downloaded - previous >= 8L * 1024 * 1024 &&
                                    lastReport.compareAndSet(previous, downloaded)
                                ) onProgress(downloaded, 0L)
                                if (++seen % 512 == 0)
                                    onLine("Downloaded ~${downloaded / (1024 * 1024)} MB of ${todoHashes.size} blobs")
                            }
                        }
                    } finally {
                        activeCalls.remove(call)
                    }
                }
            }.awaitAll()
        } finally {
            // Every call unregisters itself; nothing needs clearing globally here.
        }
        onProgress(totalBytes.get(), 0L)
        onLine("Download complete: ~${totalBytes.get() / (1024 * 1024)} MB.")
    }

    private suspend fun decompressBlobs(blobDir: File, onLine: (String) -> Unit) = withContext(Dispatchers.IO) {
        val zstCount = blobDir.listFiles { f -> f.name.endsWith(".zst") }?.size ?: 0
        if (zstCount == 0) return@withContext
        onLine("Extracting $zstCount blobs (zstd, parallel)…")
        val code = exec(
            listOf(
                "/bin/sh", "-c",
                "cd /root/.ss14-blobs && find . -maxdepth 1 -type f -name '*.zst' -print0 | " +
                    "xargs -0 -r -n 64 -P 8 zstd -d -T1 --rm -f -q"
            ),
            onLine
        )
        if (code != 0) throw IOException("zstd exited with code $code")
    }

    private suspend fun materializeBlobs(
        blobDir: File,
        resources: File,
        hashToPaths: Map<String, List<String>>,
        onLine: (String) -> Unit
    ) = withContext(Dispatchers.IO) {
        val total = hashToPaths.values.sumOf { it.size }
        onLine("Materializing $total files from cache…")
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        val jobs = hashToPaths.flatMap { (hash, paths) -> paths.map { hash to it } }
        for (batch in jobs.chunked(256)) {
            if (cancelRequested) throw IOException("Cancelled by user")
            coroutineScope {
                batch.map { (hash, path) ->
                    async(Dispatchers.IO) {
                        if (cancelRequested) throw IOException("Cancelled by user")
                        val blob = File(blobDir, hash)
                        if (!blob.exists()) throw IOException("Missing blob $hash")
                        val target = safeChild(resources, path)
                        if (!(target.exists() && target.length() == blob.length())) {
                            target.parentFile?.mkdirs()
                            if (target.exists()) target.delete()
                            try {
                                Files.createLink(target.toPath(), blob.toPath())
                            } catch (e: Exception) {
                                blob.copyTo(target, overwrite = true)
                            }
                        }
                        done.incrementAndGet()
                    }
                }.awaitAll()
            }
            if (done.get() / 2000 != (done.get() - batch.size) / 2000) {
                onLine("Materializing: ${done.get()}/$total")
            }
        }
        // Blob cleanup is done by evictOldContents() after all retained content databases are
        // known; deleting unreferenced blobs here would wipe other servers' cached blobs.
    }

    private fun hasBlob(blobDir: File, hash: String): Boolean =
        File(blobDir, hash).exists() || File(blobDir, "$hash.zst").exists()

    private fun copyN(input: java.io.InputStream, output: java.io.OutputStream, count: Long) {
        val buf = ByteArray(64 * 1024)
        var remaining = count
        while (remaining > 0) {
            if (cancelRequested) throw IOException("Cancelled by user")
            val toRead = minOf(remaining, buf.size.toLong()).toInt()
            val n = input.read(buf, 0, toRead)
            if (n < 0) throw IOException("Unexpected end of content stream")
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
            throw IOException("Unsafe content path: $relative")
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
            onLine("SDL3 is already installed.")
            return@withContext
        }
        onLine("Installing SDL3 dependencies…")
        val sdlDeps = "libdecor-0-0 libdrm2 libgbm1 libpipewire-0.3-0t64 libsndio7.0 " +
            "libwayland-client0 libwayland-cursor0 libwayland-egl1 libxfixes3 libxss1 " +
            "libayatana-appindicator3-1 libudev1 libdbus-1-3 libegl1 libgles2 " +
            "libasound2t64 libpulse0"
        val depsCode = exec(
            listOf(
                "/bin/sh", "-lc",
                "PATH=/usr/sbin:/usr/bin:/sbin:/bin apt-get install -y --no-install-recommends $sdlDeps"
            ),
            onLine
        )
        if (depsCode != 0) {
            exec(
                listOf(
                    "/bin/sh", "-lc",
                    "PATH=/usr/sbin:/usr/bin:/sbin:/bin apt-get update -y && " +
                        "PATH=/usr/sbin:/usr/bin:/sbin:/bin apt-get install -y --no-install-recommends $sdlDeps"
                ),
                onLine
            )
        }
        onLine("Downloading SDL3 (libSDL3)…")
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
            throw IOException("Could not install SDL3 (code $code)")
        }
        onLine("SDL3 installed.")
    }

    private suspend fun ensureDotnet(onLine: (String) -> Unit) = withContext(Dispatchers.IO) {
        if (File(rootfsDir, "opt/dotnet/dotnet").exists()) {
            onLine(".NET runtime is already installed.")
            return@withContext
        }
        onLine("Installing .NET runtime (linux-arm64)…")
        val script = "mkdir -p /opt/dotnet && " +
            "curl -fsSL https://dot.net/v1/dotnet-install.sh -o /tmp/dotnet-install.sh && " +
            "bash /tmp/dotnet-install.sh --channel 10.0 --runtime dotnet --install-dir /opt/dotnet"
        val code = exec(listOf("/bin/sh", "-lc", script), onLine)
        if (code != 0 || !File(rootfsDir, "opt/dotnet/dotnet").exists()) {
            throw IOException(".NET runtime was not installed (code $code)")
        }
        onLine(".NET runtime installed.")
    }

    private data class ZipContentScan(
        val prefix: String,
        val totalBytes: Long
    )

    /**
     * Content zips can either contain the Resources tree at their root (Daiquiri and most
     * servers) or wrap it in a top-level `Resources/` directory (some stock/private builds).
     * Detect the wrapper so both layouts materialize directly into the active Resources tree,
     * and sum the uncompressed size of the entries we will write for extraction progress.
     */
    private fun scanContentZip(archive: File): ZipContentScan {
        return runCatching {
            ZipFile(archive).use { zip ->
                var rootContent = false
                var prefixedContent = false
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val name = entries.nextElement().name.replace('\\', '/').removePrefix("./")
                    if (name == "manifest.yml" || name == "Assemblies/Content.Client.dll") {
                        rootContent = true
                    } else if (name == "Resources/manifest.yml" ||
                        name == "Resources/Assemblies/Content.Client.dll"
                    ) {
                        prefixedContent = true
                    }
                }
                val prefix = if (prefixedContent && !rootContent) "Resources/" else ""
                var totalBytes = 0L
                val contentEntries = zip.entries()
                while (contentEntries.hasMoreElements()) {
                    val entry = contentEntries.nextElement()
                    if (entry.isDirectory) continue
                    val rawName = entry.name.replace('\\', '/').removePrefix("./")
                    if (prefix.isNotEmpty()) {
                        if (!rawName.startsWith(prefix)) continue
                        if (rawName.length == prefix.length) continue
                    }
                    totalBytes += entry.size.coerceAtLeast(0L)
                }
                ZipContentScan(prefix, totalBytes)
            }
        }.getOrDefault(ZipContentScan("", 0L))
    }

    private fun extractZip(
        archive: File,
        target: File,
        onProgress: ((Long, Long) -> Unit)? = null,
        onLine: ((String) -> Unit)? = null
    ) {
        val canonicalTarget = target.canonicalFile
        val scan = scanContentZip(archive)
        val prefix = scan.prefix
        if (prefix.isNotEmpty()) {
            Log.i("SS14Linux", "Stripping top-level '${prefix.trimEnd('/')}/' from content zip")
        }
        var extractedBytes = 0L
        var lastLoggedDecile = -1
        val report: (Long) -> Unit = { done ->
            val totalForUi = maxOf(scan.totalBytes, done)
            if (totalForUi > 0) onProgress?.invoke(done.coerceAtMost(totalForUi), totalForUi)
            if (scan.totalBytes > 0) {
                val percent = ((done * 100) / scan.totalBytes).toInt().coerceIn(0, 100)
                val decile = percent / 10
                if (decile != lastLoggedDecile) {
                    lastLoggedDecile = decile
                    onLine?.invoke("Extracting content: $percent%")
                }
            }
        }
        if (scan.totalBytes > 0) {
            onProgress?.invoke(0L, scan.totalBytes)
            onLine?.invoke("Extracting content: 0%")
            lastLoggedDecile = 0
        }
        ZipInputStream(BufferedInputStream(FileInputStream(archive))).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (cancelRequested) throw IOException("Cancelled by user")
                val rawName = entry.name.replace('\\', '/').removePrefix("./")
                val stripped = if (prefix.isNotEmpty() && rawName.startsWith(prefix)) {
                    rawName.substring(prefix.length)
                } else if (prefix.isNotEmpty()) {
                    // Wrapper metadata files outside Resources/ are not part of the resource tree.
                    null
                } else {
                    entry.name
                }
                val name = stripped?.let { normalizeName(it) }
                if (name != null) {
                    val outFile = File(target, name)
                    val safe = outFile.canonicalPath.startsWith(canonicalTarget.path + File.separator) ||
                        outFile.canonicalFile == canonicalTarget
                    if (!safe) throw IOException("Blocked path outside target: ${entry.name}")
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { output ->
                            val buffer = ByteArray(256 * 1024)
                            while (true) {
                                if (cancelRequested) throw IOException("Cancelled by user")
                                val read = zip.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                extractedBytes += read
                                report(extractedBytes)
                            }
                            output.flush()
                        }
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        if (cancelRequested) throw IOException("Cancelled by user")
        if (scan.totalBytes > 0) {
            onProgress?.invoke(scan.totalBytes, scan.totalBytes)
            if (lastLoggedDecile < 10) onLine?.invoke("Extracting content: 100%")
        }
    }

    /**
     * proot's seccomp acceleration is faster, but some Android kernels/device combinations cannot
     * use it (the launcher historically always set PROOT_NO_SECCOMP=1 as a workaround). Probe
     * once with a tiny command under a timeout and fall back safely if it fails or hangs.
     */
    @Volatile
    private var prootNoSeccomp: Boolean? = null

    private fun prootNeedsNoSeccomp(): Boolean {
        prootNoSeccomp?.let { return it }
        synchronized(this) {
            prootNoSeccomp?.let { return it }
            val needs = probeProotSeccomp()
            prootNoSeccomp = needs
            return needs
        }
    }

    private fun probeProotSeccomp(): Boolean {
        val command = buildProotCommand(listOf("/bin/echo", "ok"), emptyMap(), fakeRoot = false)
        val pb = ProcessBuilder(command)
        pb.redirectErrorStream(true)
        pb.environment().apply {
            put("LD_LIBRARY_PATH", prootDir.absolutePath)
            put("PROOT_TMP_DIR", tmpDir.absolutePath)
            put("PROOT_LOADER", prootLoader)
            put("TMPDIR", tmpDir.absolutePath)
            remove("PROOT_NO_SECCOMP")
        }
        var process: Process? = null
        return try {
            val p = pb.start()
            process = p
            runCatching { p.outputStream.close() }
            val finished = p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)
            if (!finished) {
                runCatching { p.destroyForcibly() }
                runCatching { p.waitFor(1, java.util.concurrent.TimeUnit.SECONDS) }
                Log.w("SS14Linux", "proot seccomp probe timed out; using PROOT_NO_SECCOMP=1")
                true
            } else if (p.exitValue() == 0) {
                Log.i("SS14Linux", "proot seccomp probe passed; using seccomp")
                false
            } else {
                Log.w("SS14Linux", "proot seccomp probe failed (exit ${p.exitValue()}); using PROOT_NO_SECCOMP=1")
                true
            }
        } catch (e: Exception) {
            Log.w("SS14Linux", "proot seccomp probe error (${e.message}); using PROOT_NO_SECCOMP=1")
            true
        } finally {
            runCatching { process?.inputStream?.close() }
        }
    }

    suspend fun exec(
        inner: List<String>,
        onLine: (String) -> Unit,
        extraEnv: Map<String, String> = emptyMap(),
        fakeRoot: Boolean = true,
        trackGame: Boolean = false,
        cancelable: Boolean = true,
        isCancelled: () -> Boolean = { false }
    ): Int = withContext(Dispatchers.IO) {
        if (!isReady()) throw IOException("Linux environment is not installed")
        if (cancelable && (cancelRequested || isCancelled())) throw IOException("Cancelled by user")
        baseDir.mkdirs()
        tmpDir.mkdirs()

        val command = buildProotCommand(inner, extraEnv, fakeRoot)
        Log.i("SS14Linux", "exec: " + command.joinToString(" "))
        val noSeccomp = prootNeedsNoSeccomp()
        val processBuilder = ProcessBuilder(command)
        processBuilder.redirectErrorStream(true)
        processBuilder.environment().apply {
            put("LD_LIBRARY_PATH", prootDir.absolutePath)
            put("PROOT_TMP_DIR", tmpDir.absolutePath)
            if (noSeccomp) put("PROOT_NO_SECCOMP", "1") else remove("PROOT_NO_SECCOMP")
            put("PROOT_LOADER", prootLoader)
            put("TMPDIR", tmpDir.absolutePath)
        }

        val process = processBuilder.start()
        if (trackGame) gameProcess = process
        val tracked = cancelable || trackGame
        if (tracked) {
            activeProcesses += process
            // Covers a cancel that raced with ProcessBuilder.start(): the flag is set before
            // the process handle is published, so either this check or requestCancel kills it.
            if (cancelRequested || isCancelled()) {
                runCatching { process.destroyForcibly() }
            }
        }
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
            if (tracked) activeProcesses.remove(process)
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
        command.addAll(listOf("-r", rootfsDir.absolutePath))
        val boundResources = activeResources
        if (boundResources != null && boundResources.isDirectory) {
            File(clientDir, "Resources").mkdirs()
            command.addAll(listOf("-b", "${boundResources.absolutePath}:/root/ss14/Resources"))
        }
        command.addAll(
            listOf(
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

    /**
     * Some servers host their build on a CDN that only serves private forks, which answers 401
     * unless the request carries HTTP Basic credentials. The user can save them in Options.
     */
    @Volatile
    private var contentAuthHeader: String? = null

    fun setContentAuth(user: String?, password: String?) {
        contentAuthHeader = if (!user.isNullOrBlank() && !password.isNullOrBlank()) {
            okhttp3.Credentials.basic(user, password)
        } else {
            null
        }
    }

    private fun Request.Builder.withContentAuth(): Request.Builder {
        contentAuthHeader?.let { header("Authorization", it) }
        return this
    }

    private fun contentAuthRequired(code: Int): IOException = IOException(
        dev.spacestation14.launcher.i18n.I18n.current[
            dev.spacestation14.launcher.i18n.Key.ERR_CONTENT_AUTH
        ].format(code)
    )

    private fun download(
        url: String,
        destination: File,
        onProgress: (Long, Long) -> Unit
    ) {
        if (cancelRequested) throw IOException("Cancelled by user")
        val request = Request.Builder().url(url).withContentAuth().build()
        val call = http.newCall(request)
        activeCalls += call
        try {
            call.execute().use { response ->
                if (response.code == 401 || response.code == 403) throw contentAuthRequired(response.code)
                if (!response.isSuccessful) throw IOException("HTTP ${response.code} downloading $url")
                val body = response.body ?: throw IOException("Empty response downloading $url")
                val total = body.contentLength()

                FileOutputStream(destination).use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(128 * 1024)
                        var downloaded = 0L
                        while (true) {
                            if (cancelRequested) throw IOException("Cancelled by user")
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
        } finally {
            activeCalls.remove(call)
            if (cancelRequested) runCatching { destination.delete() }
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
                    throw IOException("Blocked path outside rootfs: ${entry.name}")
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
        refreshDns(onLine)
        File(rootfsDir, ".distro").writeText(distro.name)
        File(rootfsDir, ".distro-installed").writeText(distro.displayName)
    }

    /**
     * The guest cannot use Android's resolver, and hardcoded public DNS (1.1.1.1/8.8.8.8) is
     * blocked on plenty of mobile networks. That made every server addressed by a hostname
     * unreachable while raw-IP servers still worked. Copy the DNS servers of the active network
     * into the rootfs before each launch and keep the public ones only as a fallback.
     */
    fun refreshDns(onLine: (String) -> Unit = {}) {
        val ipv4 = linkedSetOf<String>()
        val ipv6 = linkedSetOf<String>()
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val active = cm?.activeNetwork
            val props = active?.let { cm.getLinkProperties(it) }
            props?.dnsServers?.forEach { address ->
                val host = address.hostAddress?.substringBefore('%')?.takeIf { it.isNotBlank() }
                    ?: return@forEach
                if (host.contains(':')) ipv6.add(host) else ipv4.add(host)
            }
        }
        val servers = buildList {
            addAll(ipv4)
            addAll(ipv6)
            add("1.1.1.1")
            add("8.8.8.8")
        }
        val resolv = File(rootfsDir, "etc/resolv.conf")
        runCatching {
            resolv.parentFile?.mkdirs()
            resolv.writeText(servers.joinToString("") { "nameserver $it\n" })
            onLine("DNS configured: " + servers.joinToString(", "))
        }.onFailure { Log.w("SS14Linux", "cannot write resolv.conf", it) }

        // Without avahi the guest stalls for seconds on mdns lookups; files+dns is all it needs.
        val nsswitch = File(rootfsDir, "etc/nsswitch.conf")
        runCatching {
            if (!nsswitch.exists()) nsswitch.writeText("hosts: files dns\n")
        }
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
        const val GPU_EGL_LIB = "$GPU_MESA_PREFIX/lib/libEGL_mesa.so"
        const val GPU_EGL_JSON = "/usr/local/share/glvnd/egl_vendor.d/50_mesa.json"
        const val GPU_WAYLAND_CLIENT = "/usr/local/lib64/libwayland-client.so.0"
        const val GPU_WAYLAND_CURSOR = "/usr/local/lib64/libwayland-cursor.so.0"
        const val GPU_WAYLAND_EGL = "/usr/local/lib64/libwayland-egl.so.1"

        const val GPU_PANVK_LIB = "/usr/local/lib64/libvulkan_panfrost.so"
        const val PANVK_ICD_JSON = "/usr/local/share/vulkan/icd.d/panfrost_icd.aarch64.json"
        const val GPU_API_VERSION = "1.4.363"

        const val GPU_TURNIP_LIB = "/usr/local/lib64/libvulkan_freedreno.so"
        const val TURNIP_ICD_JSON = "/usr/local/share/vulkan/icd.d/freedreno_icd.aarch64.json"
        const val TURNIP_API_VERSION = "1.4.368"
        const val TURNIP_URL =
            "https://github.com/lfdevs/mesa-for-android-container/releases/download/" +
                "turnip-27.0.0-devel-20261129-r1/vulkan-freedreno-1-27.0.0-94-aarch64.pkg.tar.xz"
        const val TURNIP_PACKAGE_SHA = "036b2af7b79a7cbbf6b5a0def51ba90df715537b30d8bf193ba50a649c6b8b37"
        const val TURNIP_LIB_SHA = "9d998deecfdb2240ce2077628db19dc6d8b1d428abdc0f085303b2c7aae02a9c"

        const val GPU_SPIRV_LIB = "/usr/local/lib64/libSPIRV-Tools.so"

        const val ZINK_MARKER = "$GPU_MESA_PREFIX/zink-27-p1.ok"
        const val PANVK_MARKER = "$GPU_MESA_PREFIX/panvk-27.ok"
        const val TURNIP_MARKER = "$GPU_MESA_PREFIX/turnip-27.ok"

        /** Recently used server content databases kept on disk (older ones are evicted LRU). */
        const val MAX_CACHED_CONTENTS = 4
    }
}