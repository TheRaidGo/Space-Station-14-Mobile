package dev.spacestation14.launcher.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** A small gradient purple heart with a soft glow and a gentle heartbeat. */
@Composable
fun PurpleHeart(
    modifier: Modifier = Modifier,
    heartSize: Dp = 32.dp,
    animated: Boolean = true
) {
    val transition = rememberInfiniteTransition(label = "purple_heart")
    val beat by transition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "purple_heart_beat"
    )
    val scale = if (animated) beat else 1f
    val unitHeart = remember { purpleHeartPath() }

    Canvas(modifier.size(heartSize)) {
        val r = size.minDimension * 0.40f
        val s = r * scale

        // Soft outer glow.
        withTransform({
            translate(left = size.width / 2f, top = size.height / 2f)
            scale(scaleX = s * 1.55f, scaleY = s * 1.55f, pivot = Offset.Zero)
        }) {
            drawPath(unitHeart, color = Color(0xFFB980F5).copy(alpha = 0.14f))
        }

        // Main gradient heart + outline + glossy highlight.
        withTransform({
            translate(left = size.width / 2f, top = size.height / 2f)
            scale(scaleX = s, scaleY = s, pivot = Offset.Zero)
        }) {
            drawPath(
                path = unitHeart,
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFFD8B4FE), Color(0xFFA855F7), Color(0xFF7C3AED)),
                    start = Offset(-1.15f, -1.1f),
                    end = Offset(1.15f, 1.2f)
                )
            )
            drawPath(
                path = unitHeart,
                color = Color(0xFF5B21B6).copy(alpha = 0.55f),
                style = Stroke(width = 1.2.dp.toPx() / s.coerceAtLeast(1f))
            )
            drawOval(
                color = Color.White.copy(alpha = 0.32f),
                topLeft = Offset(-0.62f, -0.56f),
                size = Size(0.6f, 0.34f)
            )
        }
    }
}

/** Unit heart centred at the origin with half-width 1. */
private fun purpleHeartPath(): Path = Path().apply {
    moveTo(0f, 0.9f)
    cubicTo(-1.14f, 0.28f, -1.24f, -0.52f, -0.62f, -0.82f)
    cubicTo(-0.28f, -0.98f, 0f, -0.6f, 0f, -0.27f)
    cubicTo(0f, -0.6f, 0.28f, -0.98f, 0.62f, -0.82f)
    cubicTo(1.24f, -0.52f, 1.14f, 0.28f, 0f, 0.9f)
    close()
}
