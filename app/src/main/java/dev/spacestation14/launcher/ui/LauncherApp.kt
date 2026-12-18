package dev.spacestation14.launcher.ui

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.spacestation14.launcher.Config
import dev.spacestation14.launcher.R
import dev.spacestation14.launcher.di.AppContainer
import dev.spacestation14.launcher.i18n.Key
import dev.spacestation14.launcher.i18n.LocalStrings
import dev.spacestation14.launcher.i18n.Strings
import dev.spacestation14.launcher.ui.components.AngleShape
import dev.spacestation14.launcher.ui.components.PurpleHeart
import dev.spacestation14.launcher.ui.components.Ss14Button
import dev.spacestation14.launcher.ui.components.Ss14ConfirmDialog
import dev.spacestation14.launcher.ui.components.Ss14GoldLine
import dev.spacestation14.launcher.ui.components.LaunchOverlay
import dev.spacestation14.launcher.ui.components.OpenUrlConfirmDialog
import dev.spacestation14.launcher.ui.components.Ss14Tab
import dev.spacestation14.launcher.ui.components.Ss14TabBar
import dev.spacestation14.launcher.ui.screens.AccountScreen
import dev.spacestation14.launcher.ui.screens.ControlsScreen
import dev.spacestation14.launcher.ui.screens.HomeScreen
import dev.spacestation14.launcher.ui.screens.LinuxScreen
import dev.spacestation14.launcher.ui.screens.NewsScreen
import dev.spacestation14.launcher.ui.screens.ServerDetailScreen
import dev.spacestation14.launcher.ui.screens.ServersScreen
import dev.spacestation14.launcher.ui.screens.SettingsScreen
import dev.spacestation14.launcher.ui.game.GameActivity
import dev.spacestation14.launcher.ui.theme.Ss14Colors

private fun tabs(s: Strings) = listOf(
    Ss14Tab("home", s[Key.TAB_HOME]),
    Ss14Tab("servers", s[Key.TAB_SERVERS]),
    Ss14Tab("news", s[Key.TAB_NEWS]),
    Ss14Tab("linux", s[Key.TAB_LINUX]),
    Ss14Tab("controls", s[Key.TAB_CONTROLS]),
    Ss14Tab("settings", s[Key.TAB_SETTINGS])
)

@Composable
fun LauncherApp(container: AppContainer) {
    val s = LocalStrings.current
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val account by container.accountRepository.account.collectAsStateWithLifecycle(initialValue = null)
    val launchState by container.launchController.state.collectAsStateWithLifecycle()
    val gameStarted by container.launchController.gameStarted.collectAsStateWithLifecycle()
    val settings by container.settingsStore.settings.collectAsStateWithLifecycle(initialValue = null)
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateAsState()
    var showWelcome by rememberSaveable { mutableStateOf(true) }

    LaunchedEffect(settings?.showWelcome) {
        if (settings?.showWelcome == false) showWelcome = false
    }

    // Only start the game window from a RESUMED launcher: Android blocks background activity
    // starts, which is why the game sometimes ran with no window. If the launcher was paused
    // when the game became ready, this runs as soon as the user returns to the launcher.
    LaunchedEffect(gameStarted, lifecycleState) {
        if (gameStarted <= 0L) return@LaunchedEffect
        if (!lifecycleState.isAtLeast(Lifecycle.State.RESUMED)) return@LaunchedEffect
        if (container.linuxEnvironment.isGameRunning) {
            container.launchController.dismiss()
            android.util.Log.i("SS14Run", "launcher RESUMED: starting GameActivity")
            val opened = GameActivity.start(context, container.launchController.currentTitle)
            if (opened) container.launchController.consumeGameStarted()
        } else {
            android.util.Log.i("SS14Run", "client is not running; dropping stale gameStarted event")
            container.launchController.consumeGameStarted()
        }
    }

    fun navigate(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        color = Ss14Colors.Background,
        contentColor = Ss14Colors.Foreground
    ) {
        Column(Modifier.fillMaxSize()) {
            AppHeader(
                accountName = account?.username,
                onAccount = { navigate("account") }
            )
            Ss14GoldLine()

            Box(Modifier.fillMaxWidth().weight(1f)) {
                NavHost(
                    navController = navController,
                    startDestination = "home",
                    modifier = Modifier.fillMaxSize()
                ) {
                    composable("home") {
                        HomeScreen(
                            container = container,
                            onPlay = { navigate("servers") },
                            onOpenNews = { navigate("news") },
                            onOpenLinux = { navigate("linux") },
                            onOpenAccount = { navigate("account") },
                            onOpenServer = { addr ->
                                navController.navigate("server/${Uri.encode(addr)}")
                            }
                        )
                    }
                    composable("servers") {
                        ServersScreen(
                            container = container,
                            onServerClick = { server ->
                                navController.navigate("server/${Uri.encode(server.address)}")
                            }
                        )
                    }
                    composable("news") { NewsScreen(container = container) }
                    composable("linux") { LinuxScreen(container = container) }
                    composable("account") { AccountScreen(container = container) }
                    composable("controls") { ControlsScreen(container = container) }
                    composable("settings") { SettingsScreen(container = container) }
                    composable(
                        route = "server/{address}",
                        arguments = listOf(navArgument("address") { type = NavType.StringType })
                    ) { entry ->
                        val address = Uri.decode(entry.arguments?.getString("address").orEmpty())
                        ServerDetailScreen(
                            container = container,
                            address = address,
                            onBack = { navController.popBackStack() },
                            onPlayInLauncher = { connect, title ->
                                container.launchController.start(connect, title)
                            }
                        )
                    }
                }

                Text(
                    text = "v" + dev.spacestation14.launcher.BuildConfig.DISPLAY_VERSION_NAME,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = Ss14Colors.SubText
                )
            }

            Ss14TabBar(
                tabs = tabs(s),
                isSelected = { route ->
                    currentRoute == route ||
                        (route == "servers" && currentRoute?.startsWith("server/") == true)
                },
                onSelect = ::navigate
            )
        }

        LaunchOverlay(container.launchController, launchState)
        OpenUrlConfirmDialog(container.openUrlRequests)
        if (showWelcome && settings?.showWelcome == true) {
            WelcomeDialog(
                onBoosty = { openUrl(context, Config.BOOSTY_URL) },
                onDismiss = { showWelcome = false }
            )
        }
    }
}

@Composable
private fun WelcomeDialog(
    onBoosty: () -> Unit,
    onDismiss: () -> Unit
) {
    val s = LocalStrings.current
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = AngleShape(16.dp),
            color = Ss14Colors.Popup,
            contentColor = Ss14Colors.Foreground,
            border = BorderStroke(1.dp, Ss14Colors.NanoGold.copy(alpha = 0.45f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                PurpleHeart(heartSize = 56.dp)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = s[Key.WELCOME_TITLE],
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Ss14Colors.NanoGold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(10.dp))
                Ss14GoldLine(Modifier.padding(horizontal = 28.dp))
                Spacer(Modifier.height(14.dp))
                Text(
                    text = s[Key.WELCOME_MESSAGE],
                    style = MaterialTheme.typography.bodyMedium,
                    color = Ss14Colors.Foreground,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(18.dp))
                Ss14Button(
                    text = "",
                    onClick = {
                        onBoosty()
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    big = true,
                    content = {
                        Image(
                            painter = painterResource(R.drawable.ic_boosty),
                            contentDescription = null,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = s[Key.WELCOME_BOOSTY],
                            color = Ss14Colors.Foreground,
                            fontSize = 17.sp
                        )
                    }
                )
                Spacer(Modifier.height(4.dp))
                TextButton(onClick = onDismiss) {
                    Text(s[Key.CLOSE], color = Ss14Colors.SubText)
                }
            }
        }
    }
}

@Composable
private fun AppHeader(accountName: String?, onAccount: () -> Unit) {
    val s = LocalStrings.current
    val context = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Ss14Colors.HeaderBackground)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(R.drawable.logo_long),
            contentDescription = "Space Station 14",
            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
            modifier = Modifier.width(210.dp).height(54.dp)
        )
        Spacer(Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Ss14Button(
                    text = "",
                    onClick = { pending = { openUrl(context, Config.BOOSTY_URL) } },
                    horizontalPadding = 8.dp,
                    content = {
                        Image(
                            painter = painterResource(R.drawable.ic_boosty),
                            contentDescription = s[Key.WELCOME_BOOSTY],
                            modifier = Modifier.size(20.dp)
                        )
                    }
                )
                Ss14Button(
                    text = "",
                    onClick = { pending = { openUrl(context, Config.DISCORD_URL) } },
                    horizontalPadding = 8.dp,
                    content = {
                        Image(
                            painter = painterResource(R.drawable.ic_discord),
                            contentDescription = "Discord",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                )
                Ss14Button(
                    text = "",
                    onClick = { pending = { openUrl(context, Config.WEBSITE_URL) } },
                    horizontalPadding = 8.dp,
                    content = {
                        Image(
                            painter = painterResource(R.drawable.ic_web),
                            contentDescription = s[Key.SETTINGS_WEBSITE],
                            modifier = Modifier.size(20.dp)
                        )
                    }
                )
            }
            Spacer(Modifier.height(6.dp))
            Ss14Button(
                text = accountName?.take(8) ?: s[Key.LOGIN],
                onClick = onAccount,
                modifier = Modifier.fillMaxWidth(),
                fontSize = 12,
                horizontalPadding = 8.dp
            )
        }
    }

    pending?.let { action ->
        Ss14ConfirmDialog(
            message = s[Key.CONFIRM_MESSAGE],
            onConfirm = {
                action()
                pending = null
            },
            onDismiss = { pending = null }
        )
    }
}