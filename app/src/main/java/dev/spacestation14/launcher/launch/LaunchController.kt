package dev.spacestation14.launcher.launch

import dev.spacestation14.launcher.data.local.SettingsStore
import dev.spacestation14.launcher.data.repo.AccountRepository
import dev.spacestation14.launcher.data.repo.ServerRepository
import dev.spacestation14.launcher.data.model.ServerAuth
import dev.spacestation14.launcher.Config
import android.content.Intent
import android.util.Log
import dev.spacestation14.launcher.MainActivity
import dev.spacestation14.launcher.engine.EngineManager
import dev.spacestation14.launcher.linux.DistroKind
import dev.spacestation14.launcher.linux.GpuDetector
import dev.spacestation14.launcher.linux.GpuDriver
import dev.spacestation14.launcher.linux.LinuxEnvironment
import dev.spacestation14.launcher.wl.WlServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

enum class StageState { PENDING, ACTIVE, DONE, ERROR }

class LaunchController(
    private val settingsStore: SettingsStore,
    private val linuxEnvironment: LinuxEnvironment,
    private val engineManager: EngineManager,
    private val serverRepository: ServerRepository,
    private val accountRepository: AccountRepository,
    private val wlServer: WlServer,
    private val appContext: android.content.Context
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
        val error: String? = null
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()

    private val _gameStarted = MutableStateFlow(0L)
    val gameStarted = _gameStarted.asStateFlow()

    private var job: Job? = null
    @Volatile private var gameActive = false
    @Volatile private var runningAddress: String? = null
    private var pendingAddress: String? = null
    private var pendingTitle: String? = null
    private var audioBridge: dev.spacestation14.launcher.audio.AudioBridge? = null

    @Volatile
    var currentTitle: String = "Игра"
        private set

    fun start(address: String, title: String? = null) {
        if (gameActive) {
            if (!linuxEnvironment.isGameRunning) {
                // The client died without cleaning up: start fresh.
                gameActive = false
                runningAddress = null
                beginPipeline(address, title)
                return
            }
            if (address == runningAddress) {
                // Same server: just bring the running client back to the front.
                currentTitle = title?.takeIf { it.isNotBlank() } ?: currentTitle
                openGameActivity()
            } else {
                // Different server: stop the old client, then launch the new one.
                pendingAddress = address
                pendingTitle = title
                linuxEnvironment.killGame()
            }
            return
        }
        if (job?.isActive == true) {
            // A launch is already in progress: surface its progress overlay again.
            _state.update { it.copy(active = true) }
            return
        }
        beginPipeline(address, title)
    }

    private fun beginPipeline(address: String, title: String?) {
        currentTitle = title?.takeIf { it.isNotBlank() } ?: address
        runningAddress = address
        linuxEnvironment.resetCancel()
        job = scope.launch { runPipeline(address) }
    }

    private fun openGameActivity() {
        runCatching {
            appContext.startActivity(
                dev.spacestation14.launcher.ui.game.GameActivity.createIntent(appContext, currentTitle)
            )
        }
    }

    fun cancel() {
        linuxEnvironment.requestCancel()
        _state.update {
            it.copy(
                active = true,
                finished = true,
                title = "Отменено",
                error = null,
                stages = it.stages.map { s -> if (s.state == StageState.ACTIVE) s.copy(state = StageState.DONE) else s }
            )
        }
    }

    private fun bringLauncherToFront() {
        runCatching {
            val intent = Intent(appContext, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
            appContext.startActivity(intent)
        }
    }

    fun dismiss() {
        _state.update { it.copy(active = false) }
    }

    /**
     * One-shot acknowledgement for [gameStarted]. LauncherApp recomposes whenever the launcher is
     * brought back to the front; without clearing the event it would start a second GameActivity
     * (a second identical window) long after the game is already open.
     */
    fun consumeGameStarted() {
        _gameStarted.value = 0L
    }

    fun logText(): String = _state.value.log.joinToString("\n")

    private fun append(line: String) {
        Log.i("SS14Run", line)
        _state.update { it.copy(log = (it.log + line).takeLast(2000)) }
    }

    private fun setStage(index: Int, title: String) {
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

    private fun progress(downloaded: Long, total: Long) {
        _state.update {
            it.copy(fraction = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else null)
        }
    }

    private suspend fun runPipeline(address: String) {
        _state.value = UiState(active = true, stages = defaultStages())
        try {
            setStage(0, "Получение информации о сервере")
            val settings = settingsStore.current()
            val hubUrl = settings.hubUrl
            val info = serverRepository.serverInfo(hubUrl, address)
                ?: throw IOException("Сервер не вернул информацию")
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
            val engineVersion = build?.engineVersion
                ?: throw IOException("Сервер не сообщил версию движка")
            append("Сервер: $address")
            append("Движок: $engineVersion, fork=${build?.forkId ?: "?"}")

            val env = linuxEnvironment
            val distro = DistroKind.UBUNTU_2404

            setStage(1, "Установка proot")
            if (!env.isProotInstalled()) env.installProot(::append) else append("proot уже установлен.")

            setStage(2, "Развёртывание rootfs")
            if (!env.isRootfsInstalled()) {
                env.installDistro(distro, false, ::progress, ::append)
            } else {
                append("rootfs уже установлен.")
            }

            setStage(3, "Установка пакетов")
            env.installPackages(distro, ::append)

            setStage(4, "Настройка GPU")
            val gpu = GpuDetector.detect()
            env.configureGpu(gpu, ::append)
            val wayland = settings.displayBackend == "wayland"
            val wantGpu = wayland && settings.gpuAcceleration && gpu.driver == GpuDriver.PANVK_ZINK
            val gpuAccel = if (wantGpu) env.ensureGpuStack(::append) else false

            setStage(5, "Установка движка $engineVersion")
            val resolved = engineManager.resolve(engineVersion, "linux-arm64")
                ?: throw IOException("Нет сборки linux-arm64 для движка $engineVersion")
            val engineDir = engineManager.installDir(resolved.version, resolved.platform)
            if (!engineManager.isInstalled(resolved.version, resolved.platform)) {
                engineManager.install(resolved, ::progress)
            } else {
                append("Движок уже скачан (${resolved.platform}).")
            }

            setStage(6, "Загрузка контента")
            val baseCommand = env.prepareClient(
                engineDir,
                manifestUrl,
                manifestDownloadUrl,
                manifestHash,
                downloadUrl,
                ::progress,
                ::append
            )
            val command = buildString {
                append(baseCommand)
                append(" --launcher --connect-address {connect}")
                append(" --ss14-address '$address'")
                append(" --cvar display.compat=false")
                append(" --cvar launch.launcher=true")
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

            setStage(7, "Запуск игры")
            append("Режим вывода: ${if (wayland) "Wayland" else "VNC"}")
            append("GPU-ускорение: ${if (gpuAccel) "включено (Zink/PanVK)" else "программное (llvmpipe)"}")
            if (wayland) {
                runCatching {
                    wlServer.start()
                    val km = linuxEnvironment.ensureKeymap(::append)
                    if (km != null) wlServer.server.input.setKeymap(km)
                }
            }
            val audio = wayland
            if (audio) {
                env.startAudio(::append)
                audioBridge = dev.spacestation14.launcher.audio.AudioBridge(env.audioFifo).also { it.start() }
            }
            gameActive = true
            scope.launch {
                try {
                    val code = env.launch(
                        commandLine = command,
                        display = ":0",
                        connectUri = connect,
                        onLine = ::append,
                        authToken = authToken,
                        authPubKey = authPubKey,
                        authServer = authServer,
                        authUserId = authUserId,
                        username = username,
                        resolution = settings.resolution,
                        wayland = wayland,
                        gpuAccel = gpuAccel,
                        audio = audio
                    )
                    append("Игра завершилась, код $code")
                    _state.update { it.copy(exitCode = code) }
                    if (code != 0) {
                        // Keep the launcher usable and say why the window went black instead of
                        // leaving a dead game surface behind.
                        _state.update {
                            it.copy(
                                active = true,
                                finished = true,
                                title = "Клиент завершился",
                                error = "Клиент завершился с кодом $code. Лог — выше."
                            )
                        }
                    }
                } catch (e: Exception) {
                    append("Ошибка игры: ${e.message}")
                } finally {
                    gameActive = false
                    runningAddress = null
                    audioBridge?.stop()
                    audioBridge = null
                    runCatching { dev.spacestation14.launcher.ui.game.GameActivity.closeActive() }
                    bringLauncherToFront()
                    val nextAddress = pendingAddress
                    if (nextAddress != null) {
                        val nextTitle = pendingTitle
                        pendingAddress = null
                        pendingTitle = null
                        beginPipeline(nextAddress, nextTitle)
                    }
                }
            }
            delay(2500)
            if (!wayland) {
                runCatching { linuxEnvironment.ensureVnc(":0", ::append) }
                    .onFailure { append("x11vnc: ${it.message}") }
                delay(1000)
            }
            _state.update {
                it.copy(
                    finished = true,
                    title = "Игра запущена",
                    stages = it.stages.map { s -> if (s.state == StageState.ACTIVE) s.copy(state = StageState.DONE) else s }
                )
            }
            if (!linuxEnvironment.isGameRunning) {
                append("Клиент завершился до открытия окна.")
                return
            }
            _gameStarted.value = System.currentTimeMillis()
        } catch (e: Exception) {
            if (linuxEnvironment.cancelRequested) {
                append("Отменено пользователем.")
                _state.update { it.copy(active = true, finished = true, title = "Отменено", error = null) }
            } else {
                append("ERROR: ${e.message}")
                markError(e.message ?: "Ошибка запуска")
            }
        }
    }

    companion object {
        fun defaultStages(): List<Stage> = listOf(
            "Информация о сервере",
            "proot",
            "rootfs",
            "Пакеты",
            "GPU",
            "Движок",
            "Контент",
            "Запуск игры"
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
