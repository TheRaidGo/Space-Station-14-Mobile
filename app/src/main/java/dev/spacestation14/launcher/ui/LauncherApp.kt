package dev.spacestation14.launcher.ui

import android.net.Uri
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.spacestation14.launcher.R
import dev.spacestation14.launcher.di.AppContainer
import dev.spacestation14.launcher.i18n.Key
import dev.spacestation14.launcher.i18n.LocalStrings
import dev.spacestation14.launcher.i18n.Strings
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
    val context = LocalContext.current

    LaunchedEffect(gameStarted) {
        if (gameStarted > 0L) {
            container.launchController.dismiss()
            GameActivity.start(context, container.launchController.currentTitle)
            // Acknowledge the one-shot event: a recomposed launcher must not open a second window.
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
                            onPlayInLauncher = { connect ->
                                container.pendingConnect = connect
                                navigate("linux")
                            }
                        )
                    }
                }

                Text(
                    text = "v" + dev.spacestation14.launcher.BuildConfig.VERSION_NAME,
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
                    onClick = { pending = { openUrl(context, "https://discord.gg/ss14") } },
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
                    onClick = { pending = { openUrl(context, "https://spacestation14.com") } },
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