package dev.spacestation14.launcher.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spacestation14.launcher.i18n.Key
import dev.spacestation14.launcher.i18n.LocalStrings
import dev.spacestation14.launcher.ui.OpenUrlRequests
import dev.spacestation14.launcher.ui.openUrl

/**
 * Shown when something in the guest asks to open a link (xdg-open shim → OpenBridge).
 * A link is never opened without the user confirming it first.
 */
@Composable
fun OpenUrlConfirmDialog(requests: OpenUrlRequests) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val pending by requests.pending.collectAsStateWithLifecycle()
    val url = pending ?: return
    AlertDialog(
        onDismissRequest = { requests.clear() },
        title = { Text(s[Key.OPEN_URL_TITLE]) },
        text = { Text(s[Key.OPEN_URL_MESSAGE].format(url)) },
        confirmButton = {
            TextButton(onClick = {
                requests.clear()
                openUrl(context, url)
            }) {
                Text(s[Key.OPEN_URL_OPEN])
            }
        },
        dismissButton = {
            TextButton(onClick = { requests.clear() }) {
                Text(s[Key.CANCEL])
            }
        }
    )
}
