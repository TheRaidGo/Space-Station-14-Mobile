package dev.spacestation14.launcher.ui.screens

import android.util.Log
import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.spacestation14.launcher.di.AppContainer
import dev.spacestation14.launcher.i18n.I18n
import dev.spacestation14.launcher.i18n.Key
import dev.spacestation14.launcher.i18n.LocalStrings
import dev.spacestation14.launcher.linux.DistroKind
import dev.spacestation14.launcher.linux.GpuDetector
import dev.spacestation14.launcher.linux.GpuInfo
import dev.spacestation14.launcher.ui.components.ScreenHeader
import dev.spacestation14.launcher.ui.components.SectionTitle
import dev.spacestation14.launcher.ui.components.Ss14Button
import dev.spacestation14.launcher.ui.components.Ss14ConfirmDialog
import dev.spacestation14.launcher.ui.factoryOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

data class LinuxUiState(
    val prootInstalled: Boolean = false,
    val rootfsInstalled: Boolean = false,
    val installedDistro: String? = null,
    val distro: DistroKind = DistroKind.UBUNTU_2404,
    val gpu: GpuInfo? = null,
    val busy: Boolean = false,
    val phase: String = "",
    val fraction: Float? = null,
    val log: List<String> = emptyList(),
    val error: String? = null,
    val launchCommand: String = "",
    val lastExit: Int? = null,
    val targetConnect: String? = null
)

class LinuxViewModel(private val container: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(LinuxUiState())
    val state = _state.asStateFlow()

    // The pipeline can emit hundreds of log lines a second; batch them so Compose recomposes a
    // handful of times per second instead of on every line.
    private val logLock = Any()
    private val pendingLog = ArrayList<String>()
    private var lastProgressTime = 0L
    private var lastProgressFraction: Float? = null

    init {
        // The environment checks touch the filesystem, so never run them on the main thread.
        viewModelScope.launch(Dispatchers.IO) { refresh() }
        viewModelScope.launch(Dispatchers.IO) {
            val gpu = GpuDetector.detect()
            val savedCommand = runCatching { container.settingsStore.current().launchCommand }
                .getOrDefault("")
            _state.update {
                it.copy(gpu = gpu, launchCommand = it.launchCommand.ifBlank { savedCommand })
            }
        }
        viewModelScope.launch {
            while (true) {
                delay(80)
                flushLog()
            }
        }
    }

    fun refreshFromUi() {
        viewModelScope.launch(Dispatchers.IO) { refresh(true) }
    }

    private fun flushLog() {
        val batch = synchronized(logLock) {
            if (pendingLog.isEmpty()) return
            val lines = pendingLog.toList()
            pendingLog.clear()
            lines
        }
        _state.update { it.copy(log = (it.log + batch).takeLast(400)) }
    }

    fun playPending() {
        viewModelScope.launch(Dispatchers.IO) {
            val connect = container.pendingConnect ?: return@launch
            val engineVersion = container.pendingEngineVersion
            val contentUrl = container.pendingContentUrl
            val manifestHash = container.pendingManifestHash
            val buildVersion = container.pendingBuildVersion
            val forkId = container.pendingForkId
            val manifestUrl = container.pendingManifestUrl
            val manifestDownloadUrl = container.pendingManifestDownloadUrl
            val downloadUrl = container.pendingDownloadUrl
            val buildHash = container.pendingBuildHash
            container.pendingConnect = null
            container.pendingEngineVersion = null
            container.pendingContentUrl = null
            container.pendingManifestHash = null
            container.pendingBuildVersion = null
            container.pendingForkId = null
            container.pendingManifestUrl = null
            container.pendingManifestDownloadUrl = null
            container.pendingDownloadUrl = null
            container.pendingBuildHash = null
            _state.update { it.copy(targetConnect = connect) }
            play(
                connect, engineVersion, contentUrl, manifestHash, buildVersion, forkId,
                manifestUrl, manifestDownloadUrl, downloadUrl, buildHash
            )
        }
    }

    fun play(
        connect: String,
        engineVersion: String?,
        contentUrl: String?,
        manifestHash: String?,
        buildVersion: String?,
        forkId: String?,
        manifestUrl: String? = null,
        manifestDownloadUrl: String? = null,
        downloadUrl: String? = null,
        buildHash: String? = null
    ) {
        if (_state.value.busy) return
        viewModelScope.launch(Dispatchers.IO) {
            val env = container.linuxEnvironment
            val s = I18n.current
            val settings = runCatching { container.settingsStore.current() }.getOrNull()
            env.setContentAuth(settings?.contentUser, settings?.contentPass)
            _state.update {
                it.copy(busy = true, error = null, log = emptyList(), fraction = null, lastExit = null)
            }
            try {
                val distro = _state.value.distro
                if (!env.isProotInstalled()) {
                    phase(s[Key.LINUX_PHASE_PROOT])
                    env.installProot(::append)
                    refresh()
                }
                if (!env.isRootfsInstalled()) {
                    phase(s[Key.LINUX_PHASE_DISTRO].format(distro.displayName))
                    env.installDistro(distro, false, ::progress, ::append)
                    refresh()
                }
                phase(s[Key.LINUX_PHASE_PACKAGES])
                env.installPackages(distro, ::append)

                phase(s[Key.LINUX_PHASE_GPU])
                val gpu = _state.value.gpu ?: GpuDetector.detect().also { detected ->
                    _state.update { it.copy(gpu = detected) }
                }
                env.configureGpu(gpu, ::append)

                if (engineVersion.isNullOrBlank()) {
                    throw IOException(s[Key.ERR_NO_ENGINE_VERSION])
                }
                phase(s[Key.LINUX_PHASE_ENGINE_SEARCH].format(engineVersion))
                val build = container.engineManager.resolve(engineVersion, "linux-arm64")
                    ?: throw IOException(s[Key.ERR_NO_LINUX_ARM64].format(engineVersion))
                val engineDir = container.engineManager.installDir(build.version, build.platform)
                if (!container.engineManager.isInstalled(build.version, build.platform)) {
                    phase(s[Key.LINUX_PHASE_ENGINE_DOWNLOAD].format(build.platform))
                    container.engineManager.install(build) { downloaded, total ->
                        progress(downloaded, total)
                    }
                } else {
                    append(s[Key.LINUX_ENGINE_CACHED].format(build.platform))
                }

                phase(s[Key.LINUX_PHASE_CLIENT])
                val baseCommand = env.prepareClient(
                    engineDir,
                    manifestUrl,
                    manifestDownloadUrl,
                    manifestHash,
                    contentUrl,
                    ::progress,
                    ::append
                )
                val command = buildString {
                    append(baseCommand)
                    append(" --launcher --connect-address {connect}")
                    append(" --cvar launch.launcher=true")
                    engineVersion?.takeIf { it.isNotBlank() }
                        ?.let { append(" --cvar build.engine_version=$it") }
                    manifestHash?.takeIf { it.isNotBlank() }
                        ?.let { append(" --cvar build.manifest_hash=$it") }
                    buildVersion?.takeIf { it.isNotBlank() }
                        ?.let { append(" --cvar build.version=$it") }
                    forkId?.takeIf { it.isNotBlank() }
                        ?.let { append(" --cvar build.fork_id=$it") }
                    manifestUrl?.takeIf { it.isNotBlank() }
                        ?.let { append(" --cvar build.manifest_url=$it") }
                    manifestDownloadUrl?.takeIf { it.isNotBlank() }
                        ?.let { append(" --cvar build.manifest_download_url=$it") }
                    downloadUrl?.takeIf { it.isNotBlank() }
                        ?.let { append(" --cvar build.download_url=$it") }
                    buildHash?.takeIf { it.isNotBlank() }
                        ?.let { append(" --cvar build.hash=$it") }
                }
                _state.update { it.copy(launchCommand = command) }
                runCatching { container.settingsStore.setLaunchCommand(command) }

                phase(s[Key.LINUX_PHASE_GAME])
                val code = env.launch(
                    commandLine = command,
                    connectUri = connect,
                    onLine = ::append
                )
                _state.update { it.copy(lastExit = code) }
                append(s[Key.LINUX_EXIT_CODE].format(code))
            } catch (e: Exception) {
                Log.e("SS14Linux", "play failed", e)
                _state.update { it.copy(error = e.message ?: s[Key.LINUX_ERROR_LAUNCH]) }
                append(s[Key.LOG_ERROR_PREFIX].format(e.message))
            } finally {
                _state.update { it.copy(busy = false, fraction = null, phase = "") }
                refresh()
            }
        }
    }

    fun refresh(logResult: Boolean = false) {
        val env = container.linuxEnvironment
        val proot = env.isProotInstalled()
        val rootfs = env.isRootfsInstalled()
        val distro = env.installedDistro()
        _state.update {
            it.copy(
                prootInstalled = proot,
                rootfsInstalled = rootfs,
                installedDistro = distro
            )
        }
        if (logResult) {
            val s = I18n.current
            append(
                s[Key.LINUX_STATUS_LINE].format(
                    if (proot) s[Key.LINUX_INSTALLED] else s[Key.LINUX_NOT_INSTALLED],
                    if (rootfs) s[Key.LINUX_INSTALLED] else s[Key.LINUX_NOT_INSTALLED],
                    distro ?: "—"
                )
            )
            append(if (env.isReady()) s[Key.LINUX_ENV_READY] else s[Key.LINUX_NOT_INSTALLED])
        }
    }

    fun setDistro(distro: DistroKind) {
        if (!_state.value.busy) _state.update { it.copy(distro = distro) }
    }

    fun setCommand(command: String) {
        _state.update { it.copy(launchCommand = command) }
    }

    fun install(force: Boolean) {
        if (_state.value.busy) return
        val distro = _state.value.distro

        viewModelScope.launch(Dispatchers.IO) {
            val env = container.linuxEnvironment
            val s = I18n.current
            _state.update {
                it.copy(busy = true, error = null, log = emptyList(), fraction = null, lastExit = null)
            }
            try {
                val alreadyInstalled = env.isReady() && env.installedDistro() == distro.name
                if (alreadyInstalled && !force) {
                    append(s[Key.LINUX_ENV_ALREADY].format(distro.displayName))
                    phase(s[Key.LINUX_PHASE_GPU])
                    val gpu = _state.value.gpu ?: GpuDetector.detect().also { detected ->
                        _state.update { it.copy(gpu = detected) }
                    }
                    env.configureGpu(gpu, ::append)
                    phase(s[Key.LINUX_PHASE_DONE])
                    append(s[Key.LINUX_ENV_READY])
                    return@launch
                }

                phase(s[Key.LINUX_PHASE_PROOT])
                env.installProot(::append)
                refresh()

                phase(s[Key.LINUX_PHASE_DISTRO].format(distro.displayName))
                env.installDistro(distro, force, ::progress, ::append)
                refresh()

                phase(s[Key.LINUX_PHASE_PACKAGES])
                env.installPackages(distro, ::append)

                phase(s[Key.LINUX_PHASE_GPU])
                val gpu = _state.value.gpu ?: GpuDetector.detect().also { detected ->
                    _state.update { it.copy(gpu = detected) }
                }
                env.configureGpu(gpu, ::append)

                phase(s[Key.LINUX_PHASE_DONE])
                append(s[Key.LINUX_ENV_READY])
            } catch (e: Exception) {
                Log.e("SS14Linux", "install failed", e)
                _state.update { it.copy(error = e.message ?: s[Key.LINUX_ERROR_INSTALL]) }
                append(s[Key.LOG_ERROR_PREFIX].format(e.message))
            } finally {
                _state.update { it.copy(busy = false, fraction = null, phase = "") }
                refresh()
            }
        }
    }

    fun launch(connectUri: String = _state.value.targetConnect ?: "") {
        if (_state.value.busy) return
        val s = I18n.current
        val command = _state.value.launchCommand.trim()
        if (command.isEmpty()) {
            _state.update { it.copy(error = s[Key.LINUX_SPECIFY_COMMAND]) }
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            val env = container.linuxEnvironment
            runCatching { container.settingsStore.setLaunchCommand(command) }
            _state.update { it.copy(busy = true, error = null, lastExit = null) }
            append("=== ${s[Key.LINUX_LAUNCH_TITLE]} ===")
            try {
                val engineVersion = Regex("--cvar build\\.engine_version=(\\S+)").find(command)?.groupValues?.get(1)
                val manifestUrl = Regex("--cvar build\\.manifest_url=(\\S+)").find(command)?.groupValues?.get(1)
                val manifestDownloadUrl = Regex("--cvar build\\.manifest_download_url=(\\S+)").find(command)?.groupValues?.get(1)
                val manifestHash = Regex("--cvar build\\.manifest_hash=(\\S+)").find(command)?.groupValues?.get(1)
                if (engineVersion != null && manifestUrl != null && manifestDownloadUrl != null) {
                    val engineDir = container.engineManager.installDir(engineVersion, "linux-arm64")
                    if (engineDir.exists()) {
                        phase(s[Key.LINUX_PHASE_CHECK_PACKAGES])
                        env.installPackages(_state.value.distro, ::append)
                        phase(s[Key.LINUX_PHASE_CHECK_CONTENT])
                        env.syncClient(
                            engineDir,
                            manifestUrl,
                            manifestDownloadUrl,
                            manifestHash,
                            null,
                            ::progress,
                            ::append
                        )
                    }
                }
                val code = env.launch(
                    commandLine = command,
                    connectUri = connectUri,
                    onLine = ::append
                )
                _state.update { it.copy(lastExit = code) }
                append(s[Key.LINUX_EXIT_CODE].format(code))
            } catch (e: Exception) {
                _state.update { it.copy(error = e.message ?: s[Key.LINUX_ERROR_LAUNCH]) }
                append(s[Key.LOG_ERROR_PREFIX].format(e.message))
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun clearLog() {
        synchronized(logLock) { pendingLog.clear() }
        _state.update { it.copy(log = emptyList()) }
    }

    private fun phase(text: String) {
        flushLog()
        _state.update { it.copy(phase = text) }
        append("» $text")
    }

    private fun append(line: String) {
        Log.i("SS14Linux", line)
        synchronized(logLock) { pendingLog.add(line) }
    }

    private fun progress(downloaded: Long, total: Long) {
        val fraction = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else null
        val now = SystemClock.uptimeMillis()
        if (now - lastProgressTime < 100 && (fraction ?: 0f) < 1f) return
        if (fraction == lastProgressFraction) return
        lastProgressTime = now
        lastProgressFraction = fraction
        _state.update { it.copy(fraction = fraction) }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun LinuxScreen(container: AppContainer) {
    val viewModel: LinuxViewModel = viewModel(factory = factoryOf { LinuxViewModel(container) })
    val state by viewModel.state.collectAsStateWithLifecycle()
    val s = LocalStrings.current

    LaunchedEffect(Unit) { viewModel.playPending() }

    var command by remember(state.launchCommand) { mutableStateOf(state.launchCommand) }
    var pendingConfirm by remember { mutableStateOf<(() -> Unit)?>(null) }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            title = "Linux",
            subtitle = "Ubuntu 24.04 userspace + proot + Mesa (Turnip/Zink)"
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            SectionTitle(s[Key.LINUX_STATE])
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    StatusRow("proot", state.prootInstalled)
                    StatusRow("Rootfs", state.rootfsInstalled)
                    state.installedDistro?.let {
                        Text(
                            s[Key.LINUX_DISTRIBUTION_LINE].format(it),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val gpu = state.gpu
                    Text(
                        if (gpu != null) {
                            "GPU: ${gpu.vendor} → ${gpu.driver.name}" +
                                (gpu.renderer?.let { " ($it)" } ?: "")
                        } else {
                            s[Key.LINUX_GPU_DETECTING]
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            SectionTitle(s[Key.LINUX_DISTRIBUTION])
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DistroKind.entries.forEach { distro ->
                    FilterChip(
                        selected = state.distro == distro,
                        onClick = { viewModel.setDistro(distro) },
                        enabled = !state.busy,
                        label = { Text("${distro.displayName} · ~${distro.approxSizeMb} MB") }
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!state.rootfsInstalled) {
                    Ss14Button(
                        text = s[Key.LINUX_INSTALL_ALL],
                        onClick = { viewModel.install(false) },
                        enabled = !state.busy
                    )
                } else {
                    Ss14Button(
                        text = s[Key.LINUX_REINSTALL],
                        onClick = {
                            pendingConfirm = {
                                viewModel.install(true)
                            }
                        },
                        enabled = !state.busy
                    )
                }
                Ss14Button(
                    text = s[Key.REFRESH],
                    onClick = {
                        pendingConfirm = {
                            viewModel.refreshFromUi()
                        }
                    },
                    enabled = !state.busy
                )
            }

            if (state.busy) {
                Spacer(Modifier.height(10.dp))
                Text(state.phase, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(6.dp))
                val fraction = state.fraction
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }

            state.error?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))

            SectionTitle(s[Key.LINUX_LAUNCH_TITLE])
            state.targetConnect?.let { target ->
                Text(
                    s[Key.LINUX_SERVER_LINE].format(target),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
            }
            OutlinedTextField(
                value = command,
                onValueChange = { command = it; viewModel.setCommand(it) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(s[Key.LINUX_COMMAND]) },
                placeholder = { Text("./run.sh --connect {connect}") }
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Ss14Button(
                    text = s[Key.LINUX_LAUNCH],
                    onClick = { viewModel.launch() },
                    enabled = !state.busy && state.rootfsInstalled,
                    big = true
                )
                state.lastExit?.let {
                    Text(
                        "exit $it",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                SectionTitle(s[Key.LINUX_LOG])
                TextButton(onClick = viewModel::clearLog, enabled = state.log.isNotEmpty()) {
                    Text(s[Key.CLEAR])
                }
            }
            LogView(state.log)

            Spacer(Modifier.height(24.dp))
        }
    }

    pendingConfirm?.let { action ->
        Ss14ConfirmDialog(
            message = s[Key.CONFIRM_MESSAGE],
            onConfirm = {
                action()
                pendingConfirm = null
            },
            onDismiss = { pendingConfirm = null }
        )
    }
}

@Composable
private fun StatusRow(label: String, ok: Boolean) {
    val s = LocalStrings.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(
            if (ok) s[Key.LINUX_INSTALLED] else s[Key.LINUX_NOT_INSTALLED],
            style = MaterialTheme.typography.bodyMedium,
            color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun LogView(lines: List<String>) {
    val s = LocalStrings.current
    val listState = rememberLazyListState()
    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) listState.scrollToItem(lines.lastIndex)
    }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        // Lazy: only the visible lines are laid out, so a busy apt/client log stays smooth.
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .padding(10.dp)
        ) {
            if (lines.isEmpty()) {
                item {
                    Text(
                        s[Key.LINUX_EMPTY_LOG],
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(lines) { line ->
                    Text(
                        line,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}