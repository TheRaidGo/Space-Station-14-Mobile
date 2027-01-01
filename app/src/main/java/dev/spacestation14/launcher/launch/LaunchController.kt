package dev.spacestation14.launcher.launch

import dev.spacestation14.launcher.data.local.SettingsStore
import dev.spacestation14.launcher.data.repo.AccountRepository
import dev.spacestation14.launcher.data.repo.ServerRepository
import dev.spacestation14.launcher.data.model.ServerAuth
import dev.spacestation14.launcher.data.model.ServerInfo
import dev.spacestation14.launcher.Config
import dev.spacestation14.launcher.i18n.I18n
import dev.spacestation14.launcher.i18n.Key
import dev.spacestation14.launcher.i18n.Strings
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import dev.spacestation14.launcher.MainActivity
import dev.spacestation14.launcher.engine.EngineManager
import dev.spacestation14.launcher.linux.GpuDetector
import dev.spacestation14.launcher.linux.GpuDriver
import dev.spacestation14.launcher.linux.LinuxEnvironment
import dev.spacestation14.launcher.linux.resolveDistro
import dev.spacestation14.launcher.wl.WlServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

enum class StageState { PENDING, ACTIVE, DONE, ERROR }

class LaunchController(
    private val settingsStore: SettingsStore,
    private val linuxEnvironment: LinuxEnvironment,
    private val engineManager: EngineManager,
    private val serverRepository: ServerRepository,
    private val accountRepository: AccountRepository,
    private val wlServer: WlServer,
    private val appContext: android.content.Context,
    private val logArchive: LogArchive
) {
    data class Stage(val name: String, val state: StageState = StageState.PENDING)

    data class UiState(
        val active: Boolean = false,
        val title: String = "",
        val stages: List<Stage> = defaultStages(),
        val fraction: Float? = null,
        val log: List<String> = emptyList(),
        val finished: Boolean = false,
        val exitCode: Int? = null,
        val error: String? = null,
        /** True when the client process died while its window was still open. */
        val crashed: Boolean = false
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()

    // Log lines arrive hundreds per second from apt/the client. Publishing each one rebuilds the
    // whole Compose tree, so batch them and publish at most ~12 times a second.
    private val logLock = Any()
    private val pendingLog = ArrayList<String>()
    private var lastProgressTime = 0L
    private var lastProgressFraction: Float? = null

    init {
        scope.launch {
            while (true) {
                delay(80)
                flushLog()
            }
        }
    }

    private fun flushLog() {
        val batch = synchronized(logLock) {
            if (pendingLog.isEmpty()) return
            val lines = pendingLog.toList()
            pendingLog.clear()
            lines
        }
        _state.update { current ->
            current.copy(log = (current.log + batch).takeLast(2000))
        }
    }

    private val _gameStarted = MutableStateFlow(0L)
    val gameStarted = _gameStarted.asStateFlow()

    private var job: Job? = null
    /** Incremented for every start/cancel so a cancelled pipeline can never touch new state. */
    private var launchGeneration = 0L
    @Volatile private var gameActive = false
    @Volatile private var runningAddress: String? = null
    private var pendingAddress: String? = null
    private var pendingTitle: String? = null
    private var audioBridge: dev.spacestation14.launcher.audio.AudioBridge? = null

    @Volatile
    var currentTitle: String = I18n.current[Key.TITLE_GAME]
        private set

    fun start(address: String, title: String? = null) {
        // Every Join tap restarts the whole launch from scratch, even for the same server or
        // while a previous launch/client is still running.
        Log.i("SS14Run", "start requested: $address")
        launchGeneration++
        _gameStarted.value = 0L
        linuxEnvironment.requestCancel()
        job?.cancel()
        engineManager.cancelActive()
        linuxEnvironment.killGame()
        runCatching { dev.spacestation14.launcher.ui.game.GameActivity.closeActive() }
        pendingAddress = null
        pendingTitle = null
        gameActive = false
        runningAddress = null
        runCatching { audioBridge?.stop() }
        audioBridge = null
        beginPipeline(address, title)
    }

    private fun beginPipeline(address: String, title: String?) {
        currentTitle = title?.takeIf { it.isNotBlank() } ?: address
        runningAddress = address
        val generation = ++launchGeneration
        val previous = job
        _state.value = UiState(
            active = true,
            title = currentTitle,
            stages = defaultStages(I18n.current)
        )
        job = scope.launch {
            // Wait for a just-cancelled pipeline to unwind before clearing its cancel flag and
            // reusing shared files/network state; otherwise it could race with the new launch.
            if (previous != null) {
                previous.cancel()
                withTimeoutOrNull(4000) { previous.join() }
            }
            if (generation != launchGeneration) return@launch
            linuxEnvironment.resetCancel()
            lastProgressTime = 0
            lastProgressFraction = null
            synchronized(logLock) { pendingLog.clear() }
            runPipeline(address, generation)
        }
    }

    private fun openGameActivity() {
        runCatching {
            Log.i("SS14Run", "opening GameActivity")
            appContext.startActivity(
                dev.spacestation14.launcher.ui.game.GameActivity.createIntent(appContext, currentTitle)
            )
        }.onFailure { Log.e("SS14Run", "openGameActivity failed", it) }
    }

    fun cancel() {
        // Actually stop the pipeline: invalidate the run, signal cooperative checks and abort
        // blocking OkHttp calls/processes before cancelling the coroutine. Leave job referenced
        // so the next launch can wait for this one to fully unwind.
        launchGeneration++
        _gameStarted.value = 0L
        linuxEnvironment.requestCancel()
        job?.cancel()
        engineManager.cancelActive()
        linuxEnvironment.killGame()
        pendingAddress = null
        pendingTitle = null
        gameActive = false
        runningAddress = null
        runCatching { audioBridge?.stop() }
        audioBridge = null
        _state.update {
            it.copy(
                active = true,
                finished = true,
                title = I18n.current[Key.TITLE_CANCELLED],
                error = null,
                crashed = false,
                stages = it.stages.map { s -> if (s.state == StageState.ACTIVE) s.copy(state = StageState.DONE) else s }
            )
        }
    }

    private fun bringLauncherToFront() {
        runCatching {
            Log.i("SS14Run", "bringing launcher to front")
            // MainActivity is singleTask, so NEW_TASK reuses its existing task instead of
            // stacking duplicate MainActivity instances (which previously left a stale splash
            // screen and a broken task).
            val intent = Intent(appContext, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            appContext.startActivity(intent)
        }.onFailure { Log.e("SS14Run", "bringLauncherToFront failed", it) }
    }

    fun dismiss() {
        _state.update { it.copy(active = false) }
    }

    /**
     * Stops the active client process, any in-flight launch work and the audio bridge.
     * Used when the game window is closed/swiped away, not when switching to a new launch
     * (the caller then decides whether to touch the UI state).
     */
    private fun stopRunningGame(closeWindow: Boolean) {
        launchGeneration++
        _gameStarted.value = 0L
        linuxEnvironment.requestCancel()
        job?.cancel()
        engineManager.cancelActive()
        linuxEnvironment.killGame()
        pendingAddress = null
        pendingTitle = null
        gameActive = false
        runningAddress = null
        runCatching { audioBridge?.stop() }
        audioBridge = null
        if (closeWindow) runCatching { dev.spacestation14.launcher.ui.game.GameActivity.closeActive() }
    }

    /**
     * The game window was closed, swiped out of recents or minimized to the background: the
     * guest process, audio track and launch pipeline must stop with it so the game cannot
     * keep running invisibly in the background.
     */
    fun onGameWindowDestroyed() {
        Log.i("SS14Run", "game window closed/backgrounded; stopping client")
        stopRunningGame(closeWindow = false)
        _state.update {
            it.copy(
                active = false,
                finished = false,
                crashed = false,
                error = null,
                exitCode = null,
                fraction = null
            )
        }
    }

    /**
     * User acknowledged a client crash (or stuck window) from the game window: stop whatever
     * is still running, close it, return to the launcher and clear the end state.
     */
    fun exitGame() {
        stopRunningGame(closeWindow = true)
        bringLauncherToFront()
        _state.update {
            it.copy(
                active = false,
                finished = false,
                crashed = false,
                error = null,
                exitCode = null,
                fraction = null
            )
        }
    }

    /**
     * Skip hides the progress overlay but keeps the launch running; if the client is
     * already up, open its window right away.
     */
    fun skipStages() {
        dismiss()
        if (gameActive && linuxEnvironment.isGameRunning) openGameActivity()
    }

    /**
     * One-shot acknowledgement for [gameStarted]. LauncherApp recomposes whenever the launcher is
     * brought back to the front; without clearing the event it would start a second GameActivity
     * (a second identical window) long after the game is already open.
     */
    fun consumeGameStarted() {
        _gameStarted.value = 0L
    }

    fun logText(): String {
        synchronized(logLock) {
            val all = _state.value.log + pendingLog
            return all.takeLast(2000).joinToString("\n")
        }
    }

    private fun append(line: String) {
        Log.i("SS14Run", line)
        logArchive.append(line)
        synchronized(logLock) { pendingLog.add(line) }
    }

    private fun setStage(index: Int, title: String) {
        flushLog()
        _state.update { current ->
            current.copy(
                title = title,
                fraction = null,
                stages = current.stages.mapIndexed { i, stage ->
                    when {
                        i < index -> stage.copy(state = StageState.DONE)
                        i == index -> stage.copy(state = StageState.ACTIVE)
                        else -> stage.copy(state = StageState.PENDING)
                    }
                }
            )
        }
    }

    private fun markError(message: String) {
        flushLog()
        _state.update { current ->
            current.copy(
                error = message,
                finished = true,
                stages = current.stages.map {
                    if (it.state == StageState.ACTIVE) it.copy(state = StageState.ERROR) else it
                }
            )
        }
    }

    private fun parallelJobCount(): Int =
        (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)

    /** Same 8 GB ballpark as the native Android port: skip eager RSI/sprite preloading. */
    private fun isConstrainedMemoryDevice(): Boolean = try {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        info.totalMem > 0 && info.totalMem <= 8_400L * 1024 * 1024
    } catch (_: Throwable) {
        false
    }

    private fun progress(downloaded: Long, total: Long) {
        val fraction = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else null
        val now = SystemClock.uptimeMillis()
        // Download chunks arrive every few KB: coalesce to ~10 updates/sec (the bar cannot show
        // more than that anyway) and always let the final 100% through.
        if (now - lastProgressTime < 100 && (fraction ?: 0f) < 1f) return
        if (fraction == lastProgressFraction) return
        lastProgressTime = now
        lastProgressFraction = fraction
        _state.update { it.copy(fraction = fraction) }
    }

    private suspend fun runPipeline(address: String, generation: Long) {
        val settings = settingsStore.current()
        I18n.setLanguage(settings.language)
        val s = I18n.current
        // Private-fork CDNs answer 401 without HTTP Basic credentials; the user saves them in Options.
        linuxEnvironment.setContentAuth(settings.contentUser, settings.contentPass)
        val logLine: (String) -> Unit = { line -> if (generation == launchGeneration) append(line) }
        val onProgress: (Long, Long) -> Unit = { downloaded, total ->
            if (generation == launchGeneration) progress(downloaded, total)
        }
        fun ensureActive() {
            if (generation != launchGeneration || linuxEnvironment.cancelRequested) {
                throw CancellationException("Cancelled by user")
            }
        }
        _state.value = UiState(active = true, stages = defaultStages(s))
        // Set when the client dies on its own while its window is up, so the finally block keeps
        // that window (showing the reason) instead of jumping back to the launcher.
        var crashedExit = false
        try {
            setStage(0, s[Key.STAGE_SERVER_INFO])
            ensureActive()
            val hubUrl = settings.hubUrl
            // Retry transient hub failures a few times before failing the launch.
            var fetchedInfo: ServerInfo? = null
            var lastInfoError: Exception? = null
            for (attempt in 0 until 3) {
                ensureActive()
                try {
                    fetchedInfo = serverRepository.serverInfo(hubUrl, address)
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastInfoError = e
                    logLine(s[Key.LOG_SERVER_INFO_RETRY].format(e.message ?: e.javaClass.simpleName))
                    if (attempt < 2) {
                        ensureActive()
                        delay(1500)
                    }
                }
            }
            var info: ServerInfo = fetchedInfo
                ?: throw (lastInfoError ?: IOException(s[Key.ERR_NO_SERVER_INFO]))
            var waitingLogged = false
            while (info.build?.engineVersion.isNullOrBlank()) {
                if (!waitingLogged) {
                    logLine(s[Key.LOG_WAITING_ENGINE_VERSION])
                    waitingLogged = true
                }
                ensureActive()
                delay(1500)
                ensureActive()
                try {
                    info = serverRepository.serverInfo(hubUrl, address)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // A dropped Wi-Fi packet must not abort the wait for the server's engine
                    // version; keep polling like the official launcher does.
                    logLine(s[Key.LOG_SERVER_INFO_RETRY].format(e.message ?: e.javaClass.simpleName))
                }
            }
            val connect = info.connectAddress?.takeIf { it.isNotBlank() } ?: address
            val build = info.build
            val account = runCatching { accountRepository.current() }.getOrNull()
            val authMode = info.auth?.mode
            val authEnabled = authMode != null && authMode != ServerAuth.MODE_DISABLED
            val authToken = if (authEnabled) account?.token else null
            val authPubKey = if (authEnabled) info.auth?.publicKey else null
            val authServer = if (authEnabled) Config.AUTH_URL else null
            val authUserId = if (authEnabled) account?.userId else null
            val username = account?.username
            val apiBase = ss14ApiBase(connect)
            val manifestUrl = build?.manifestUrl?.takeIf { it.isNotBlank() }
                ?: build?.takeIf { it.acz }?.let { "${apiBase}manifest.txt" }
            val manifestDownloadUrl = build?.manifestDownloadUrl?.takeIf { it.isNotBlank() }
                ?: build?.takeIf { it.acz }?.let { "${apiBase}download" }
            val downloadUrl = build?.downloadUrl?.takeIf { it.isNotBlank() }
                ?: build?.takeIf { it.acz }?.let { "${apiBase}client.zip" }
            val manifestHash = build?.manifestHash?.takeIf { it.isNotBlank() }
                ?: build?.hash?.takeIf { it.isNotBlank() }
            val engineVersion = build?.engineVersion?.takeIf { it.isNotBlank() }
                ?: throw IOException(s[Key.ERR_NO_ENGINE_VERSION])
            logLine(s[Key.LOG_SERVER_LINE].format(address))
            logLine(s[Key.LOG_ENGINE_LINE].format(engineVersion, build?.forkId ?: "?"))

            val env = linuxEnvironment
            val distro = resolveDistro(settings.distro, env.installedDistro())

            // Hostname servers failed while raw-IP servers worked: make DNS resolution visible in
            // the log instead of leaving the user with a silent client-side failure.
            if (env.isReady()) {
                val host = connect.substringAfter("://", connect)
                    .substringBefore('/')
                    .substringBefore('?')
                    .substringBefore(':')
                if (host.isNotBlank() && !host.isNumericHost()) {
                    logLine(s[Key.LOG_DNS_CHECK].format(host))
                    runCatching {
                        // Bound the lookup: a broken guest resolver must not hang the pipeline.
                        env.exec(listOf("/bin/sh", "-c", "timeout 8 getent hosts $host"), logLine)
                    }
                }
            }

            setStage(1, s[Key.STAGE_PROOT])
            ensureActive()
            if (!env.isProotInstalled()) env.installProot(logLine) else logLine(s[Key.LOG_PROOT_INSTALLED])

            setStage(2, s[Key.STAGE_ROOTFS])
            ensureActive()
            if (!env.isRootfsInstalled()) {
                env.installDistro(distro, false, onProgress, logLine)
            } else {
                logLine(s[Key.LOG_ROOTFS_INSTALLED])
            }

            setStage(3, s[Key.STAGE_PACKAGES])
            ensureActive()
            env.installPackages(distro, logLine)

            setStage(4, s[Key.STAGE_GPU])
            ensureActive()
            val gpu = GpuDetector.detect()
            env.configureGpu(gpu, logLine)
            // Renderer choice is independent of performance mode: performance mode only drops
            // audio/effects, so a device with a good GPU keeps it.
            val wantGpu = settings.gpuAcceleration && gpu.driver != GpuDriver.SOFTWARE
            val gpuAccel = if (wantGpu) env.ensureGpuStack(gpu, logLine) else false

            setStage(5, "${s[Key.STAGE_ENGINE]} $engineVersion")
            ensureActive()
            val resolved = engineManager.resolve(engineVersion, "linux-arm64")
                ?: throw IOException(s[Key.ERR_NO_LINUX_ARM64].format(engineVersion))
            val engineDir = engineManager.installDir(resolved.version, resolved.platform)
            if (!engineManager.isInstalled(resolved.version, resolved.platform)) {
                engineManager.install(
                    resolved,
                    isCancelled = {
                        generation != launchGeneration || linuxEnvironment.cancelRequested
                    },
                    onProgress = onProgress
                )
            } else {
                logLine(s[Key.LOG_ENGINE_CACHED].format(resolved.platform))
            }

            setStage(6, s[Key.STAGE_CONTENT])
            ensureActive()
            val baseCommand = env.prepareClient(
                engineDir,
                manifestUrl,
                manifestDownloadUrl,
                manifestHash,
                downloadUrl,
                onProgress,
                logLine
            )
            val command = buildString {
                append(baseCommand)
                append(" --launcher --connect-address {connect}")
                append(" --ss14-address '$address'")
                append(" --cvar display.compat=false")
                append(" --cvar launch.launcher=true")
                append(" --cvar net.max_connections=4")
                // Mobile-friendly baseline (mirrors the native Android port's safe defaults):
                // cap at 60 FPS without guest vsync, bound parallel prototype/event work and
                // avoid unneeded network logging.
                append(" --cvar display.vsync=false")
                append(" --cvar display.max_fps=60")
                append(" --cvar thread.parallel_count=${parallelJobCount()}")
                append(" --cvar res.texturepreloadingenabled=true")
                append(" --cvar net.logging=false")
                if (isConstrainedMemoryDevice()) {
                    append(" --cvar res.rsipreloadingenabled=false")
                    append(" --cvar res.spritepreloadingenabled=false")
                }
                if (settings.performanceMode) {
                    append(" --cvar tts.enabled=false")
                    append(" --cvar hud.fps_counter_visible=false")
                    append(" --cvar light.soft_shadows=false")
                    append(" --cvar light.blur=false")
                    append(" --cvar light.ambient_occlusion=false")
                    append(" --cvar light.resolution_scale=0.35")
                    append(" --cvar light.max_shadowcasting_lights=8")
                    append(" --cvar light.max_light_count=256")
                    append(" --cvar light.max_occluder_count=512")
                    append(" --cvar parallax.low_quality=true")
                    append(" --cvar particles.quality=0")
                    append(" --cvar audio.hrtf=false")
                }
                engineVersion.takeIf { it.isNotBlank() }?.let { append(" --cvar build.engine_version=$it") }
                manifestHash?.let { append(" --cvar build.manifest_hash=$it") }
                build?.version?.takeIf { it.isNotBlank() }?.let { append(" --cvar build.version=$it") }
                build?.forkId?.takeIf { it.isNotBlank() }?.let { append(" --cvar build.fork_id=$it") }
                manifestUrl?.let { append(" --cvar build.manifest_url=$it") }
                manifestDownloadUrl?.let { append(" --cvar build.manifest_download_url=$it") }
                downloadUrl?.let { append(" --cvar build.download_url=$it") }
                build?.hash?.takeIf { it.isNotBlank() }?.let { append(" --cvar build.hash=$it") }
            }
            runCatching { settingsStore.setLaunchCommand(command) }

            setStage(7, s[Key.STAGE_LAUNCH])
            ensureActive()
            logLine(s[Key.LOG_OUTPUT_MODE].format("Wayland"))
            logLine(if (gpuAccel) s[Key.LOG_GPU_ON] else s[Key.LOG_GPU_OFF])
            try {
                wlServer.start()
            } catch (e: Exception) {
                // If the compositor socket cannot be created the client would only ever report
                // "wayland not available" and exit; surface the real reason and stop here.
                throw IOException("Wayland compositor failed to start: ${e.message}")
            }
            runCatching {
                val km = linuxEnvironment.ensureKeymap(logLine)
                if (km != null) wlServer.server.input.setKeymap(km)
            }
            val audio = settings.gameAudio
            var bridge: dev.spacestation14.launcher.audio.AudioBridge? = null
            if (audio) {
                env.startAudio(logLine)
                bridge = dev.spacestation14.launcher.audio.AudioBridge(env.audioFifo).also { it.start() }
                audioBridge = bridge
            }
            gameActive = true
            val launchEnded = AtomicBoolean(false)
            scope.launch {
                try {
                    if (generation != launchGeneration || linuxEnvironment.cancelRequested) return@launch
                    val code = env.launch(
                        commandLine = command,
                        connectUri = connect,
                        onLine = logLine,
                        authToken = authToken,
                        authPubKey = authPubKey,
                        authServer = authServer,
                        authUserId = authUserId,
                        username = username,
                        gpuAccel = gpuAccel,
                        gpuDriver = gpu.driver,
                        // Must match whether PulseAudio was actually started: pointing OpenAL at a
                        // missing Pulse server made the client abort while loading audio.
                        audio = audio,
                        performance = settings.performanceMode,
                        isCancelled = {
                            generation != launchGeneration || linuxEnvironment.cancelRequested
                        }
                    )
                    if (generation != launchGeneration) return@launch
                    logLine(s[Key.LOG_GAME_EXITED].format(code))
                    _state.update { it.copy(exitCode = code) }
                    val cancelled = linuxEnvironment.cancelRequested
                    val switching = pendingAddress != null
                    if (code != 0 && !cancelled && !switching) {
                        // The client died with its window still open. Do not silently dump the user
                        // back into the launcher: keep that window up so GameActivity can show the
                        // real reason and a copyable tail of the log.
                        crashedExit = true
                        _state.update {
                            it.copy(
                                active = true,
                                finished = true,
                                crashed = true,
                                title = s[Key.TITLE_CLIENT_EXITED],
                                error = s[Key.ERR_CLIENT_EXITED].format(code)
                            )
                        }
                    }
                } catch (e: Exception) {
                    if (generation == launchGeneration) {
                        logLine(s[Key.LOG_GAME_ERROR].format(e.message))
                    }
                } finally {
                    launchEnded.set(true)
                    if (generation == launchGeneration) {
                        gameActive = false
                        runningAddress = null
                        bridge?.stop()
                        if (audioBridge === bridge) audioBridge = null
                        if (!crashedExit) {
                            runCatching { dev.spacestation14.launcher.ui.game.GameActivity.closeActive() }
                            bringLauncherToFront()
                        }
                        val nextAddress = pendingAddress
                        if (nextAddress != null) {
                            val nextTitle = pendingTitle
                            pendingAddress = null
                            pendingTitle = null
                            beginPipeline(nextAddress, nextTitle)
                        }
                    } else {
                        bridge?.stop()
                        if (audioBridge === bridge) audioBridge = null
                    }
                }
            }
            delay(2500)
            if (generation != launchGeneration) return
            // On the very first launch the proot probe can take a few seconds before the client
            // process exists, so wait for the process (or for the launch to fail/exit) instead of
            // opening a dead GameActivity window that never shows a game.
            var waited = 0
            while (generation == launchGeneration &&
                !linuxEnvironment.isGameRunning &&
                !launchEnded.get() &&
                waited < 15_000
            ) {
                delay(200)
                waited += 200
            }
            if (generation != launchGeneration) return
            if (!linuxEnvironment.isGameRunning) {
                logLine(s[Key.ERR_CLIENT_EXITED].format(-1))
                Log.i("SS14Run", "client not running; not opening GameActivity")
                return
            }
            Log.i("SS14Run", "client running; emitting gameStarted")
            _state.update {
                it.copy(
                    finished = true,
                    title = s[Key.TITLE_GAME_STARTED],
                    stages = it.stages.map { stage -> if (stage.state == StageState.ACTIVE) stage.copy(state = StageState.DONE) else stage }
                )
            }
            _gameStarted.value = System.currentTimeMillis()
        } catch (e: Exception) {
            // A cancelled/superseded pipeline must never overwrite the state of a newer launch.
            if (generation != launchGeneration) return
            if (e is CancellationException || linuxEnvironment.cancelRequested) {
                logLine(s[Key.LOG_CANCELLED])
                _state.update { it.copy(active = true, finished = true, title = s[Key.TITLE_CANCELLED], error = null) }
            } else {
                logLine(s[Key.LOG_ERROR_PREFIX].format(e.message))
                markError(e.message ?: s[Key.ERR_NO_SERVER_INFO])
            }
        }
    }

    companion object {
        fun defaultStages(s: Strings = I18n.current): List<Stage> = listOf(
            s[Key.STAGE_SERVER_INFO],
            s[Key.STAGE_PROOT],
            s[Key.STAGE_ROOTFS],
            s[Key.STAGE_PACKAGES],
            s[Key.STAGE_GPU],
            s[Key.STAGE_ENGINE],
            s[Key.STAGE_CONTENT],
            s[Key.STAGE_LAUNCH]
        ).map { Stage(it) }

        private fun ss14ApiBase(address: String): String {
            val trimmed = address.trim()
            val scheme = when {
                trimmed.startsWith("ss14s://", ignoreCase = true) -> "https://"
                trimmed.startsWith("ss14://", ignoreCase = true) -> "http://"
                else -> "http://"
            }
            val rest = trimmed.substringAfter("://", trimmed)
            val hostPort = rest.substringBefore('/').substringBefore('?')
            return "$scheme$hostPort/"
        }
    }
}

private val IPV4_REGEX = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

/** True for raw IPv4/IPv6 literals, which need no name resolution inside the guest. */
private fun String.isNumericHost(): Boolean = IPV4_REGEX.matches(this) || contains(':')
