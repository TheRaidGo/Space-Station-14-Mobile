package dev.spacestation14.launcher.ui.game

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spacestation14.launcher.SS14Application
import dev.spacestation14.launcher.data.local.AppSettings
import dev.spacestation14.launcher.di.AppContainer
import dev.spacestation14.launcher.ui.theme.SS14Theme
import dev.spacestation14.launcher.wl.BTN_LEFT
import dev.spacestation14.launcher.wl.BTN_RIGHT
import dev.spacestation14.launcher.wl.SurfaceHit
import dev.spacestation14.launcher.wl.WaylandOutput
import dev.spacestation14.launcher.wl.WlServer
import dev.spacestation14.launcher.wl.WlWindowView
import dev.spacestation14.launcher.wl.XdgToplevel
import kotlinx.coroutines.delay

/**
 * Shows the running Linux app, either through the local VNC (x11vnc, stable) or
 * the in-process Wayland compositor (experimental). Touch controls on top.
 */
class GameActivity : ComponentActivity() {

    private val vnc = VncClient()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        instance = java.lang.ref.WeakReference(this)
        enableEdgeToEdge()
        applyImmersive()
        intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }?.let { title ->
            setTitle(title)
            setTaskDescription(android.app.ActivityManager.TaskDescription(title))
        }
        val container = (application as SS14Application).container
        setContent {
            SS14Theme {
                val settings by container.settingsStore.settings
                    .collectAsStateWithLifecycle(initialValue = AppSettings())
                GameScreen(
                    container = container,
                    backend = settings.displayBackend,
                    resolution = settings.resolution,
                    vnc = vnc,
                    onExit = { finish() }
                )
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersive()
    }

    /** Full-bleed game: hide the status and navigation bars so nothing overlaps the surface. */
    private fun applyImmersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }?.let { title ->
            setTitle(title)
            setTaskDescription(android.app.ActivityManager.TaskDescription(title))
        }
    }

    override fun onDestroy() {
        vnc.stop()
        if (instance?.get() === this) instance = null
        super.onDestroy()
    }

    companion object {
        private var instance: java.lang.ref.WeakReference<GameActivity>? = null

        fun start(context: Context, title: String?) {
            // GameActivity is singleTask, so a repeated start reuses this window (onNewIntent)
            // instead of creating the second identical window the document launch mode produced.
            context.startActivity(createIntent(context, title))
        }

        fun closeActive() {
            val activity = instance?.get() ?: return
            activity.runOnUiThread { activity.finishAndRemoveTask() }
        }

        private const val EXTRA_TITLE = "extra_title"

        fun createIntent(context: Context, title: String? = null): Intent =
            Intent(context, GameActivity::class.java).apply {
                putExtra(EXTRA_TITLE, title)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
    }
}

@Composable
private fun GameScreen(
    container: AppContainer,
    backend: String,
    resolution: String,
    vnc: VncClient,
    onExit: () -> Unit
) {
    var keyboardVisible by remember { mutableStateOf(false) }
    val launchState by container.launchController.state.collectAsStateWithLifecycle()
    // Back closes the on-screen keyboard; it never closes the game window.
    BackHandler {
        if (keyboardVisible) keyboardVisible = false
    }
    if (backend == "wayland") {
        WaylandGame(
            wl = container.wlServer,
            resolution = resolution,
            keyboardVisible = keyboardVisible,
            onKeyboardVisibleChange = { keyboardVisible = it },
            onExit = onExit,
            logLines = launchState.log
        )
    } else {
        VncGame(vnc, keyboardVisible) { keyboardVisible = it }
    }
}

// ---- VNC backend ----------------------------------------------------------

@Composable
private fun VncGame(
    vnc: VncClient,
    keyboardVisible: Boolean,
    onKeyboardVisibleChange: (Boolean) -> Unit
) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    DisposableEffect(Unit) {
        vnc.start(scope)
        onDispose { vnc.stop() }
    }
    val status by vnc.status.collectAsStateWithLifecycle()
    val input = remember(vnc) { VncInputTarget(vnc) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx -> VncView(ctx, vnc) })

        if (status.connected) {
            Box(
                Modifier.fillMaxSize().pointerInput(vnc) {
                    awaitPointerEventScope {
                        var active: PointerId? = null
                        while (true) {
                            val event = awaitPointerEvent()
                            for (change in event.changes) {
                                val fb = mapToFb(change.position, size, vnc.frameWidth, vnc.frameHeight)
                                if (active == null && change.pressed) {
                                    active = change.id
                                    vnc.setPointerAbsolute(fb.first, fb.second)
                                    vnc.mouseButton(0, true)
                                    change.consume()
                                } else if (change.id == active && !change.pressed) {
                                    vnc.setPointerAbsolute(fb.first, fb.second)
                                    vnc.mouseButton(0, false)
                                    active = null
                                    change.consume()
                                } else if (change.id == active) {
                                    vnc.setPointerAbsolute(fb.first, fb.second)
                                    change.consume()
                                }
                            }
                        }
                    }
                }
            )
            TouchControlsOverlay(
                input = input,
                modifier = Modifier.fillMaxSize(),
                keyboardVisible = keyboardVisible,
                onKeyboardVisibleChange = onKeyboardVisibleChange
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White)
            }
        }
    }
}

private class VncView(context: Context, private val vnc: VncClient) : View(context) {
    private val dest = RectF()

    init {
        vnc.onFrame = { postInvalidateOnAnimation() }
    }

    override fun onDraw(canvas: Canvas) {
        val bmp: Bitmap = vnc.bitmap ?: return
        if (bmp.width == 0 || bmp.height == 0) return
        val scale = minOf(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val left = (width - dw) / 2f
        val top = (height - dh) / 2f
        dest.set(left, top, left + dw, top + dh)
        canvas.drawBitmap(bmp, null, dest, null)
    }
}

private fun mapToFb(pos: Offset, box: IntSize, fw: Int, fh: Int): Pair<Int, Int> {
    if (fw <= 0 || fh <= 0 || box.width <= 0 || box.height <= 0) return 0 to 0
    val scale = minOf(box.width.toFloat() / fw, box.height.toFloat() / fh)
    val left = (box.width - fw * scale) / 2f
    val top = (box.height - fh * scale) / 2f
    return ((pos.x - left) / scale).toInt().coerceIn(0, fw - 1) to
        ((pos.y - top) / scale).toInt().coerceIn(0, fh - 1)
}

// ---- Wayland backend ------------------------------------------------------

@Composable
private fun WaylandGame(
    wl: WlServer,
    resolution: String,
    keyboardVisible: Boolean,
    onKeyboardVisibleChange: (Boolean) -> Unit,
    onExit: () -> Unit,
    logLines: List<String>
) {
    var window by remember { mutableStateOf(wl.window) }
    var stuck by remember { mutableStateOf(false) }
    val input = remember(wl) { WlInputTarget(wl) }
    val context = LocalContext.current
    val (internalW, internalH) = WaylandOutput.sizeOf(resolution)
    val view = remember { WlWindowView(context, wl) }

    LaunchedEffect(window) {
        if (window == null) {
            delay(90_000)
            if (window == null) stuck = true
        } else {
            stuck = false
        }
    }

    DisposableEffect(wl) {
        val listener: (XdgToplevel?) -> Unit = { w ->
            window = w
            if (w != null) wl.server.input.setKeyboardFocus(w.surface)
        }
        wl.addListener(listener)
        wl.start()
        onDispose { wl.removeListener(listener) }
    }

    LaunchedEffect(internalW, internalH) {
        view.setSurfaceSize(internalW, internalH)
    }

    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .aspectRatio(internalW.toFloat() / internalH.toFloat())
                .pointerInput(window?.surface) {
                    val factor = if (size.width > 0) internalW.toFloat() / size.width else 1f
                    awaitPointerEventScope {
                        var mode = 0 // 0 idle, 1 = LMB, 2 = RMB
                        var lastUp = 0L
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                val p = centroid(pressed) * factor
                                if (mode != 2) {
                                    if (mode == 1) wl.server.input.pointerButton(BTN_LEFT, false)
                                    pointerAt(window, wl, p)
                                    wl.server.input.pointerButton(BTN_RIGHT, true)
                                    mode = 2
                                } else {
                                    pointerAt(window, wl, p)
                                }
                                event.changes.forEach { it.consume() }
                            } else if (pressed.size == 1) {
                                val c = pressed[0]
                                val pos = c.position * factor
                                when (mode) {
                                    0 -> {
                                        val now = SystemClock.uptimeMillis()
                                        pointerAt(window, wl, pos)
                                        if (now - lastUp < 300) {
                                            wl.server.input.pointerButton(BTN_RIGHT, true)
                                            mode = 2
                                        } else {
                                            wl.server.input.pointerButton(BTN_LEFT, true)
                                            mode = 1
                                        }
                                    }
                                    else -> pointerAt(window, wl, pos)
                                }
                                c.consume()
                            } else {
                                when (mode) {
                                    1 -> wl.server.input.pointerButton(BTN_LEFT, false)
                                    2 -> wl.server.input.pointerButton(BTN_RIGHT, false)
                                }
                                if (mode != 0) {
                                    lastUp = SystemClock.uptimeMillis()
                                    mode = 0
                                }
                            }
                        }
                    }
                }
        ) {
            AndroidView(modifier = Modifier.fillMaxSize(), factory = { view })
        }

        if (window?.surface == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White)
            }
        }

        TouchControlsOverlay(
            input = input,
            modifier = Modifier.fillMaxSize(),
            keyboardVisible = keyboardVisible,
            onKeyboardVisibleChange = onKeyboardVisibleChange
        )

        if (stuck && window == null) {
            Box(
                Modifier.fillMaxSize().background(Color(0xF0101010)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "Клиент не открыл окно (вечная загрузка)",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        logLines.takeLast(12).joinToString("\n"),
                        color = Color(0xFFB0B0B0),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                    Spacer(Modifier.height(14.dp))
                    TextButton(onClick = onExit) { Text("Закрыть") }
                }
            }
        }
    }
}

private fun centroid(changes: List<androidx.compose.ui.input.pointer.PointerInputChange>): Offset {
    var sx = 0f
    var sy = 0f
    for (c in changes) {
        sx += c.position.x
        sy += c.position.y
    }
    return Offset(sx / changes.size, sy / changes.size)
}

private fun pointerAt(window: XdgToplevel?, wl: WlServer, pos: Offset) {
    val h = window?.renderer?.hitTest(pos.x, pos.y) ?: return
    wl.server.input.pointerMotion(h.surface, h.x, h.y)
}
