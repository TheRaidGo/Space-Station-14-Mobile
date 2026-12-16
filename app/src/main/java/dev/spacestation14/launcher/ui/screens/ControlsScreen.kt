package dev.spacestation14.launcher.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.spacestation14.launcher.data.local.KeyboardSettings
import dev.spacestation14.launcher.di.AppContainer
import dev.spacestation14.launcher.i18n.Key
import dev.spacestation14.launcher.i18n.LocalStrings
import dev.spacestation14.launcher.ui.components.KeyboardSettingsPanel
import dev.spacestation14.launcher.ui.components.ScreenHeader
import dev.spacestation14.launcher.ui.components.SectionTitle
import dev.spacestation14.launcher.ui.factoryOf
import dev.spacestation14.launcher.ui.theme.Ss14Colors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Everything that has to do with playing: an animated guide to every gesture, touch and keyboard
 * switches, right-click emulation and the keyboard layout panel.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ControlsScreen(container: AppContainer) {
    val viewModel: SettingsViewModel = viewModel(factory = factoryOf { SettingsViewModel(container) })
    val s = LocalStrings.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val keyboard by container.settingsStore.keyboardSettings
        .collectAsStateWithLifecycle(initialValue = KeyboardSettings())

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(title = s[Key.CONTROLS_TITLE], subtitle = s[Key.CONTROLS_SUBTITLE])

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)
        ) {
            item {
                SectionTitle(s[Key.GESTURES_TITLE])
                Text(
                    s[Key.GESTURES_DESC],
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
            }

            val rmb = s[Key.RMB_BUTTON]
            val lmb = s[Key.LMB_BUTTON]
            val rmbByButton = state.settings.rmbMode == "button"
            // Each card is a separate item, so an animation stops as soon as it scrolls off screen.
            item {
                GestureCard(s[Key.GESTURE_TAP_TITLE], s[Key.GESTURE_TAP_DESC], GestureDemo.TAP, rmb, lmb)
            }
            // Only the right-click mode that is actually switched on gets a demo card.
            item {
                if (rmbByButton) {
                    GestureCard(
                        s[Key.GESTURE_RMB_BUTTON_TITLE],
                        s[Key.GESTURE_RMB_BUTTON_DESC],
                        GestureDemo.RMB_BUTTON,
                        rmb,
                        lmb
                    )
                } else {
                    GestureCard(
                        s[Key.GESTURE_DOUBLE_TITLE],
                        s[Key.GESTURE_DOUBLE_DESC],
                        GestureDemo.DOUBLE_TAP,
                        rmb,
                        lmb
                    )
                }
            }
            item {
                GestureCard(
                    s[Key.GESTURE_HOLD_TITLE],
                    if (rmbByButton) s[Key.GESTURE_HOLD_BUTTON_DESC] else s[Key.GESTURE_HOLD_DESC],
                    if (rmbByButton) GestureDemo.HOLD_DRAG_BUTTON else GestureDemo.HOLD_DRAG,
                    rmb,
                    lmb
                )
            }
            item {
                GestureCard(s[Key.GESTURE_DRAG_LMB_TITLE], s[Key.GESTURE_DRAG_LMB_DESC], GestureDemo.DRAG_LMB, rmb, lmb)
            }
            item {
                GestureCard(s[Key.GESTURE_SCROLL_TITLE], s[Key.GESTURE_SCROLL_DESC], GestureDemo.SCROLL, rmb, lmb)
            }
            item {
                GestureCard(s[Key.GESTURE_JOY_TITLE], s[Key.GESTURE_JOY_DESC], GestureDemo.JOYSTICK, rmb, lmb)
            }
            item {
                GestureCard(s[Key.GESTURE_KB_TITLE], s[Key.GESTURE_KB_DESC], GestureDemo.KEYBOARD, rmb, lmb)
            }

            item {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                SectionTitle(s[Key.RMB_TITLE])
                Text(
                    s[Key.RMB_DESC],
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = state.settings.rmbMode != "button",
                        onClick = { viewModel.setRmbMode("double_tap") },
                        label = { Text(s[Key.RMB_MODE_DOUBLE]) }
                    )
                    FilterChip(
                        selected = state.settings.rmbMode == "button",
                        onClick = { viewModel.setRmbMode("button") },
                        label = { Text(s[Key.RMB_MODE_BUTTON]) }
                    )
                }
            }

            if (!rmbByButton) {
                item {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        s[Key.RMB_INTERVAL],
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        s[Key.RMB_INTERVAL_DESC],
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                item {
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(300, 400, 500, 600, 700).forEach { ms ->
                            FilterChip(
                                selected = state.settings.rmbIntervalMs == ms,
                                onClick = { viewModel.setRmbInterval(ms) },
                                label = { Text(String.format("%.1f s", ms / 1000f)) }
                            )
                        }
                    }
                }
            }

            item {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                SectionTitle(s[Key.SETTINGS_TOUCH_TITLE])
                ToggleRow(
                    title = s[Key.SETTINGS_TOUCH_TITLE],
                    subtitle = s[Key.SETTINGS_TOUCH_DESC],
                    checked = state.settings.controlsEnabled,
                    onChange = { viewModel.setControlsEnabled(it) }
                )
                Spacer(Modifier.height(8.dp))
                ToggleRow(
                    title = s[Key.SETTINGS_RUSSIAN_KEYBOARD],
                    subtitle = s[Key.SETTINGS_RUSSIAN_KEYBOARD_DESC],
                    checked = state.settings.russianKeyboard,
                    onChange = { viewModel.setRussianKeyboard(it) }
                )
                Spacer(Modifier.height(8.dp))
                ToggleRow(
                    title = s[Key.SCROLL_EMULATION_TITLE],
                    subtitle = s[Key.SCROLL_EMULATION_DESC],
                    checked = state.settings.scrollEmulation,
                    onChange = { viewModel.setScrollEmulation(it) }
                )
                Spacer(Modifier.height(8.dp))
                ToggleRow(
                    title = s[Key.SETTINGS_HAND_BUTTON],
                    subtitle = s[Key.SETTINGS_HAND_BUTTON_DESC],
                    checked = state.settings.handButton,
                    onChange = { viewModel.setHandButton(it) }
                )
            }

            item {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                KeyboardSettingsPanel(
                    settings = keyboard,
                    onChange = { viewModel.setKeyboardSettings(it) }
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

private enum class GestureDemo {
    TAP, DOUBLE_TAP, HOLD_DRAG, HOLD_DRAG_BUTTON, DRAG_LMB, SCROLL, JOYSTICK, KEYBOARD, RMB_BUTTON
}

@Composable
private fun GestureCard(
    title: String,
    description: String,
    demo: GestureDemo,
    rmbLabel: String,
    lmbLabel: String
) {
    Card(
        modifier = Modifier.padding(vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(12.dp)) {
            GestureStage(demo, rmbLabel, lmbLabel, Modifier.fillMaxWidth().height(150.dp))
            Spacer(Modifier.height(8.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(2.dp))
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun GestureStage(
    demo: GestureDemo,
    rmbLabel: String,
    lmbLabel: String,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "gesture")
    val t by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2800, easing = LinearEasing), RepeatMode.Restart),
        label = "t"
    )
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xFF12161C))) {
        Canvas(Modifier.fillMaxSize()) {
            when (demo) {
                GestureDemo.TAP -> drawTap(t)
                GestureDemo.DOUBLE_TAP -> drawDoubleTap(t, rmbLabel)
                GestureDemo.HOLD_DRAG -> drawHoldDrag(t, rmbLabel)
                GestureDemo.HOLD_DRAG_BUTTON -> drawDragOneFinger(t, rmbLabel, armedButton = true)
                GestureDemo.DRAG_LMB -> drawDragOneFinger(t, lmbLabel, armedButton = false)
                GestureDemo.SCROLL -> drawScroll(t)
                GestureDemo.JOYSTICK -> drawJoystick(t)
                GestureDemo.KEYBOARD -> drawKeyboard(t)
                GestureDemo.RMB_BUTTON -> drawRmbButton(t, rmbLabel)
            }
        }
    }
}

private val accent: Color get() = Ss14Colors.NanoGold

private fun DrawScope.window(t: Float, from: Float, to: Float): Float =
    ((t - from) / (to - from)).coerceIn(0f, 1f)

private fun DrawScope.wave(t: Float, from: Float, to: Float): Float = sin(window(t, from, to) * PI).toFloat()

private fun DrawScope.finger(center: Offset, alpha: Float = 1f, radius: Float = 16.dp.toPx()) {
    if (alpha <= 0f) return
    drawCircle(Color.White.copy(alpha = 0.18f * alpha), radius * 1.6f, center)
    drawCircle(Color.White.copy(alpha = 0.22f * alpha), radius, center)
    drawCircle(Color.White.copy(alpha = 0.85f * alpha), radius, center, style = Stroke(2.dp.toPx()))
    drawCircle(accent.copy(alpha = 0.9f * alpha), radius * 0.3f, center)
}

private fun DrawScope.ring(center: Offset, progress: Float, radius: Float = 70.dp.toPx(), color: Color = accent) {
    if (progress <= 0f || progress >= 1f) return
    val r = 18.dp.toPx() + (radius - 18.dp.toPx()) * progress
    drawCircle(
        color.copy(alpha = 0.55f * (1f - progress)),
        r,
        center,
        style = Stroke(2.dp.toPx())
    )
}

// Canvas text draws up to a few times per frame. Reuse one Paint instead of allocating one each
// frame (that churn caused visible jank while scrolling the gesture guide).
private val labelPaint = android.graphics.Paint().apply {
    textAlign = android.graphics.Paint.Align.CENTER
    isAntiAlias = true
    typeface = android.graphics.Typeface.DEFAULT_BOLD
}

private fun DrawScope.label(
    text: String,
    cx: Float,
    cy: Float,
    sizePx: Float = 13.dp.toPx(),
    color: Color = Color.White
) {
    labelPaint.color = color.toArgb()
    labelPaint.textSize = sizePx
    drawContext.canvas.nativeCanvas.drawText(text, cx, cy + sizePx * 0.35f, labelPaint)
}

private fun DrawScope.drawTap(t: Float) {
    val c = Offset(size.width / 2f, size.height / 2f)
    val alpha = when {
        t < 0.1f || t > 0.7f -> 0f
        else -> 1f
    }
    ring(c, window(t, 0.1f, 0.7f))
    finger(c, alpha)
    // A small pulse shows the click registering.
    val p = wave(t, 0.2f, 0.45f)
    if (p > 0f) drawCircle(accent.copy(alpha = 0.35f * p), 30.dp.toPx() * p + 10.dp.toPx(), c)
}

private fun DrawScope.drawDoubleTap(t: Float, rmbLabel: String) {
    val c = Offset(size.width / 2f, size.height / 2f - 6.dp.toPx())
    val alpha = when {
        t < 0.08f || t > 0.75f -> 0f
        (t in 0.28f..0.38f) -> 0.25f
        else -> 1f
    }
    ring(c, window(t, 0.1f, 0.4f))
    ring(c, window(t, 0.42f, 0.78f))
    finger(c, alpha)
    label(rmbLabel, c.x, c.y + 60.dp.toPx(), 11.dp.toPx(), accent)
}

private fun DrawScope.drawHoldDrag(t: Float, rmbLabel: String) {
    val k = window(t, 0.1f, 0.9f)
    val c = Offset(size.width / 2f, size.height / 2f)
    val dx = (-55.dp.toPx()) + (110.dp.toPx() * k)
    val a = Offset(c.x - 34.dp.toPx() + dx, c.y - 16.dp.toPx() + dx * 0.25f)
    val b = Offset(c.x + 34.dp.toPx() + dx, c.y + 16.dp.toPx() + dx * 0.25f)
    val alpha = when {
        t < 0.08f || t > 0.95f -> 0f
        else -> 1f
    }
    ring(a, window(t, 0.08f, 0.3f), 40.dp.toPx())
    finger(a, alpha)
    finger(b, alpha)
    label(rmbLabel, c.x, c.y + 62.dp.toPx(), 11.dp.toPx(), accent)
}

/**
 * One finger held down: an item is picked up and dragged across the screen. With
 * [armedButton] the RMB button is latched, which is how a right-button drag works in button mode.
 */
private fun DrawScope.drawDragOneFinger(t: Float, buttonLabel: String, armedButton: Boolean) {
    val c = Offset(size.width / 2f, size.height / 2f)
    val from = Offset(c.x - 76.dp.toPx(), c.y + 30.dp.toPx())
    val to = Offset(c.x + 54.dp.toPx(), c.y - 14.dp.toPx())
    // Press, hold, drag, release.
    val k = window(t, 0.2f, 0.86f)
    val eased = k * k * (3f - 2f * k)
    val fingerPos = Offset(from.x + (to.x - from.x) * eased, from.y + (to.y - from.y) * eased)
    val alpha = when {
        t < 0.08f || t > 0.94f -> 0f
        else -> 1f
    }
    val box = 32.dp.toPx()
    val half = box / 2f
    // Trail of the dragged item.
    if (k > 0.02f) {
        drawLine(
            accent.copy(alpha = 0.35f * alpha),
            from,
            fingerPos,
            strokeWidth = 2.dp.toPx()
        )
    }
    // The item that is being pulled.
    drawRoundRect(
        accent.copy(alpha = 0.22f * alpha),
        topLeft = Offset(fingerPos.x - half, fingerPos.y - half),
        size = Size(box, box),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(6.dp.toPx())
    )
    drawRoundRect(
        accent.copy(alpha = 0.85f * alpha),
        topLeft = Offset(fingerPos.x - half, fingerPos.y - half),
        size = Size(box, box),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()),
        style = Stroke(2.dp.toPx())
    )
    ring(from, window(t, 0.08f, 0.3f), 38.dp.toPx())
    finger(fingerPos, alpha)
    label(buttonLabel, c.x, c.y + 70.dp.toPx(), 11.dp.toPx(), accent)
    if (armedButton) {
        // The RMB button stays lit while the drag happens.
        val b = Offset(size.width - 36.dp.toPx(), 34.dp.toPx())
        val r = 19.dp.toPx()
        drawCircle(accent.copy(alpha = 0.85f), r, b)
        drawCircle(Color.White.copy(alpha = 0.75f), r, b, style = Stroke(1.5.dp.toPx()))
        label(buttonLabel, b.x, b.y, 10.dp.toPx(), Color(0xFF161616))
    }
}

private fun DrawScope.drawScroll(t: Float) {
    val c = Offset(size.width / 2f, size.height / 2f)
    val anchor = Offset(c.x - 62.dp.toPx(), c.y)
    val offsetY = sin(t * 2f * PI).toFloat() * 42.dp.toPx()
    val mover = Offset(c.x + 62.dp.toPx(), c.y + offsetY)
    val alpha = when {
        t < 0.06f || t > 0.98f -> 0f
        else -> 1f
    }
    ring(anchor, window(t, 0.06f, 0.5f), 32.dp.toPx())
    finger(anchor, alpha * 0.9f)
    finger(mover, alpha)
    val up = (1f - (offsetY / (42.dp.toPx())).coerceIn(-1f, 1f)) / 2f
    label("↑", c.x + 108.dp.toPx(), c.y - 30.dp.toPx(), 14.dp.toPx(), accent.copy(alpha = 0.3f + 0.6f * up))
    label("↓", c.x + 108.dp.toPx(), c.y + 34.dp.toPx(), 14.dp.toPx(), accent.copy(alpha = 0.9f - 0.6f * up))
}

private fun DrawScope.drawJoystick(t: Float) {
    val base = Offset(size.width / 2f - 52.dp.toPx(), size.height / 2f + 4.dp.toPx())
    val r = 52.dp.toPx()
    drawCircle(Color.White.copy(alpha = 0.08f), r, base)
    drawCircle(Color.White.copy(alpha = 0.28f), r, base, style = Stroke(2.dp.toPx()))
    val angle = t * 2f * PI.toFloat()
    val knob = base + Offset(cos(angle), sin(angle)) * (r * 0.55f)
    drawCircle(accent.copy(alpha = 0.25f), r * 0.36f, knob)
    drawCircle(accent.copy(alpha = 0.9f), r * 0.36f, knob, style = Stroke(2.dp.toPx()))
    label("W", base.x, base.y - r - 10.dp.toPx(), 10.dp.toPx(), Color.White.copy(alpha = 0.55f))
    label("S", base.x, base.y + r + 16.dp.toPx(), 10.dp.toPx(), Color.White.copy(alpha = 0.55f))
    label("A", base.x - r - 12.dp.toPx(), base.y, 10.dp.toPx(), Color.White.copy(alpha = 0.55f))
    label("D", base.x + r + 12.dp.toPx(), base.y, 10.dp.toPx(), Color.White.copy(alpha = 0.55f))
}

private fun DrawScope.drawKeyboard(t: Float) {
    val button = Offset(size.width / 2f + 62.dp.toPx(), size.height / 2f - 18.dp.toPx())
    val r = 26.dp.toPx()
    val press = wave(t, 0.35f, 0.7f)
    drawCircle(Color.White.copy(alpha = 0.14f + 0.2f * press), r, button)
    drawCircle(
        accent.copy(alpha = 0.4f + 0.5f * press),
        r,
        button,
        style = Stroke(2.dp.toPx())
    )
    label("⌨", button.x, button.y, 18.dp.toPx())
    val a = when {
        t < 0.3f || t > 0.8f -> 0f
        else -> 1f
    }
    finger(button, a, 14.dp.toPx())
    val up = window(t, 0.6f, 0.9f)
    if (up > 0f) {
        val h = 54.dp.toPx() * up
        drawRoundRect(
            Color.White.copy(alpha = 0.10f),
            topLeft = Offset(18.dp.toPx(), size.height - h),
            size = Size(size.width - 36.dp.toPx(), h),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(10.dp.toPx())
        )
        var x = 26.dp.toPx()
        val keyW = (size.width - 52.dp.toPx()) / 10f
        repeat(10) {
            drawRoundRect(
                Color.White.copy(alpha = 0.22f),
                topLeft = Offset(x, size.height - h + 8.dp.toPx()),
                size = Size(keyW * 0.7f, (h - 16.dp.toPx()).coerceAtLeast(1f)),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx())
            )
            x += keyW
        }
    }
}

private fun DrawScope.drawRmbButton(t: Float, rmbLabel: String) {
    val c = Offset(size.width / 2f, size.height / 2f)
    val button = Offset(c.x + 74.dp.toPx(), c.y - 34.dp.toPx())
    val r = 24.dp.toPx()
    val armed = t > 0.28f
    val pressButton = wave(t, 0.16f, 0.32f)
    drawCircle(
        if (armed) accent.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.14f + 0.2f * pressButton),
        r,
        button
    )
    drawCircle(Color.White.copy(alpha = 0.7f), r, button, style = Stroke(1.5.dp.toPx()))
    label(
        rmbLabel,
        button.x,
        button.y,
        10.dp.toPx(),
        if (armed) Color(0xFF161616) else Color.White
    )
    val aButton = when {
        t < 0.1f || t > 0.34f -> 0f
        else -> 1f
    }
    finger(button, aButton, 13.dp.toPx())

    val field = Offset(c.x - 46.dp.toPx(), c.y + 26.dp.toPx())
    val aField = when {
        t < 0.48f || t > 0.9f -> 0f
        else -> 1f
    }
    if (armed) ring(field, window(t, 0.5f, 0.85f), 46.dp.toPx())
    finger(field, aField, 14.dp.toPx())
    if (armed) {
        val chip = Path().apply {
            moveTo(field.x - 26.dp.toPx(), field.y - 44.dp.toPx())
            lineTo(field.x + 26.dp.toPx(), field.y - 44.dp.toPx())
            lineTo(field.x, field.y - 24.dp.toPx())
            close()
        }
        drawPath(chip, accent.copy(alpha = 0.5f))
    }
}


