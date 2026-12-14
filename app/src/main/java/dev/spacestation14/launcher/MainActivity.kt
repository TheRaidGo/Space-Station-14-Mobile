package dev.spacestation14.launcher

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.spacestation14.launcher.ui.LauncherApp
import dev.spacestation14.launcher.ui.theme.SS14Theme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The launcher is portrait-only; pin it here as well as in the manifest.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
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

    override fun onResume() {
        super.onResume()
        // Coming back from the landscape game window (possibly a separate task) the launcher can
        // be left rotated; force portrait again every time it comes to the front.
        if (requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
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