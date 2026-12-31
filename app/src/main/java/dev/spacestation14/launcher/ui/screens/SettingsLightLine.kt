package dev.spacestation14.launcher.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.sin
import kotlin.random.Random

private class LightBurst(
    val origin: Float,
    val particles: List<LightParticle>,
) {
    val progress = Animatable(0f)
}

private data class LightParticle(
    val vx: Float,
    val vy: Float,
    val size: Float,
    val delay: Float,
    val lifetime: Float,
    val sway: Float,
    val phase: Float,
    val color: Color,
    val trail: Boolean,
)

private val LIGHT_COLORS = listOf(
    Color.White,
    Color(0xFFFFFBEB),
    Color(0xFFFEF08A),
    Color(0xFFFACC15),
    Color(0xFFF59E0B),
    Color(0xFFFFE4A3),
)

/**
 * A small glowing light line at the bottom of Settings. At rest it breathes and has a soft
 * highlight drifting along it; tapping sends an energy surge out from the tap point with a
 * flash, an expanding ripple and a shower of cool sparks.
 */
@Composable
internal fun SettingsLightLine() {
    val pulse = remember { Animatable(1f) }
    val bursts = remember { mutableStateListOf<LightBurst>() }
    val scope = rememberCoroutineScope()
    var tapSeed by remember { mutableIntStateOf(0) }

    val idle = rememberInfiniteTransition(label = "lightline_idle")
    val breath by idle.animateFloat(
        initialValue = 0.72f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "lightline_breath"
    )
    val shimmer by idle.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(3200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "lightline_shimmer"
    )
    val idleTime by idle.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(6000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "lightline_idle_time"
    )

    fun triggerBurst(origin: Float) {
        tapSeed++
        val rnd = Random(tapSeed * 9173 + 17)
        val newParticles = List(34) {
            val alongLine = rnd.nextFloat() < 0.34f
            val mx = rnd.nextFloat() * 2f - 1f
            val angle = rnd.nextFloat() * 6.2832f
            val distance = 34f + rnd.nextFloat() * 120f
            LightParticle(
                vx = if (alongLine) mx * (90f + rnd.nextFloat() * 95f) else sin(angle) * distance,
                vy = if (alongLine) (rnd.nextFloat() - 0.45f) * 26f else -(distance * 0.45f + rnd.nextFloat() * 46f),
                size = 1.3f + rnd.nextFloat() * 2.9f,
                delay = rnd.nextFloat() * 0.12f,
                lifetime = 0.55f + rnd.nextFloat() * 0.45f,
                sway = 3f + rnd.nextFloat() * 10f,
                phase = rnd.nextFloat() * 6.2832f,
                color = LIGHT_COLORS[rnd.nextInt(LIGHT_COLORS.size)],
                trail = alongLine || rnd.nextFloat() < 0.38f
            )
        }
        val burst = LightBurst(origin.coerceIn(0f, 1f), newParticles)
        bursts += burst
        scope.launch {
            launch {
                pulse.stop()
                pulse.snapTo(1f)
                pulse.animateTo(1f, keyframes {
                    durationMillis = 860
                    1.22f at 70 using FastOutSlowInEasing
                    0.91f at 210 using FastOutSlowInEasing
                    1.11f at 370 using FastOutSlowInEasing
                    0.96f at 540 using FastOutSlowInEasing
                    1.04f at 690 using FastOutSlowInEasing
                    1f at 860
                })
            }
            launch {
                burst.progress.animateTo(1f, tween(durationMillis = 1150, easing = LinearEasing))
                bursts.remove(burst)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(168.dp)
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    triggerBurst(pos.x / size.width.coerceAtLeast(1))
                }
            },
        contentAlignment = Alignment.BottomCenter
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height - 26.dp.toPx()
            val baseHalf = minOf(size.width * 0.32f, 128.dp.toPx())
            val pulseScale = pulse.value
            val half = baseHalf * pulseScale
            val x0 = cx - half
            val x1 = cx + half
            val widthBoost = 1f + (pulseScale - 1f) * 1.8f
            val glow = (0.72f + 0.28f * breath) * widthBoost

            // Idle rising sparkles around the line.
            repeat(8) { i ->
                val seed = i * 1.618f + 0.37f
                val t = (idleTime + seed) % 1f
                val px = x0 + (x1 - x0) * ((seed * 0.73f + 0.11f) % 1f)
                val py = cy - 4.dp.toPx() - t * 34.dp.toPx()
                val twinkle = (0.5f + 0.5f * sin(t * 6.2832f + i * 1.7f)).coerceIn(0f, 1f)
                val alpha = (1f - t) * twinkle * 0.55f
                if (alpha > 0.01f) {
                    val r = (1.1f + (i % 3) * 0.45f).dp.toPx()
                    drawCircle(Color(0xFFFDE047).copy(alpha = alpha * 0.28f), radius = r * 2.6f, center = Offset(px, py))
                    drawCircle(Color.White.copy(alpha = alpha), radius = r, center = Offset(px, py))
                }
            }

            // Wide ambient glow.
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color(0x00B45309),
                        Color(0x55FACC15),
                        Color(0xAAFFF7CC),
                        Color(0x55FACC15),
                        Color(0x00B45309)
                    ),
                    startX = x0,
                    endX = x1
                ),
                start = Offset(x0, cy),
                end = Offset(x1, cy),
                strokeWidth = 17.dp.toPx() * glow,
                cap = StrokeCap.Round
            )
            // Inner cyan halo.
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color(0x00CA8A04),
                        Color(0xAAFACC15),
                        Color(0xFFFFFBEB),
                        Color(0xAAFACC15),
                        Color(0x00CA8A04)
                    ),
                    startX = x0,
                    endX = x1
                ),
                start = Offset(x0, cy),
                end = Offset(x1, cy),
                strokeWidth = 6.5.dp.toPx() * widthBoost,
                cap = StrokeCap.Round
            )
            // White-hot core.
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color(0x00FDE047),
                        Color(0xFFFEF08A),
                        Color.White,
                        Color(0xFFFEF08A),
                        Color(0x00FDE047)
                    ),
                    startX = x0,
                    endX = x1
                ),
                start = Offset(x0, cy),
                end = Offset(x1, cy),
                strokeWidth = 2.1.dp.toPx() * widthBoost.coerceAtLeast(0.7f),
                cap = StrokeCap.Round
            )

            // A soft highlight that drifts along the line at rest.
            val shimmerX = x0 + (x1 - x0) * shimmer
            val shimmerRadius = 22.dp.toPx()
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.42f * glow),
                        Color(0xFFFDE047).copy(alpha = 0.24f * glow),
                        Color.Transparent
                    ),
                    center = Offset(shimmerX, cy),
                    radius = shimmerRadius
                ),
                radius = shimmerRadius,
                center = Offset(shimmerX, cy)
            )
            drawLine(
                color = Color.White.copy(alpha = 0.85f),
                start = Offset(shimmerX - 11.dp.toPx(), cy),
                end = Offset(shimmerX + 11.dp.toPx(), cy),
                strokeWidth = 2.4.dp.toPx(),
                cap = StrokeCap.Round
            )

            // Tap bursts: energy surge runs along the line, then sparks and shockwaves fade out.
            for (burst in bursts) {
                val progress = burst.progress.value
                if (progress >= 1f) continue
                val ox = x0 + (x1 - x0) * burst.origin
                val surgeT = (progress / 0.32f).coerceIn(0f, 1f)
                val surgeEase = 1f - (1f - surgeT) * (1f - surgeT) * (1f - surgeT)
                val surgeFade = if (progress < 0.34f) 1f else ((1f - progress) / 0.66f).coerceIn(0f, 1f)
                if (surgeFade > 0.01f) {
                    val left = ox + (x0 - ox) * surgeEase
                    val right = ox + (x1 - ox) * surgeEase
                    drawLine(
                        color = Color(0xFFFACC15).copy(alpha = 0.22f * surgeFade),
                        start = Offset(left, cy),
                        end = Offset(right, cy),
                        strokeWidth = 13.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = Color.White.copy(alpha = 0.92f * surgeFade),
                        start = Offset(left, cy),
                        end = Offset(right, cy),
                        strokeWidth = 3.4.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }

                // Central flare at the tap point.
                val flash = if (progress < 0.14f) progress / 0.14f else ((1f - progress) / 0.86f) * ((1f - progress) / 0.86f)
                if (flash > 0.01f) {
                    val flareR = (14f + 32f * progress).dp.toPx()
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.9f * flash),
                                Color(0xFFFDE047).copy(alpha = 0.48f * flash),
                                Color.Transparent
                            ),
                            center = Offset(ox, cy),
                            radius = flareR
                        ),
                        radius = flareR,
                        center = Offset(ox, cy)
                    )
                }

                // Expanding light ripple.
                val rippleT = (progress / 0.58f).coerceIn(0f, 1f)
                if (rippleT < 1f) {
                    val rippleEase = 1f - (1f - rippleT) * (1f - rippleT)
                    val rx = (18f + 122f * rippleEase).dp.toPx()
                    val ry = (5f + 25f * rippleEase).dp.toPx()
                    val rippleAlpha = (1f - rippleT) * (1f - rippleT) * 0.7f
                    drawOval(
                        color = Color(0xFFFEF08A).copy(alpha = rippleAlpha),
                        topLeft = Offset(ox - rx, cy - ry),
                        size = Size(rx * 2f, ry * 2f),
                        style = Stroke(width = 1.8.dp.toPx() * (1f - rippleT * 0.5f))
                    )
                }

                for (p in burst.particles) {
                    val raw = ((progress - p.delay) / p.lifetime.coerceAtLeast(0.05f)).coerceIn(0f, 1f)
                    if (raw <= 0f || raw >= 1f) continue
                    val ease = 1f - (1f - raw) * (1f - raw) * (1f - raw)
                    val px = ox + p.vx.dp.toPx() * ease + sin(raw * 9f + p.phase) * p.sway.dp.toPx() * raw
                    val py = cy + p.vy.dp.toPx() * ease + 8.dp.toPx() * raw * raw
                    val alpha = when {
                        raw < 0.12f -> raw / 0.12f
                        raw > 0.58f -> ((1f - raw) / 0.42f).coerceIn(0f, 1f)
                        else -> 1f
                    }
                    val radius = p.size.dp.toPx() * (0.55f + 0.6f * (1f - raw * 0.6f))
                    val color = p.color.copy(alpha = alpha)
                    if (p.trail) {
                        val prev = (raw - 0.11f).coerceAtLeast(0f)
                        val prevEase = 1f - (1f - prev) * (1f - prev) * (1f - prev)
                        val tx = ox + p.vx.dp.toPx() * prevEase + sin(prev * 9f + p.phase) * p.sway.dp.toPx() * prev
                        val ty = cy + p.vy.dp.toPx() * prevEase + 8.dp.toPx() * prev * prev
                        drawLine(
                            color = color.copy(alpha = alpha * 0.55f),
                            start = Offset(tx, ty),
                            end = Offset(px, py),
                            strokeWidth = radius * 1.1f,
                            cap = StrokeCap.Round
                        )
                    }
                    drawCircle(color.copy(alpha = alpha * 0.22f), radius = radius * 2.5f, center = Offset(px, py))
                    drawCircle(color, radius = radius, center = Offset(px, py))
                }
            }

            // End caps: tiny bright points so the line reads like a contained light blade.
            listOf(x0, x1).forEach { ex ->
                val r = 3.2.dp.toPx() * (0.85f + 0.2f * glow)
                drawCircle(Color(0xFFFDE047).copy(alpha = 0.35f * glow), radius = r * 2.6f, center = Offset(ex, cy))
                drawCircle(Color.White.copy(alpha = 0.9f), radius = r, center = Offset(ex, cy))
            }
        }
    }
}
