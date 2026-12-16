package dev.spacestation14.launcher.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import dev.spacestation14.launcher.launch.LaunchController
import dev.spacestation14.launcher.launch.StageState
import dev.spacestation14.launcher.i18n.Key
import dev.spacestation14.launcher.i18n.LocalStrings
import dev.spacestation14.launcher.ui.theme.Ss14Colors

@Composable
fun LaunchOverlay(controller: LaunchController, state: LaunchController.UiState) {
    if (!state.active) return
    val s = LocalStrings.current
    val canClose = state.finished || state.error != null
    val clipboard = LocalClipboardManager.current
    var logExpanded by remember { mutableStateOf(false) }

    if (logExpanded) {
        // Full-screen log with selection and a copy button; tap outside/Close to go back.
        Dialog(
            onDismissRequest = { logExpanded = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(8.dp)
                    .clip(RoundedCornerShape(14.dp)),
                color = Ss14Colors.Popup,
                contentColor = Ss14Colors.Foreground
            ) {
                Column(Modifier.fillMaxSize().padding(12.dp)) {
                    Text(
                        s[Key.COPY_LOG],
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Ss14Colors.NanoGold
                    )
                    Spacer(Modifier.height(8.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .background(Ss14Colors.ListBackground)
                            .padding(8.dp)
                    ) {
                        LogLines(state.log, Modifier.fillMaxSize())
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { clipboard.setText(AnnotatedString(controller.logText())) }) {
                            Text(s[Key.COPY_LOG])
                        }
                        Spacer(Modifier.width(4.dp))
                        TextButton(onClick = { logExpanded = false }) {
                            Text(s[Key.CLOSE])
                        }
                    }
                }
            }
        }
        return
    }

    Dialog(
        onDismissRequest = { if (canClose) controller.dismiss() },
        properties = DialogProperties(
            dismissOnBackPress = canClose,
            dismissOnClickOutside = canClose,
            usePlatformDefaultWidth = false
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.78f)
                .clip(RoundedCornerShape(14.dp)),
            color = Ss14Colors.Popup,
            contentColor = Ss14Colors.Foreground
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(
                    if (state.title.isBlank()) s[Key.OVERLAY_STARTING] else state.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Ss14Colors.NanoGold
                )
                Spacer(Modifier.height(10.dp))

                state.error?.let { message ->
                    Text(
                        message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.height(8.dp))
                }

                state.stages.forEach { stage ->
                    StageRow(stage)
                }

                Spacer(Modifier.height(10.dp))
                if (state.fraction != null) {
                    LinearProgressIndicator(
                        progress = { state.fraction ?: 0f },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                if (!state.finished && state.error == null) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { controller.skipStages() }) {
                            Text(s[Key.OVERLAY_SKIP])
                        }
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = { controller.cancel() }) {
                            Text(s[Key.OVERLAY_CANCEL], color = MaterialTheme.colorScheme.error)
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = Ss14Colors.Separator)
                Spacer(Modifier.height(8.dp))

                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(Ss14Colors.ListBackground)
                        .padding(8.dp)
                ) {
                    LogLines(state.log, Modifier.fillMaxSize())
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = {
                        clipboard.setText(AnnotatedString(controller.logText()))
                    }) {
                        Text(s[Key.COPY_LOG])
                    }
                    Spacer(Modifier.width(4.dp))
                    TextButton(onClick = { if (canClose) controller.dismiss() }, enabled = canClose) {
                        Text(if (canClose) s[Key.OVERLAY_CLOSE] else s[Key.OVERLAY_RUNNING])
                    }
                }
            }
        }
    }
}

@Composable
private fun StageRow(stage: LaunchController.Stage) {
    val (mark, color) = when (stage.state) {
        StageState.PENDING -> "○" to Ss14Colors.SubText
        StageState.ACTIVE -> "▶" to Ss14Colors.NanoGold
        StageState.DONE -> "✓" to Color0x4CAF50
        StageState.ERROR -> "✕" to MaterialTheme.colorScheme.error
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(mark, color = color, fontFamily = FontFamily.Monospace)
        Spacer(Modifier.width(8.dp))
        Text(
            stage.name,
            style = MaterialTheme.typography.bodyMedium,
            color = if (stage.state == StageState.PENDING) Ss14Colors.SubText else Ss14Colors.Foreground,
            fontWeight = if (stage.state == StageState.ACTIVE) FontWeight.Bold else FontWeight.Normal
        )
    }
}

private val Color0x4CAF50 = androidx.compose.ui.graphics.Color(0xFF4CAF50)

/**
 * Scrollable tail of the launch log. A lazy list keeps the cost proportional to the visible lines
 * instead of laying out the whole buffer on every new line.
 */
@Composable
private fun LogLines(lines: List<String>, modifier: Modifier = Modifier) {
    val recent = remember(lines) { lines.takeLast(300) }
    val listState = rememberLazyListState()
    LaunchedEffect(recent.size) {
        if (recent.isNotEmpty()) listState.scrollToItem(recent.lastIndex)
    }
    SelectionContainer {
        LazyColumn(state = listState, modifier = modifier) {
            items(recent) { line ->
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}
