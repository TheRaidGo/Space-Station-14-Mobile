package dev.spacestation14.launcher.di

import android.content.Context
import dev.spacestation14.launcher.data.api.AuthApi
import dev.spacestation14.launcher.data.api.HubApi
import dev.spacestation14.launcher.data.api.NewsApi
import dev.spacestation14.launcher.data.api.RobustApi
import dev.spacestation14.launcher.data.local.AuthStore
import dev.spacestation14.launcher.data.local.SettingsStore
import dev.spacestation14.launcher.data.repo.AccountRepository
import dev.spacestation14.launcher.data.repo.ServerRepository
import dev.spacestation14.launcher.engine.EngineManager
import dev.spacestation14.launcher.linux.LinuxEnvironment
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.MINUTES)
        .retryOnConnectionFailure(true)
        .build()

    val settingsStore = SettingsStore(appContext)
    val authStore = AuthStore(appContext, json)

    val hubApi = HubApi(httpClient, json)
    val authApi = AuthApi(httpClient, json)
    val robustApi = RobustApi(httpClient, json, File(appContext.filesDir, "robust-manifest.json"))
    val newsApi = NewsApi(httpClient)

    val engineManager = EngineManager(appContext, httpClient, robustApi)

    /** Links raised by the guest; shown to the user as a confirmation dialog in both windows. */
    val openUrlRequests = dev.spacestation14.launcher.ui.OpenUrlRequests()

    // Constructed lazily: both touch the filesystem (Wayland socket dir, proot rootfs, xdg-open
    // shim), and none of that is needed until the user actually launches a game.
    val linuxEnvironment: LinuxEnvironment by lazy {
        LinuxEnvironment(appContext, httpClient) { url -> openUrlRequests.request(url) }
    }

    val wlServer: dev.spacestation14.launcher.wl.WlServer by lazy {
        dev.spacestation14.launcher.wl.WlServer(
            java.io.File(appContext.filesDir, "linux/tmp/xdg/wayland-0").apply {
                parentFile?.mkdirs()
            }.absolutePath,
            1280,
            720
        )
    }

    val serverRepository = ServerRepository(hubApi)
    val accountRepository = AccountRepository(authApi, authStore)

    val logArchive = dev.spacestation14.launcher.launch.LogArchive(
        java.io.File(appContext.filesDir, "logs")
    )

    val launchController: dev.spacestation14.launcher.launch.LaunchController by lazy {
        dev.spacestation14.launcher.launch.LaunchController(
            settingsStore,
            linuxEnvironment,
            engineManager,
            serverRepository,
            accountRepository,
            wlServer,
            appContext,
            logArchive
        )
    }

    @Volatile
    var pendingConnect: String? = null

    @Volatile
    var pendingEngineVersion: String? = null

    @Volatile
    var pendingContentUrl: String? = null

    @Volatile
    var pendingManifestHash: String? = null

    @Volatile
    var pendingBuildVersion: String? = null

    @Volatile
    var pendingForkId: String? = null

    @Volatile
    var pendingManifestUrl: String? = null

    @Volatile
    var pendingManifestDownloadUrl: String? = null

    @Volatile
    var pendingDownloadUrl: String? = null

    @Volatile
    var pendingBuildHash: String? = null
}