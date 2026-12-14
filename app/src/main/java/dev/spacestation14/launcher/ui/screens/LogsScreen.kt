package dev.spacestation14.launcher.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.spacestation14.launcher.i18n.Key
import dev.spacestation14.launcher.i18n.LocalStrings
import dev.spacestation14.launcher.launch.LogArchive
import dev.spacestation14.launcher.ui.theme.Ss14Colors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Full-screen, selectable, copyable view of the archived launcher logs. */
@Composable
fun LogArchiveDialog(archive: LogArchive, onClose: () -> Unit) {
    val s = LocalStrings.current
    val clipboard = LocalClipboardManager.current
    var text by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(reload) {
        text = withContext(Dispatchers.IO) { archive.read() }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxSize().padding(8.dp).clip(RoundedCornerShape(14.dp)),
            color = Ss14Colors.Popup,
            contentColor = Ss14Colors.Foreground
        ) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Text(
                    s[Key.TAB_LOGS],
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Ss14Colors.NanoGold
                )
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Ss14Colors.ListBackground)
                        .padding(8.dp)
                ) {
                    val scroll = rememberScrollState()
                    SelectionContainer {
                        Text(
                            text = text.ifBlank { s[Key.LOGS_EMPTY] },
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.fillMaxWidth().verticalScroll(scroll)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { clipboard.setText(AnnotatedString(text)) }) { Text(s[Key.COPY_LOG]) }
                    TextButton(onClick = { reload++ }) { Text(s[Key.LOGS_REFRESH]) }
                    TextButton(onClick = {
                        archive.clear()
                        reload++
                    }) { Text(s[Key.LOGS_CLEAR], color = MaterialTheme.colorScheme.error) }
                    Spacer(Modifier.width(4.dp))
                    TextButton(onClick = onClose) { Text(s[Key.CLOSE]) }
                }
            }
        }
    }
}
