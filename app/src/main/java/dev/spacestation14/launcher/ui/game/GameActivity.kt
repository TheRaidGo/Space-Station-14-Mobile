package dev.spacestation14.launcher.ui.game

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.speech.RecognizerIntent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.graphics.drawscope.Stroke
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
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
    /** True while Android's speech-recognition activity is in front; that must not stop the game. */
    private var voiceRequestInFlight = false
    /** Set when the launcher itself finishes this window; its destruction must not cancel a newer run. */
    @Volatile private var closingByController = false
    private var stoppedInBackground = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        voiceLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            voiceRequestInFlight = false
            if (result.resultCode == RESULT_OK) {
                val text = result.data
                    ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                    ?.firstOrNull()
                if (!text.isNullOrBlank()) voiceConsumer?.invoke(text)
            }
        }
        instance = java.lang.ref.WeakReference(this)
        Log.i("SS14Run", "GameActivity onCreate")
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
            voiceRequestInFlight = true
            voiceLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            voiceRequestInFlight = false
            // No speech recognizer installed; the mic key simply does nothing.
        }
    }

    override fun onResume() {
        super.onResume()
        (application as SS14Application).container.wlServer.window?.renderer?.requestFrame()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyImmersive()
            (application as SS14Application).container.wlServer.window?.renderer?.requestFrame()
        }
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

    override fun onStop() {
        super.onStop()
        // Minimizing/leaving the game window (Home, another app, screen off) must not leave the
        // Linux client or its audio running invisibly in the background. Finish the game task so
        // returning to the launcher always lands on the launcher, not a dead game window.
        if (isChangingConfigurations || closingByController || voiceRequestInFlight || stoppedInBackground) return
        stoppedInBackground = true
        Log.i("SS14Run", "GameActivity stopped in background; stopping client")
        runCatching {
            val container = (application as SS14Application).container
            container.launchController.onGameWindowDestroyed()
        }.onFailure { Log.e("SS14Run", "failed to stop client on background", it) }
        closingByController = true
        finishAndRemoveTask()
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
        Log.i("SS14Run", "GameActivity onDestroy (changingConfigs=$isChangingConfigurations closingByController=$closingByController)")
        val stopClient = !isChangingConfigurations && !closingByController
        if (instance?.get() === this) instance = null
        if (stopClient) {
            runCatching {
                val container = (application as SS14Application).container
                container.launchController.onGameWindowDestroyed()
            }.onFailure { Log.e("SS14Run", "failed to stop client on window close", it) }
        }
        super.onDestroy()
    }

    companion object {
        private var instance: java.lang.ref.WeakReference<GameActivity>? = null

        fun start(context: Context, title: String?): Boolean {
            // GameActivity is singleTask, so a repeated start reuses this window (onNewIntent)
            // instead of creating the second identical window the document launch mode produced.
            Log.i("SS14Run", "GameActivity.start title=$title")
            return runCatching {
                context.startActivity(createIntent(context, title))
                true
            }.getOrElse {
                Log.e("SS14Run", "GameActivity.start failed", it)
                false
            }
        }

        fun closeActive() {
            val activity = instance?.get() ?: return
            activity.runOnUiThread {
                activity.closingByController = true
                activity.finishAndRemoveTask()
            }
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
    // Toggleable Q mode: armed shows a persistent crosshair and playfield taps press Q/й.
    var qArmed by remember { mutableStateOf(false) }
    val input = remember(wl) { WlInputTarget(wl) }
    DisposableEffect(input, registerVoiceConsumer) {
        registerVoiceConsumer { text -> input.paste(text) }
        onDispose { registerVoiceConsumer(null) }
    }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val nativeSize = remember(context) {
        val (sw, sh) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = context.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = context.resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
        if (sw > 0 && sh > 0) maxOf(sw, sh) to minOf(sw, sh) else null
    }
    val (internalW, internalH) = WaylandOutput.sizeOf(resolution, nativeSize)
    val scope = rememberCoroutineScope()
    var crosshair by remember { mutableStateOf<Offset?>(null) }
    val view = remember { WlWindowView(context, wl) }
    var fps by remember { mutableIntStateOf(0) }
    val crosshairPulse = remember { Animatable(1f) }

    fun pulseCrosshair() {
        scope.launch {
            crosshairPulse.stop()
            crosshairPulse.snapTo(0.55f)
            crosshairPulse.animateTo(1.25f, tween(110))
            crosshairPulse.animateTo(
                1f,
                spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
    }

    fun dropAtPoint(pos: Offset) {
        // pos is in game-surface (internal resolution) pixels; move the cursor there and press Q.
        val fx = (pos.x / internalW.coerceAtLeast(1)).coerceIn(0f, 0.999f)
        val fy = (pos.y / internalH.coerceAtLeast(1)).coerceIn(0f, 0.999f)
        crosshair = Offset(fx, fy)
        pulseCrosshair()
        scope.launch {
            input.movePointer(fx, fy)
            delay(45)
            input.key(GameKeys.Q, true)
            delay(25)
            input.key(GameKeys.Q, false)
        }
    }

    fun setQArmed(armed: Boolean) {
        qArmed = armed
        if (armed) {
            val fx = 0.5f
            val fy = 0.5f
            crosshair = Offset(fx, fy)
            scope.launch { input.movePointer(fx, fy) }
            pulseCrosshair()
        } else {
            crosshair = null
        }
    }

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
            if (w != null) {
                wl.server.input.setKeyboardFocus(w.surface)
            } else {
                qArmed = false
                crosshair = null
            }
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
                .pointerInput(window?.surface, rmbMode, rmbIntervalMs, scrollEmulation, rmbArmed, qArmed, internalW, internalH) {
                    val factor = if (size.width > 0) internalW.toFloat() / size.width else 1f
                    val slop = viewConfiguration.touchSlop
                    val wheelStep = 40.dp.toPx()
                    fun moveTo(pos: Offset) {
                        pointerAt(window, wl, pos)
                        if (crosshair != null) {
                            crosshair = Offset(
                                (pos.x / internalW).coerceIn(0f, 1f),
                                (pos.y / internalH).coerceIn(0f, 1f)
                            )
                        }
                    }
                    coroutineScope {
                        val jobScope = this
                        awaitPointerEventScope {
                            // 0 idle, 1 LMB down, 2 RMB down, 3 single-tap candidate.
                            var mode = 0
                            var lastPos = Offset.Zero
                            var candidateStart = Offset.Zero
                            var candidateDown = 0L
                            var pendingClick: Job? = null

                            fun cancelPendingClick() {
                                pendingClick?.cancel()
                                pendingClick = null
                            }

                            fun clickLeft(pos: Offset) {
                                moveTo(pos)
                                wl.server.input.pointerButton(BTN_LEFT, true)
                                wl.server.input.pointerButton(BTN_LEFT, false)
                            }

                            // Two-finger gesture: 1 = undecided, 2 = RMB drag, 3 = wheel scroll.
                            var gesture = 0
                            var scrollAccum = 0f
                            var scrollLastY = 0f
                            var scrollFinger = -1L
                            var lastCentroid = Offset.Zero
                            var suppressSingle = false
                            val starts = HashMap<Long, Offset>()
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.size >= 2) {
                                    suppressSingle = false
                                    if (gesture == 0) {
                                        cancelPendingClick()
                                        starts.clear()
                                        pressed.forEach { starts[it.id.value] = it.position }
                                        gesture = 1
                                        scrollAccum = 0f
                                        // Two fingers are never a click: cancel a pending press.
                                        if (mode == 1) wl.server.input.pointerButton(BTN_LEFT, false)
                                        if (mode == 2) wl.server.input.pointerButton(BTN_RIGHT, false)
                                        mode = 0
                                    }
                                    lastCentroid = centroid(pressed) * factor
                                    fun distanceFromStart(c: androidx.compose.ui.input.pointer.PointerInputChange) =
                                        (c.position - (starts[c.id.value] ?: c.position)).getDistance()
                                    val moved = pressed.maxOf { distanceFromStart(it) }
                                    val leastMoved = pressed.minOf { distanceFromStart(it) }
                                    when (gesture) {
                                        1 -> if (moved > slop * 1.2f) {
                                            val mover = pressed.maxBy { distanceFromStart(it) }
                                            val moverStart = starts[mover.id.value] ?: mover.position
                                            val moverDelta = mover.position - moverStart
                                            // Fingers jitter while "pinned", so compare the two
                                            // fingers' motion instead of requiring the still
                                            // finger to stay within a tiny absolute threshold.
                                            val otherPinned = leastMoved < slop * 1.1f ||
                                                leastMoved < moved * 0.55f
                                            val verticalSwipe = abs(moverDelta.y) >= abs(moverDelta.x) * 0.8f &&
                                                abs(moverDelta.y) > slop * 0.8f
                                            // A pinned finger + a vertical sweep of the other:
                                            // mouse wheel. Both fingers moving together is RMB drag.
                                            if (scrollEmulation && otherPinned && verticalSwipe) {
                                                gesture = 3
                                                scrollFinger = mover.id.value
                                                scrollAccum = 0f
                                                scrollLastY = moverStart.y
                                                moveTo(lastCentroid)
                                            } else {
                                                gesture = 2
                                                moveTo(lastCentroid)
                                                wl.server.input.pointerButton(BTN_RIGHT, true)
                                                mode = 2
                                            }
                                        }
                                        2 -> moveTo(lastCentroid)
                                        3 -> {
                                            // Stay with the finger that started the scroll even if
                                            // the pinned finger drifts more later on.
                                            val mover = pressed.firstOrNull { it.id.value == scrollFinger }
                                                ?: pressed.maxBy { distanceFromStart(it) }
                                            scrollAccum += mover.position.y - scrollLastY
                                            scrollLastY = mover.position.y
                                            moveTo(mover.position * factor)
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
                                        moveTo(centroid(pressed) * factor)
                                        event.changes.forEach { it.consume() }
                                    } else if (gesture != 0) {
                                        // End of a two-finger gesture. An unmoved tap is a right click.
                                        if (gesture == 1) {
                                            moveTo(lastCentroid)
                                            wl.server.input.pointerButton(BTN_RIGHT, true)
                                            wl.server.input.pointerButton(BTN_RIGHT, false)
                                        }
                                        if (mode == 2) wl.server.input.pointerButton(BTN_RIGHT, false)
                                        mode = 0
                                        gesture = 0
                                        // Ignore the finger that is still down until it lifts.
                                        suppressSingle = pressed.isNotEmpty()
                                        event.changes.forEach { it.consume() }
                                    } else if (pressed.isEmpty()) {
                                        when (mode) {
                                            1 -> wl.server.input.pointerButton(BTN_LEFT, false)
                                            2 -> wl.server.input.pointerButton(BTN_RIGHT, false)
                                            3 -> {
                                                if (qArmed) {
                                                    // Q mode: tap moves the cursor there and presses Q/й.
                                                    dropAtPoint(lastPos)
                                                } else {
                                                    // Single tap: wait out the double-tap interval before
                                                    // clicking LMB so a second tap can still become RMB
                                                    // without ever emitting a left click.
                                                    val held = SystemClock.uptimeMillis() - candidateDown
                                                    if (held >= rmbIntervalMs) {
                                                        clickLeft(lastPos)
                                                    } else {
                                                        cancelPendingClick()
                                                        val pos = lastPos
                                                        pendingClick = jobScope.launch {
                                                            delay(rmbIntervalMs.toLong())
                                                            clickLeft(pos)
                                                            pendingClick = null
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        if (mode != 0) {
                                            mode = 0
                                            event.changes.forEach { it.consume() }
                                        }
                                        suppressSingle = false
                                    } else if (pressed.size == 1) {
                                        val c = pressed[0]
                                        val pos = c.position * factor
                                        lastPos = pos
                                        if (suppressSingle) {
                                            c.consume()
                                        } else if (mode == 0) {
                                            if (pendingClick != null) {
                                                // Second tap inside the interval: press RMB right
                                                // away. Holding and dragging is an RMB drag;
                                                // releasing is a right click. No LMB event is sent.
                                                cancelPendingClick()
                                                moveTo(pos)
                                                wl.server.input.pointerButton(BTN_RIGHT, true)
                                                mode = 2
                                            } else {
                                                moveTo(pos)
                                                if (qArmed) {
                                                    candidateStart = c.position
                                                    candidateDown = SystemClock.uptimeMillis()
                                                    mode = 3
                                                } else if (rmbMode == "button") {
                                                    if (rmbArmed) {
                                                        wl.server.input.pointerButton(BTN_RIGHT, true)
                                                        mode = 2
                                                    } else {
                                                        wl.server.input.pointerButton(BTN_LEFT, true)
                                                        mode = 1
                                                    }
                                                } else {
                                                    candidateStart = c.position
                                                    candidateDown = SystemClock.uptimeMillis()
                                                    mode = 3
                                                }
                                            }
                                            c.consume()
                                        } else if (mode == 3) {
                                            if (!qArmed && (c.position - candidateStart).getDistance() > slop * 1.5f) {
                                                // Moved past tap slop: start a left-button drag at
                                                // the original touch point.
                                                moveTo(candidateStart * factor)
                                                wl.server.input.pointerButton(BTN_LEFT, true)
                                                mode = 1
                                                moveTo(pos)
                                            } else {
                                                moveTo(pos)
                                            }
                                            c.consume()
                                        } else {
                                            moveTo(pos)
                                            c.consume()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
        ) {
            AndroidView(modifier = Modifier.fillMaxSize(), factory = { view })

            Canvas(modifier = Modifier.fillMaxSize()) {
                val c = crosshair ?: return@Canvas
                val center = Offset(size.width * c.x, size.height * c.y)
                val pulse = crosshairPulse.value
                val arm = 14.dp.toPx() * pulse
                val radius = 10.dp.toPx() * pulse
                val stroke = 2.dp.toPx()
                val color = Color.White.copy(alpha = 0.9f)
                drawCircle(color = color, radius = radius, center = center, style = Stroke(width = stroke))
                drawLine(color, center - Offset(arm, 0f), center + Offset(arm, 0f), strokeWidth = stroke)
                drawLine(color, center - Offset(0f, arm), center + Offset(0f, arm), strokeWidth = stroke)
                drawCircle(color, radius = 1.5.dp.toPx(), center = center)
            }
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
                handButtonVisible = handButton,
                onSwapHands = {
                    setQArmed(false)
                },
                qButtonVisible = true,
                qArmed = qArmed,
                onQToggle = { setQArmed(!qArmed) }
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
