package dev.spacestation14.launcher

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import dev.spacestation14.launcher.ui.LauncherApp
import dev.spacestation14.launcher.ui.theme.SS14Theme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as SS14Application).container
        autoLaunch(intent, container)

        setContent {
            SS14Theme {
                LauncherApp(container)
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
        val backend = intent.getStringExtra("backend")
        if (backend != null) {
            lifecycleScope.launch {
                runCatching { container.settingsStore.setDisplayBackend(backend) }
                container.launchController.start(address, title)
            }
        } else {
            container.launchController.start(address, title)
        }
    }
}