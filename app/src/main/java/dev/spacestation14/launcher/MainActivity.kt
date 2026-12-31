package dev.spacestation14.launcher

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.spacestation14.launcher.ui.LauncherApp
import dev.spacestation14.launcher.ui.theme.SS14Theme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Follow the system rotation preference (auto-rotate) in both directions.
        // fullSensor forced sensor rotation even when auto-rotate was off and got stuck in
        // landscape on some ROMs after rotating back to portrait. On ColorOS/realme also make
        // sure the launcher is not in Game Space (Мастер игр): its rotation lock can pin the
        // whole package to landscape and ignore even an explicit requestedOrientation change.
        enableEdgeToEdge()

        val container = (application as SS14Application).container
        autoLaunch(intent, container)

        setContent {
            dev.spacestation14.launcher.ui.LocalizedContent(container) {
                SS14Theme {
                    LauncherApp(container)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        autoLaunch(intent, (application as SS14Application).container)
    }

    private fun autoLaunch(
        intent: Intent?,
        container: dev.spacestation14.launcher.di.AppContainer
    ) {
        val address = intent?.getStringExtra("autolaunch")?.takeIf { it.isNotBlank() } ?: return
        val title = intent.getStringExtra("autotitle")
        container.launchController.start(address, title)
    }
}