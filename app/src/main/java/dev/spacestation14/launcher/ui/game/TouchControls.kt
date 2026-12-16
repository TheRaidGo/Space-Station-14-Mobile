package dev.spacestation14.launcher.ui.game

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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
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
    handButtonVisible: Boolean = true
) {
    val s = dev.spacestation14.launcher.i18n.LocalStrings.current
    val pressedMove = remember { mutableSetOf<GameKey>() }
    var joyDelta by remember { mutableStateOf(Offset.Zero) }
    var keyButtonDelta by remember { mutableStateOf(Offset.Zero) }
    var rmbButtonDelta by remember { mutableStateOf(Offset.Zero) }
    var handButtonDelta by remember { mutableStateOf(Offset.Zero) }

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

        // With the keyboard open, lift the small buttons above it so they never sit on its keys.
        val kbScale = keyboardSettings.keySize.coerceIn(60, 180) / 100f
        val kbRows = if (keyboardMode == KeyboardMode.SETTINGS) 2 else 5
        val kbHeight = (kbRows * 40f * kbScale + (kbRows - 1) * 5f + 16f).dp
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
        val rmbLift = liftFor(112.dp, rmbButtonDelta.y)
        val handLift = liftFor(34.dp, handButtonDelta.y)
        val keyLift = liftFor(34.dp, keyButtonDelta.y)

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
                    .padding(end = 24.dp, bottom = 112.dp + rmbLift)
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
                    .padding(end = 96.dp, bottom = 34.dp + handLift)
                    .offset { IntOffset(handButtonDelta.x.roundToInt(), handButtonDelta.y.roundToInt()) }
                    .onGloballyPositioned { handBounds.update(it, handButtonDelta) }
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.16f))
                        .pointerInput(Unit) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                handButtonDelta = handBounds.clamp(handButtonDelta + drag, boundW, boundH)
                            }
                        }
                        .clickable { tap(input, GameKeys.X) },
                    contentAlignment = Alignment.Center
                ) {
                    // FE0E forces the monochrome text glyph: the default emoji renders as a yellow hand.
                    Text("✋\uFE0E", color = Color.White, fontSize = 26.sp)
                }
            }
        }

        // Drawn last so it stays above the keyboard panel and can turn it off.
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 22.dp, bottom = 34.dp + keyLift)
                .offset { IntOffset(keyButtonDelta.x.roundToInt(), keyButtonDelta.y.roundToInt()) }
                .onGloballyPositioned { keyBounds.update(it, keyButtonDelta) }
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        if (keyboardVisible) Color.White.copy(alpha = 0.32f)
                        else Color.White.copy(alpha = 0.16f)
                    )
                    .pointerInput(Unit) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            keyButtonDelta = keyBounds.clamp(keyButtonDelta + drag, boundW, boundH)
                        }
                    }
                    .clickable { onKeyboardVisibleChange(!keyboardVisible) },
                contentAlignment = Alignment.Center
            ) {
                Text(if (keyboardVisible) "⌨×" else "⌨", color = Color.White, fontSize = 26.sp)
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    KbKey(
                        label = "Esc",
                        modifier = Modifier.width(54.dp),
                        height = compactHeight, alpha = keyAlpha, accent = accent,
                        compact = true,
                        onClick = { tap(input, GameKeys.Escape) }
                    )
                    KbKey(
                        label = "Copy",
                        modifier = Modifier.width(54.dp),
                        height = compactHeight, alpha = keyAlpha, accent = accent,
                        compact = true,
                        onClick = { input.copy() }
                    )
                    KbKey(
                        label = "Paste",
                        modifier = Modifier.width(54.dp),
                        height = compactHeight, alpha = keyAlpha, accent = accent,
                        compact = true,
                        onClick = {
                            val text = clipboard.getText()?.text
                            if (!text.isNullOrEmpty()) input.paste(text)
                        }
                    )
                    KbKey(
                        label = "⚙",
                        modifier = Modifier.width(40.dp),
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
                fontSize = if (compact) 12.sp else 16.sp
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