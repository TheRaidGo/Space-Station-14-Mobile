package dev.spacestation14.launcher.ui.game

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlin.math.roundToInt
import kotlin.math.sqrt
import dev.spacestation14.launcher.data.local.KeyboardSettings
import dev.spacestation14.launcher.data.local.languageList
import dev.spacestation14.launcher.data.local.palette
import dev.spacestation14.launcher.ui.components.KeyboardSettingsPanel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Touch overlay: a movable analog stick (W/A/S/D), a movable keyboard button and
 * a translucent on-screen keyboard with English and Russian layouts. There are
 * no action buttons; right-click is a double-tap or a two-finger hold on the
 * play area.
 */
@Composable
fun TouchControlsOverlay(
    input: GameInputTarget,
    modifier: Modifier = Modifier,
    keyboardVisible: Boolean,
    onKeyboardVisibleChange: (Boolean) -> Unit,
    russianKeyboardEnabled: Boolean = true,
    keyboardSettings: KeyboardSettings = KeyboardSettings(),
    onKeyboardSettingsChange: (KeyboardSettings) -> Unit = {},
    onVoice: (String) -> Unit = {},
    rmbButtonVisible: Boolean = false,
    rmbArmed: Boolean = false,
    onRmbToggle: () -> Unit = {},
    handButtonVisible: Boolean = true,
    onSwapHands: () -> Unit = {},
    qButtonVisible: Boolean = true,
    qArmed: Boolean = false,
    onQToggle: () -> Unit = {}
) {
    val s = dev.spacestation14.launcher.i18n.LocalStrings.current
    val pressedMove = remember { mutableSetOf<GameKey>() }
    var joyDelta by remember { mutableStateOf(Offset.Zero) }
    var keyButtonDelta by remember { mutableStateOf(Offset.Zero) }
    var rmbButtonDelta by remember { mutableStateOf(Offset.Zero) }
    var handButtonDelta by remember { mutableStateOf(Offset.Zero) }
    var dropButtonDelta by remember { mutableStateOf(Offset.Zero) }

    // Press feedback for the hand-swap, Q and keyboard buttons.
    val animScope = rememberCoroutineScope()
    val handScale = remember { Animatable(1f) }
    val handFlash = remember { Animatable(0f) }
    val handRotate = remember { Animatable(0f) }
    val dropScale = remember { Animatable(1f) }
    val dropFlash = remember { Animatable(0f) }
    val dropDip = remember { Animatable(0f) }
    val dropSlidePx = with(LocalDensity.current) { 6.dp.toPx() }
    val keyScale = remember { Animatable(1f) }
    val keyFlash = remember { Animatable(0f) }
    val keyRotate = remember { Animatable(0f) }

    fun animateHandButton() {
        animScope.launch {
            handScale.stop()
            handScale.snapTo(1f)
            handScale.animateTo(0.82f, tween(65))
            handScale.animateTo(1.1f, tween(110))
            handScale.animateTo(
                1f,
                spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
        animScope.launch {
            handFlash.stop()
            handFlash.snapTo(1f)
            handFlash.animateTo(0f, tween(380))
        }
        animScope.launch {
            handRotate.stop()
            handRotate.snapTo(0f)
            handRotate.animateTo(0f, keyframes {
                durationMillis = 420
                -18f at 70
                16f at 140
                -10f at 210
                6f at 280
                0f at 350
            })
        }
    }

    fun animateDropButton() {
        animScope.launch {
            dropScale.stop()
            dropScale.snapTo(1f)
            dropScale.animateTo(0.8f, tween(65))
            dropScale.animateTo(1.08f, tween(110))
            dropScale.animateTo(
                1f,
                spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
        animScope.launch {
            dropFlash.stop()
            dropFlash.snapTo(1f)
            dropFlash.animateTo(0f, tween(380))
        }
        animScope.launch {
            dropDip.stop()
            dropDip.snapTo(0f)
            dropDip.animateTo(1f, tween(85))
            dropDip.animateTo(0f, tween(220))
        }
    }

    fun animateKeyButton() {
        animScope.launch {
            keyScale.stop()
            keyScale.snapTo(1f)
            keyScale.animateTo(0.82f, tween(65))
            keyScale.animateTo(1.1f, tween(110))
            keyScale.animateTo(
                1f,
                spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
        animScope.launch {
            keyFlash.stop()
            keyFlash.snapTo(1f)
            keyFlash.animateTo(0f, tween(380))
        }
        animScope.launch {
            keyRotate.stop()
            keyRotate.snapTo(0f)
            keyRotate.animateTo(0f, keyframes {
                durationMillis = 420
                -18f at 70
                16f at 140
                -10f at 210
                6f at 280
                0f at 350
            })
        }
    }

    // Kept here (always in composition) so the chosen layout survives hiding/showing the keyboard.
    val languages = keyboardSettings.languageList()
    var keyboardRussian by remember {
        mutableStateOf(keyboardSettings.defaultLanguage == "ru" && "ru" in languages)
    }
    LaunchedEffect(languages) {
        if (languages.size == 1) keyboardRussian = "ru" in languages
    }
    LaunchedEffect(russianKeyboardEnabled) {
        if (!russianKeyboardEnabled) keyboardRussian = false
    }
    // Also remember the tab (letters/symbols) across hide/show, but never reopen on the settings panel.
    var keyboardMode by remember { mutableStateOf(KeyboardMode.LETTERS) }
    LaunchedEffect(keyboardVisible) {
        if (!keyboardVisible && keyboardMode == KeyboardMode.SETTINGS) keyboardMode = KeyboardMode.LETTERS
    }

    BoxWithConstraints(modifier) {
        val boundW = constraints.maxWidth.toFloat()
        val boundH = constraints.maxHeight.toFloat()
        val joyBounds = remember { OverlayBounds() }
        val keyBounds = remember { OverlayBounds() }
        val rmbBounds = remember { OverlayBounds() }
        val handBounds = remember { OverlayBounds() }
        val dropBounds = remember { OverlayBounds() }

        // With the keyboard open, lift the small buttons above it so they never sit on its keys.
        val kbScale = keyboardSettings.keySize.coerceIn(60, 180) / 100f
        val kbHeight = if (keyboardMode == KeyboardMode.SETTINGS) {
            ((30f * kbScale) + 5f + (280f * kbScale) + 5f + (30f * kbScale) + 16f).dp
        } else {
            // Combined F1-F12/toolbar row + 3 key rows + bottom row + gaps + panel padding.
            ((190f * kbScale) + 36f).dp
        }
        val maxLift = with(LocalDensity.current) { (constraints.maxHeight * 0.45f / density).dp }
        val buttonLift = if (keyboardVisible && keyboardSettings.liftButtons) {
            minOf(kbHeight + 8.dp, maxLift)
        } else {
            0.dp
        }
        // A button the user already dragged up has less room left; never push it past the top.
        val pxDensity = LocalDensity.current.density
        val screenHPx = constraints.maxHeight.toFloat()
        fun liftFor(baseBottom: Dp, deltaY: Float): Dp {
            val allowed = screenHPx - baseBottom.value * pxDensity -
                64f * pxDensity - 8f * pxDensity + deltaY
            return (maxOf(0f, minOf(buttonLift.value * pxDensity, allowed)) / pxDensity).dp
        }
        // One shared lift for the whole right-hand column so the buttons never overlap.
        val columnLifts = buildList {
            add(liftFor(34.dp, keyButtonDelta.y))
            if (rmbButtonVisible) add(liftFor(106.dp, rmbButtonDelta.y))
            if (handButtonVisible) add(liftFor(178.dp, handButtonDelta.y))
            add(liftFor(250.dp, dropButtonDelta.y))
        }
        val columnLift = columnLifts.minOrNull() ?: 0.dp

        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 26.dp, bottom = 34.dp)
                .offset { IntOffset(joyDelta.x.roundToInt(), joyDelta.y.roundToInt()) }
                .onGloballyPositioned { joyBounds.update(it, joyDelta) }
        ) {
            VirtualJoystick(
                modifier = Modifier.size(150.dp),
                onChange = { x, y -> applyMove(input, pressedMove, x, y) }
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(34.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.12f))
                    .pointerInput(Unit) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            joyDelta = joyBounds.clamp(joyDelta + drag, boundW, boundH)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("✥", color = Color.White.copy(alpha = 0.8f), fontSize = 16.sp)
            }
        }

        if (keyboardVisible) {
            OnScreenKeyboard(
                input = input,
                russianKeyboardEnabled = russianKeyboardEnabled,
                settings = keyboardSettings,
                onSettingsChange = onKeyboardSettingsChange,
                onVoice = onVoice,
                russian = keyboardRussian,
                onRussianChange = { keyboardRussian = it },
                mode = keyboardMode,
                onModeChange = { keyboardMode = it },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
            )
        }

        if (rmbButtonVisible) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 22.dp, bottom = 106.dp + columnLift)
                    .offset { IntOffset(rmbButtonDelta.x.roundToInt(), rmbButtonDelta.y.roundToInt()) }
                    .onGloballyPositioned { rmbBounds.update(it, rmbButtonDelta) }
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (rmbArmed) Color(0xFFE8C15A).copy(alpha = 0.88f)
                            else Color.White.copy(alpha = 0.16f)
                        )
                        .pointerInput(Unit) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                rmbButtonDelta = rmbBounds.clamp(rmbButtonDelta + drag, boundW, boundH)
                            }
                        }
                        .clickable(onClick = onRmbToggle),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        s[dev.spacestation14.launcher.i18n.Key.RMB_BUTTON],
                        color = if (rmbArmed) Color(0xFF161616) else Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }
            }
        }

        // Hand button: one tap presses X (swap hands in SS14). Draggable like the others.
        if (handButtonVisible) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 22.dp, bottom = 178.dp + columnLift)
                    .offset { IntOffset(handButtonDelta.x.roundToInt(), handButtonDelta.y.roundToInt()) }
                    .graphicsLayer {
                        scaleX = handScale.value
                        scaleY = handScale.value
                    }
                    .onGloballyPositioned { handBounds.update(it, handButtonDelta) }
            ) {
                val handFlashValue = handFlash.value.coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(50))
                        .background(
                            lerp(
                                Color.White.copy(alpha = 0.16f),
                                Color(0xFFE8C15A).copy(alpha = 0.9f),
                                handFlashValue
                            )
                        )
                        .pointerInput(Unit) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                handButtonDelta = handBounds.clamp(handButtonDelta + drag, boundW, boundH)
                            }
                        }
                        .clickable {
                            animateHandButton()
                            onSwapHands()
                            tap(input, GameKeys.X)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    // FE0E forces the monochrome text glyph: the default emoji renders as a yellow hand.
                    Text(
                        "✋\uFE0E",
                        color = lerp(Color.White, Color(0xFF161616), handFlashValue),
                        fontSize = 26.sp,
                        modifier = Modifier.graphicsLayer {
                            rotationZ = handRotate.value
                            translationX = handRotate.value * 0.5f
                        }
                    )
                }
            }
        }

        // Q button: toggleable drop mode. Armed shows a crosshair and tapping the playfield
        // moves the cursor there and presses Q (й on the Russian layout).
        if (qButtonVisible) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 22.dp, bottom = 250.dp + columnLift)
                    .offset { IntOffset(dropButtonDelta.x.roundToInt(), dropButtonDelta.y.roundToInt()) }
                    .graphicsLayer {
                        scaleX = dropScale.value
                        scaleY = dropScale.value
                    }
                    .onGloballyPositioned { dropBounds.update(it, dropButtonDelta) }
            ) {
                val dropFlashValue = dropFlash.value.coerceIn(0f, 1f)
                val baseColor = if (qArmed) Color(0xFFE8C15A).copy(alpha = 0.9f)
                else Color.White.copy(alpha = 0.16f)
                val flashTarget = if (qArmed) Color.White.copy(alpha = 0.55f)
                else Color(0xFFE8C15A).copy(alpha = 0.9f)
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(50))
                        .background(lerp(baseColor, flashTarget, dropFlashValue))
                        .pointerInput(Unit) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                dropButtonDelta = dropBounds.clamp(dropButtonDelta + drag, boundW, boundH)
                            }
                        }
                        .pointerInput(Unit) {
                            detectTapGestures {
                                animateDropButton()
                                onQToggle()
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Q↓",
                        color = if (qArmed) Color(0xFF161616)
                        else lerp(Color.White, Color(0xFF161616), dropFlashValue),
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        modifier = Modifier.graphicsLayer {
                            translationY = dropDip.value * dropSlidePx
                        }
                    )
                }
            }
        }

        // Drawn last so it stays above the keyboard panel and can turn it off.
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 22.dp, bottom = 34.dp + columnLift)
                .offset { IntOffset(keyButtonDelta.x.roundToInt(), keyButtonDelta.y.roundToInt()) }
                .graphicsLayer {
                    scaleX = keyScale.value
                    scaleY = keyScale.value
                }
                .onGloballyPositioned { keyBounds.update(it, keyButtonDelta) }
        ) {
            val keyFlashValue = keyFlash.value.coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        lerp(
                            if (keyboardVisible) Color.White.copy(alpha = 0.32f)
                            else Color.White.copy(alpha = 0.16f),
                            Color(0xFFE8C15A).copy(alpha = 0.9f),
                            keyFlashValue
                        )
                    )
                    .pointerInput(Unit) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            keyButtonDelta = keyBounds.clamp(keyButtonDelta + drag, boundW, boundH)
                        }
                    }
                    .clickable {
                        animateKeyButton()
                        onKeyboardVisibleChange(!keyboardVisible)
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (keyboardVisible) "⌨×" else "⌨",
                    color = lerp(Color.White, Color(0xFF161616), keyFlashValue),
                    fontSize = 26.sp,
                    modifier = Modifier.graphicsLayer {
                        rotationZ = keyRotate.value
                    }
                )
            }
        }
    }
}

/** Remembers an overlay element's natural position so a drag can keep it fully on screen. */
private class OverlayBounds {
    private var base = Offset.Zero
    private var width = 0f
    private var height = 0f

    fun update(coords: LayoutCoordinates, delta: Offset) {
        val pos = coords.positionInRoot()
        base = Offset(pos.x - delta.x, pos.y - delta.y)
        width = coords.size.width.toFloat()
        height = coords.size.height.toFloat()
    }

    fun clamp(delta: Offset, parentW: Float, parentH: Float): Offset {
        val x = (base.x + delta.x).coerceIn(0f, (parentW - width).coerceAtLeast(0f)) - base.x
        val y = (base.y + delta.y).coerceIn(0f, (parentH - height).coerceAtLeast(0f)) - base.y
        return Offset(x, y)
    }
}

@Composable
fun VirtualJoystick(modifier: Modifier = Modifier, onChange: (Float, Float) -> Unit) {
    var knob by remember { mutableStateOf(Offset.Zero) }
    val travel = with(LocalDensity.current) { 42.dp.toPx() }

    Canvas(
        modifier = modifier.pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { offset ->
                    val center = Offset(size.width / 2f, size.height / 2f)
                    knob = clampToCircle(offset - center, travel)
                    onChange(
                        (knob.x / travel).coerceIn(-1f, 1f),
                        (knob.y / travel).coerceIn(-1f, 1f)
                    )
                },
                onDragEnd = {
                    knob = Offset.Zero
                    onChange(0f, 0f)
                },
                onDragCancel = {
                    knob = Offset.Zero
                    onChange(0f, 0f)
                },
                onDrag = { change, _ ->
                    change.consume()
                    val center = Offset(size.width / 2f, size.height / 2f)
                    knob = clampToCircle(change.position - center, travel)
                    onChange(
                        (knob.x / travel).coerceIn(-1f, 1f),
                        (knob.y / travel).coerceIn(-1f, 1f)
                    )
                }
            )
        }
    ) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val baseRadius = size.minDimension / 2f
        val knobRadius = baseRadius / 2.6f

        drawCircle(Color.White.copy(alpha = 0.10f), baseRadius, center)
        drawCircle(
            Color.White.copy(alpha = 0.30f),
            baseRadius,
            center,
            style = Stroke(width = 2.dp.toPx())
        )
        drawCircle(Color.White.copy(alpha = 0.45f), knobRadius, center + knob)
        drawCircle(
            Color.White.copy(alpha = 0.95f),
            knobRadius,
            center + knob,
            style = Stroke(width = 3.dp.toPx())
        )
    }
}

/** Extra letters reachable by long-pressing a key on the Russian layout. */
private val RU_LONG_PRESS = mapOf('е' to 'ё', 'ь' to 'ъ')

/** Gboard-style long presses on the number row. */
private val NUMBER_LONG_PRESS = mapOf(
    '1' to '!', '2' to '@', '3' to '#', '4' to '$', '5' to '%',
    '6' to '^', '7' to '&', '8' to '*', '9' to '(', '0' to ')'
)

enum class KeyboardMode { LETTERS, SYMBOLS, MORE, SETTINGS }

// Gboard-style symbol pages: digits, @#$%&*()!", then =+-/_':;?
private val SYMBOL_ROWS = listOf("1234567890", "@#$%&*()!\"", "=+-/_':;?")
private val MORE_ROWS = listOf("~\\|<>°^", "©®™€£¥¢§", "±×÷≠≤≥∞√")

@Composable
fun OnScreenKeyboard(
    input: GameInputTarget,
    russianKeyboardEnabled: Boolean = true,
    settings: KeyboardSettings = KeyboardSettings(),
    onSettingsChange: (KeyboardSettings) -> Unit = {},
    onVoice: (String) -> Unit = {},
    russian: Boolean = false,
    onRussianChange: (Boolean) -> Unit = {},
    mode: KeyboardMode = KeyboardMode.LETTERS,
    onModeChange: (KeyboardMode) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val s = dev.spacestation14.launcher.i18n.LocalStrings.current
    val clipboard = LocalClipboardManager.current
    val palette = settings.palette()
    val accent = Color(palette.accent)
    val panelColor = Color(palette.background).copy(alpha = settings.bgAlpha.coerceIn(0, 100) / 100f)
    val keyAlpha = settings.keyAlpha.coerceIn(2, 100) / 100f
    val scale = settings.keySize.coerceIn(60, 180) / 100f
    val keyHeight = (40f * scale).dp
    val compactHeight = (30f * scale).dp

    val langs = settings.languageList()
    var shift by remember { mutableStateOf(false) }
    LaunchedEffect(russianKeyboardEnabled) {
        if (!russianKeyboardEnabled) shift = false
    }

    val rows = when (mode) {
        KeyboardMode.LETTERS -> if (russian) {
            listOf("йцукенгшщзх", "фывапролджэ", "ячсмитьбю")
        } else {
            listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        }
        KeyboardMode.SYMBOLS -> SYMBOL_ROWS
        KeyboardMode.MORE -> MORE_ROWS
        KeyboardMode.SETTINGS -> emptyList()
    }

    fun switchMode(next: KeyboardMode) {
        onModeChange(next)
        shift = false
    }

    val startPad = if (settings.oneHanded == "right") 96.dp else 0.dp
    val endPad = if (settings.oneHanded == "left") 96.dp else 0.dp

    Surface(
        modifier = modifier,
        color = panelColor,
        contentColor = Color.White,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    ) {
        Column(
            modifier = Modifier
                .padding(start = startPad, end = endPad)
                .padding(horizontal = 6.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (mode == KeyboardMode.SETTINGS) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    GameKeys.functionKeys.forEachIndexed { index, key ->
                        KbKey(
                            label = "F${index + 1}",
                            modifier = Modifier.weight(1f),
                            height = compactHeight, alpha = keyAlpha, accent = accent,
                            compact = true,
                            onClick = { tap(input, key) }
                        )
                    }
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height((280f * scale).dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    KeyboardSettingsPanel(settings, onSettingsChange)
                }
                KbKey(
                    label = "✔ " + s[dev.spacestation14.launcher.i18n.Key.KB_DONE],
                    modifier = Modifier.fillMaxWidth().height(compactHeight),
                    height = compactHeight, alpha = keyAlpha, accent = accent,
                    onClick = { switchMode(KeyboardMode.LETTERS) }
                )
            } else {
                // F1-F12 and the toolbar keys share one row so the keyboard stays compact.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GameKeys.functionKeys.forEachIndexed { index, key ->
                        KbKey(
                            label = "F${index + 1}",
                            modifier = Modifier.weight(1f),
                            height = compactHeight, alpha = keyAlpha, accent = accent,
                            compact = true,
                            onClick = { tap(input, key) }
                        )
                    }
                    KbKey(
                        label = "Esc",
                        modifier = Modifier.weight(1.15f),
                        height = compactHeight, alpha = keyAlpha, accent = accent,
                        compact = true,
                        onClick = { tap(input, GameKeys.Escape) }
                    )
                    KbKey(
                        label = "Copy",
                        modifier = Modifier.weight(1.25f),
                        height = compactHeight, alpha = keyAlpha, accent = accent,
                        compact = true,
                        onClick = { input.copy() }
                    )
                    KbKey(
                        label = "Paste",
                        modifier = Modifier.weight(1.3f),
                        height = compactHeight, alpha = keyAlpha, accent = accent,
                        compact = true,
                        onClick = {
                            val text = clipboard.getText()?.text
                            if (!text.isNullOrEmpty()) input.paste(text)
                        }
                    )
                    KbKey(
                        label = "⚙",
                        modifier = Modifier.weight(0.95f),
                        height = compactHeight, alpha = keyAlpha, accent = accent,
                        compact = true,
                        onClick = { switchMode(KeyboardMode.SETTINGS) }
                    )
                }

                rows.forEachIndexed { rowIndex, row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // Gboard indents the home row by half a key on each side and gives Shift
                        // and Backspace a wider slot on the third row.
                        if (mode == KeyboardMode.LETTERS && rowIndex == 1) {
                            Spacer(Modifier.weight(0.5f))
                        }
                        if (mode == KeyboardMode.LETTERS && rowIndex == 2) {
                            KbKey(
                                label = "⇧",
                                modifier = Modifier.weight(1.4f),
                                height = keyHeight, alpha = keyAlpha, accent = accent,
                                highlighted = shift,
                                onClick = { shift = !shift }
                            )
                        }
                        row.forEach { ch ->
                            val variants = when (mode) {
                                KeyboardMode.LETTERS -> if (russian) {
                                    RU_LONG_PRESS[ch]?.let { listOf(if (shift) it.uppercaseChar() else it) }
                                        ?: emptyList()
                                } else emptyList()
                                KeyboardMode.SYMBOLS -> NUMBER_LONG_PRESS[ch]?.let { listOf(it) } ?: emptyList()
                                KeyboardMode.MORE -> emptyList()
                                KeyboardMode.SETTINGS -> emptyList()
                            }
                            val label = if (mode == KeyboardMode.LETTERS && shift) ch.uppercaseChar().toString() else ch.toString()
                            KbKey(
                                label = label,
                                modifier = Modifier.weight(1f),
                                height = keyHeight, alpha = keyAlpha, accent = accent,
                                variants = variants,
                                onClick = {
                                    input.typeChar(if (mode == KeyboardMode.LETTERS && shift) ch.uppercaseChar() else ch)
                                },
                                onVariant = { input.typeChar(it) }
                            )
                        }
                        if (mode == KeyboardMode.LETTERS && rowIndex == 2) {
                            KbKey(
                                label = "⌫",
                                modifier = Modifier.weight(1.4f),
                                height = keyHeight, alpha = keyAlpha, accent = accent,
                                onClick = { tap(input, GameKeys.Backspace) }
                            )
                        }
                        if (mode == KeyboardMode.LETTERS && rowIndex == 1) {
                            Spacer(Modifier.weight(0.5f))
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    KbKey(
                        label = if (mode == KeyboardMode.LETTERS) "?123" else "ABC",
                        modifier = Modifier.weight(1.3f),
                        height = keyHeight, alpha = keyAlpha, accent = accent,
                        onClick = {
                            switchMode(
                                if (mode == KeyboardMode.LETTERS) KeyboardMode.SYMBOLS else KeyboardMode.LETTERS
                            )
                        }
                    )
                    // Gboard keeps comma and period on the bottom row in every layout.
                    KbKey(
                        label = ",",
                        modifier = Modifier.weight(1f),
                        height = keyHeight, alpha = keyAlpha, accent = accent,
                        onClick = { input.typeChar(',') }
                    )
                    if (mode != KeyboardMode.LETTERS) {
                        KbKey(
                            label = if (mode == KeyboardMode.SYMBOLS) "=\\<" else "?123",
                            modifier = Modifier.weight(1f),
                            height = keyHeight, alpha = keyAlpha, accent = accent,
                            onClick = {
                                switchMode(
                                    if (mode == KeyboardMode.SYMBOLS) KeyboardMode.MORE else KeyboardMode.SYMBOLS
                                )
                            }
                        )
                    }
                    if (mode == KeyboardMode.LETTERS && langs.size > 1) {
                        KbKey(
                            label = if (russian) "RU" else "EN",
                            modifier = Modifier.weight(1f),
                            height = keyHeight, alpha = keyAlpha, accent = accent,
                            onClick = {
                                if (russianKeyboardEnabled) {
                                    onRussianChange(!russian)
                                    shift = false
                                }
                            }
                        )
                    }
                    if (settings.voice) {
                        KbKey(
                            label = "🎤",
                            modifier = Modifier.weight(1f),
                            height = keyHeight, alpha = keyAlpha, accent = accent,
                            onClick = { onVoice(settings.defaultLanguage) }
                        )
                    }
                    KbKey(
                        label = s[dev.spacestation14.launcher.i18n.Key.TOUCH_SPACE],
                        modifier = Modifier.weight(4f),
                        height = keyHeight, alpha = keyAlpha, accent = accent,
                        onClick = { input.typeChar(' ') }
                    )
                    KbKey(
                        label = ".",
                        modifier = Modifier.weight(1f),
                        height = keyHeight, alpha = keyAlpha, accent = accent,
                        onClick = { input.typeChar('.') }
                    )
                    KbKey(
                        label = "⏎",
                        modifier = Modifier.weight(1.4f),
                        height = keyHeight, alpha = keyAlpha, accent = accent,
                        onClick = { tap(input, GameKeys.Enter) }
                    )
                }
            }
        }
    }
}

@Composable
private fun KbKey(
    label: String,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    compact: Boolean = false,
    height: Dp = 40.dp,
    alpha: Float = 0.14f,
    accent: Color = Color.White,
    variants: List<Char> = emptyList(),
    onClick: () -> Unit,
    onVariant: (Char) -> Unit = {}
) {
    var pressed by remember { mutableStateOf(false) }
    var showVariants by remember { mutableStateOf(false) }
    val currentClick = androidx.compose.runtime.rememberUpdatedState(onClick)
    val currentVariant = androidx.compose.runtime.rememberUpdatedState(onVariant)
    val currentVariants = androidx.compose.runtime.rememberUpdatedState(variants)
    val popupOffset = with(LocalDensity.current) { 54.dp.roundToPx() }
    val background = when {
        pressed -> accent.copy(alpha = 0.55f)
        highlighted -> accent.copy(alpha = 0.35f)
        else -> Color.White.copy(alpha = alpha)
    }
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .clip(RoundedCornerShape(6.dp))
                .background(background)
                .pointerInput(Unit) {
                    val longPressTimeout = viewConfiguration.longPressTimeoutMillis
                    awaitEachGesture {
                        awaitFirstDown()
                        pressed = true
                        val up = withTimeoutOrNull(longPressTimeout) {
                            waitForUpOrCancellation()
                        }
                        if (up == null) {
                            if (currentVariants.value.isNotEmpty()) {
                                showVariants = true
                            } else {
                                currentClick.value()
                            }
                            waitForUpOrCancellation()
                        } else if (!up.pressed) {
                            currentClick.value()
                        }
                        pressed = false
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                label,
                color = if (highlighted) accent else Color.White,
                fontWeight = FontWeight.Medium,
                fontSize = if (compact) 11.sp else 16.sp,
                maxLines = 1,
                softWrap = false
            )
        }

        if (showVariants) {
            Popup(
                alignment = Alignment.TopCenter,
                offset = IntOffset(0, -popupOffset),
                onDismissRequest = { showVariants = false },
                properties = PopupProperties(focusable = false)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    currentVariants.value.forEach { v ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White.copy(alpha = 0.92f))
                                .pointerInput(v) {
                                    detectTapGestures {
                                        currentVariant.value(v)
                                        showVariants = false
                                    }
                                }
                                .padding(horizontal = 18.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(v.toString(), color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        }
                    }
                }
            }
        }
    }
}

private fun tap(input: GameInputTarget, key: GameKey) {
    input.key(key, true)
    input.key(key, false)
}

private fun applyMove(
    input: GameInputTarget,
    pressed: MutableSet<GameKey>,
    x: Float,
    y: Float
) {
    val deadzone = 0.24f
    val target = mutableSetOf<GameKey>()
    if (y < -deadzone) target.add(GameKeys.W)
    if (y > deadzone) target.add(GameKeys.S)
    if (x < -deadzone) target.add(GameKeys.A)
    if (x > deadzone) target.add(GameKeys.D)

    for (key in target) if (key !in pressed) input.key(key, true)
    for (key in pressed) if (key !in target) input.key(key, false)

    pressed.clear()
    pressed.addAll(target)
}

private fun clampToCircle(offset: Offset, maxLength: Float): Offset {
    val distance = sqrt(offset.x * offset.x + offset.y * offset.y)
    if (distance <= maxLength || distance == 0f) return offset
    val scale = maxLength / distance
    return Offset(offset.x * scale, offset.y * scale)
}