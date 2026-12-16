package dev.spacestation14.launcher.ui.game

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognizerIntent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spacestation14.launcher.SS14Application
import dev.spacestation14.launcher.data.local.AppSettings
import dev.spacestation14.launcher.data.local.KeyboardSettings
import dev.spacestation14.launcher.di.AppContainer
import dev.spacestation14.launcher.i18n.Key
import dev.spacestation14.launcher.i18n.LocalStrings
import dev.spacestation14.launcher.ui.theme.SS14Theme
import dev.spacestation14.launcher.ui.LocalizedContent
import dev.spacestation14.launcher.wl.BTN_LEFT
import dev.spacestation14.launcher.wl.BTN_RIGHT
import dev.spacestation14.launcher.wl.SurfaceHit
import dev.spacestation14.launcher.wl.WaylandOutput
import dev.spacestation14.launcher.wl.WlServer
import dev.spacestation14.launcher.wl.WlWindowView
import dev.spacestation14.launcher.wl.XdgToplevel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Shows the running Linux app through the in-process Wayland compositor.
 * Touch controls are drawn on top.
 */
class GameActivity : ComponentActivity() {

    private lateinit var voiceLauncher: ActivityResultLauncher<Intent>
    private var voiceConsumer: ((String) -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        voiceLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                val text = result.data
                    ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                    ?.firstOrNull()
                if (!text.isNullOrBlank()) voiceConsumer?.invoke(text)
            }
        }
        instance = java.lang.ref.WeakReference(this)
        enableEdgeToEdge()
        applyImmersive()
        intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }?.let { title ->
            setTitle(title)
            setTaskDescription(android.app.ActivityManager.TaskDescription(title))
        }
        val container = (application as SS14Application).container
        setContent {
            val scope = rememberCoroutineScope()
            LocalizedContent(container) {
                SS14Theme {
                    val settings by container.settingsStore.settings
                        .collectAsStateWithLifecycle(initialValue = AppSettings())
                    val keyboardSettings by container.settingsStore.keyboardSettings
                        .collectAsStateWithLifecycle(initialValue = KeyboardSettings())
                    GameScreen(
                        container = container,
                        resolution = settings.resolution,
                        russianKeyboard = settings.russianKeyboard,
                        gpuComposition = settings.gpuComposition,
                        rmbMode = settings.rmbMode,
                        rmbIntervalMs = settings.rmbIntervalMs,
                        scrollEmulation = settings.scrollEmulation,
                        controlsEnabled = settings.controlsEnabled,
                        handButton = settings.handButton,
                        fpsCounter = settings.fpsCounter,
                        keyboardSettings = keyboardSettings,
                        onKeyboardSettingsChange = {
                            scope.launch { container.settingsStore.setKeyboardSettings(it) }
                        },
                        onVoice = { language -> startVoice(language) },
                        registerVoiceConsumer = { voiceConsumer = it },
                        onExit = { container.launchController.exitGame() }
                    )
                    dev.spacestation14.launcher.ui.components.OpenUrlConfirmDialog(container.openUrlRequests)
                }
            }
        }
    }

    /** Ask Android speech recognition for text and paste the result into the game. */
    private fun startVoice(language: String) {
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (language == "ru") "ru-RU" else "en-US")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            voiceLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            // No speech recognizer installed; the mic key simply does nothing.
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
                preferredRefreshRate = 60f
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
    resolution: String,
    russianKeyboard: Boolean,
    gpuComposition: Boolean,
    rmbMode: String,
    rmbIntervalMs: Int,
    scrollEmulation: Boolean,
    controlsEnabled: Boolean,
    handButton: Boolean,
    fpsCounter: Boolean,
    keyboardSettings: KeyboardSettings,
    onKeyboardSettingsChange: (KeyboardSettings) -> Unit,
    onVoice: (String) -> Unit,
    registerVoiceConsumer: (((String) -> Unit)?) -> Unit,
    onExit: () -> Unit
) {
    var keyboardVisible by remember { mutableStateOf(false) }
    val launchState by container.launchController.state.collectAsStateWithLifecycle()
    // Back closes the on-screen keyboard; it never closes the game window.
    BackHandler {
        if (keyboardVisible) keyboardVisible = false
    }
    WaylandGame(
        wl = container.wlServer,
        resolution = resolution,
        russianKeyboard = russianKeyboard,
        gpuComposition = gpuComposition,
        rmbMode = rmbMode,
        rmbIntervalMs = rmbIntervalMs,
        scrollEmulation = scrollEmulation,
        controlsEnabled = controlsEnabled,
        handButton = handButton,
        fpsCounter = fpsCounter,
        keyboardSettings = keyboardSettings,
        onKeyboardSettingsChange = onKeyboardSettingsChange,
        onVoice = onVoice,
        registerVoiceConsumer = registerVoiceConsumer,
        keyboardVisible = keyboardVisible,
        onKeyboardVisibleChange = { keyboardVisible = it },
        onExit = onExit,
        logLines = launchState.log,
        crashed = launchState.crashed,
        exitCode = launchState.exitCode
    )
}

// ---- Wayland backend ------------------------------------------------------

@Composable
private fun WaylandGame(
    wl: WlServer,
    resolution: String,
    russianKeyboard: Boolean,
    gpuComposition: Boolean,
    rmbMode: String,
    rmbIntervalMs: Int,
    scrollEmulation: Boolean,
    controlsEnabled: Boolean,
    handButton: Boolean,
    fpsCounter: Boolean,
    keyboardSettings: KeyboardSettings,
    onKeyboardSettingsChange: (KeyboardSettings) -> Unit,
    onVoice: (String) -> Unit,
    registerVoiceConsumer: (((String) -> Unit)?) -> Unit,
    keyboardVisible: Boolean,
    onKeyboardVisibleChange: (Boolean) -> Unit,
    onExit: () -> Unit,
    logLines: List<String>,
    crashed: Boolean,
    exitCode: Int?
) {
    val s = LocalStrings.current
    var window by remember { mutableStateOf(wl.window) }
    var stuck by remember { mutableStateOf(false) }
    // "Tap = right click" latch for the RMB-button mode.
    var rmbArmed by remember { mutableStateOf(false) }
    val input = remember(wl) { WlInputTarget(wl) }
    DisposableEffect(input, registerVoiceConsumer) {
        registerVoiceConsumer { text -> input.paste(text) }
        onDispose { registerVoiceConsumer(null) }
    }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val (internalW, internalH) = WaylandOutput.sizeOf(resolution)
    val view = remember { WlWindowView(context, wl) }
    var fps by remember { mutableIntStateOf(0) }

    DisposableEffect(view, fpsCounter) {
        if (fpsCounter) {
            view.onFps = { value -> view.post { fps = value } }
        } else {
            view.onFps = null
            fps = 0
        }
        onDispose { view.onFps = null }
    }

    LaunchedEffect(view, gpuComposition) {
        view.gpuComposition = gpuComposition
    }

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
                .pointerInput(window?.surface, rmbMode, rmbIntervalMs, scrollEmulation, rmbArmed) {
                    val factor = if (size.width > 0) internalW.toFloat() / size.width else 1f
                    val slop = viewConfiguration.touchSlop
                    val wheelStep = 40.dp.toPx()
                    awaitPointerEventScope {
                        var mode = 0 // 0 idle, 1 = LMB, 2 = RMB, 3 = pending double-tap RMB
                        var lastUp = 0L
                        var lastPos = Offset.Zero
                        var pendingDown = Offset.Zero
                        // Two-finger gesture: 1 = undecided, 2 = RMB drag, 3 = wheel scroll.
                        var gesture = 0
                        var scrollAccum = 0f
                        var scrollLastY = 0f
                        var lastCentroid = Offset.Zero
                        var suppressSingle = false
                        val starts = HashMap<Long, Offset>()
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                suppressSingle = false
                                if (gesture == 0) {
                                    starts.clear()
                                    pressed.forEach { starts[it.id.value] = it.position }
                                    gesture = 1
                                    scrollAccum = 0f
                                    // Two fingers are never a click: cancel a pending left press.
                                    if (mode == 1) wl.server.input.pointerButton(BTN_LEFT, false)
                                    if (mode == 2) wl.server.input.pointerButton(BTN_RIGHT, false)
                                    mode = 0
                                }
                                lastCentroid = centroid(pressed) * factor
                                val moved = pressed.maxOf { c ->
                                    (c.position - (starts[c.id.value] ?: c.position)).getDistance()
                                }
                                val leastMoved = pressed.minOf { c ->
                                    (c.position - (starts[c.id.value] ?: c.position)).getDistance()
                                }
                                when (gesture) {
                                    1 -> if (moved > slop * 1.5f) {
                                        // A pinned finger barely moves: distinguish a wheel scroll
                                        // from two fingers dragging together (right button held).
                                        if (scrollEmulation && leastMoved < slop * 0.5f) {
                                            // One finger pinned, the other sweeps: mouse wheel.
                                            gesture = 3
                                            val mover = pressed.maxBy { c ->
                                                (c.position - (starts[c.id.value] ?: c.position)).getDistance()
                                            }
                                            scrollLastY = mover.position.y
                                            pointerAt(window, wl, lastCentroid)
                                        } else {
                                            gesture = 2
                                            pointerAt(window, wl, lastCentroid)
                                            wl.server.input.pointerButton(BTN_RIGHT, true)
                                            mode = 2
                                        }
                                    }
                                    2 -> pointerAt(window, wl, lastCentroid)
                                    3 -> {
                                        val mover = pressed.maxBy { c ->
                                            (c.position - (starts[c.id.value] ?: c.position)).getDistance()
                                        }
                                        scrollAccum += mover.position.y - scrollLastY
                                        scrollLastY = mover.position.y
                                        pointerAt(window, wl, mover.position * factor)
                                        val notches = (scrollAccum / wheelStep).toInt()
                                        if (notches != 0) {
                                            scrollAccum -= notches * wheelStep
                                            // Natural scrolling: dragging down shows content above.
                                            val dir = if (notches > 0) -1 else 1
                                            repeat(abs(notches).coerceAtMost(3)) {
                                                wl.server.input.pointerAxis(0f, dir.toFloat(), 0, dir)
                                            }
                                        }
                                    }
                                }
                                pressed.forEach { it.consume() }
                            } else {
                                if (gesture == 2 && pressed.isNotEmpty()) {
                                    // One finger lifted during a right-button drag: keep the
                                    // button held and follow the finger that is still down.
                                    pointerAt(window, wl, centroid(pressed) * factor)
                                    event.changes.forEach { it.consume() }
                                } else if (gesture != 0) {
                                    // End of a two-finger gesture. An unmoved tap is a right click.
                                    if (gesture == 1) {
                                        pointerAt(window, wl, lastCentroid)
                                        wl.server.input.pointerButton(BTN_RIGHT, true)
                                        wl.server.input.pointerButton(BTN_RIGHT, false)
                                    }
                                    if (mode == 2) wl.server.input.pointerButton(BTN_RIGHT, false)
                                    mode = 0
                                    gesture = 0
                                    // Ignore the finger that is still down until it lifts.
                                    suppressSingle = pressed.isNotEmpty()
                                    event.changes.forEach { it.consume() }
                                } else if (mode == 3 && pressed.isEmpty()) {
                                    // Second tap inside the double-tap interval released without
                                    // moving: that is the right click.
                                    pointerAt(window, wl, lastPos)
                                    wl.server.input.pointerButton(BTN_RIGHT, true)
                                    wl.server.input.pointerButton(BTN_RIGHT, false)
                                    lastUp = SystemClock.uptimeMillis()
                                    mode = 0
                                    suppressSingle = false
                                    event.changes.forEach { it.consume() }
                                } else if (pressed.size == 1) {
                                    val c = pressed[0]
                                    val pos = c.position * factor
                                    lastPos = pos
                                    when {
                                        suppressSingle -> c.consume()
                                        mode == 0 -> {
                                            val now = SystemClock.uptimeMillis()
                                            pointerAt(window, wl, pos)
                                            val quickSecondTap = rmbMode != "button" && now - lastUp < rmbIntervalMs
                                            val armedButton = rmbMode == "button" && rmbArmed
                                            if (armedButton) {
                                                wl.server.input.pointerButton(BTN_RIGHT, true)
                                                mode = 2
                                            } else if (quickSecondTap) {
                                                // Do not press RMB yet: a drag that starts right after
                                                // a tap must still be a left-button drag.
                                                pendingDown = c.position
                                                mode = 3
                                            } else {
                                                wl.server.input.pointerButton(BTN_LEFT, true)
                                                mode = 1
                                            }
                                            c.consume()
                                        }
                                        mode == 3 -> {
                                            if ((c.position - pendingDown).getDistance() > slop * 1.5f) {
                                                pointerAt(window, wl, pos)
                                                wl.server.input.pointerButton(BTN_LEFT, true)
                                                mode = 1
                                            } else {
                                                pointerAt(window, wl, pos)
                                            }
                                            c.consume()
                                        }
                                        else -> {
                                            pointerAt(window, wl, pos)
                                            c.consume()
                                        }
                                    }
                                } else {
                                    when (mode) {
                                        1 -> wl.server.input.pointerButton(BTN_LEFT, false)
                                        2 -> wl.server.input.pointerButton(BTN_RIGHT, false)
                                        3 -> {
                                            pointerAt(window, wl, lastPos)
                                            wl.server.input.pointerButton(BTN_RIGHT, true)
                                            wl.server.input.pointerButton(BTN_RIGHT, false)
                                        }
                                    }
                                    if (mode != 0) {
                                        lastUp = SystemClock.uptimeMillis()
                                        mode = 0
                                    }
                                    suppressSingle = false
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

        if (controlsEnabled) {
            TouchControlsOverlay(
                input = input,
                modifier = Modifier.fillMaxSize(),
                keyboardVisible = keyboardVisible,
                onKeyboardVisibleChange = onKeyboardVisibleChange,
                russianKeyboardEnabled = russianKeyboard,
                keyboardSettings = keyboardSettings,
                onKeyboardSettingsChange = onKeyboardSettingsChange,
                onVoice = onVoice,
                rmbButtonVisible = rmbMode == "button",
                rmbArmed = rmbArmed,
                onRmbToggle = { rmbArmed = !rmbArmed },
                handButtonVisible = handButton
            )
        }

        if (fpsCounter && fps > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0x99000000))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    "$fps FPS",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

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
                        s[Key.GAME_STUCK_TITLE],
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
                    TextButton(onClick = onExit) { Text(s[Key.GAME_CLOSE]) }
                }
            }
        }

        if (crashed) {
            // The client process died while its window was open. Show why and let the user copy the
            // log, instead of silently dropping them back into the launcher with no explanation.
            Box(
                Modifier.fillMaxSize().background(Color(0xF0101010)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        s[Key.TITLE_CLIENT_EXITED],
                        color = Color(0xFFFF7A7A),
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        exitCode?.let { s[Key.ERR_CLIENT_EXITED].format(it) } ?: "",
                        color = Color.White,
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        s[Key.CRASH_HINT],
                        color = Color(0xFF9E9E9E),
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF191919))
                            .padding(8.dp)
                    ) {
                        val scroll = rememberScrollState()
                        SelectionContainer {
                            Text(
                                text = logLines.takeLast(60).joinToString("\n"),
                                color = Color(0xFFB0B0B0),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                modifier = Modifier.fillMaxWidth().verticalScroll(scroll)
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row {
                        TextButton(onClick = {
                            clipboard.setText(AnnotatedString(logLines.joinToString("\n")))
                        }) { Text(s[Key.COPY_LOG]) }
                        TextButton(onClick = onExit) { Text(s[Key.CLOSE]) }
                    }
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
