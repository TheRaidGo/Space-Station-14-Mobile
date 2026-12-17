package dev.spacestation14.launcher.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.spacestation14.launcher.data.local.KEYBOARD_PALETTES
import dev.spacestation14.launcher.data.local.KeyboardSettings
import dev.spacestation14.launcher.data.local.languageList
import dev.spacestation14.launcher.data.local.palette
import dev.spacestation14.launcher.i18n.Key
import dev.spacestation14.launcher.i18n.LocalStrings

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun KeyboardSettingsPanel(
    settings: KeyboardSettings,
    onChange: (KeyboardSettings) -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = LocalStrings.current
    Column(modifier.fillMaxWidth()) {
        Text(s[Key.KB_TITLE], style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))

        // Live preview: the same little stage as the gesture guide, but it draws the keyboard so
        // every slider/chip immediately shows what the in-game layout will look like.
        KeyboardPreview(settings, Modifier.fillMaxWidth().height(165.dp))
        Spacer(Modifier.height(10.dp))

        LabeledSlider(s[Key.KB_SIZE], settings.keySize, 70f, 150f, 10) {
            onChange(settings.copy(keySize = it))
        }
        LabeledSlider(s[Key.KB_KEY_ALPHA], settings.keyAlpha, 5f, 50f, 1) {
            onChange(settings.copy(keyAlpha = it))
        }
        LabeledSlider(s[Key.KB_BG_ALPHA], settings.bgAlpha, 30f, 100f, 5) {
            onChange(settings.copy(bgAlpha = it))
        }

        Spacer(Modifier.height(4.dp))
        Text(s[Key.KB_PALETTE], style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            KEYBOARD_PALETTES.forEach { p ->
                FilterChip(
                    selected = settings.palette == p.name,
                    onClick = { onChange(settings.copy(palette = p.name)) },
                    label = { Text(p.name.replaceFirstChar { it.uppercase() }) }
                )
            }
        }

        Spacer(Modifier.height(4.dp))
        Text(s[Key.KB_ONE_HANDED], style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("full" to s[Key.KB_FULL], "left" to s[Key.KB_LEFT], "right" to s[Key.KB_RIGHT]).forEach { (v, label) ->
                FilterChip(
                    selected = settings.oneHanded == v,
                    onClick = { onChange(settings.copy(oneHanded = v)) },
                    label = { Text(label) }
                )
            }
        }

        Spacer(Modifier.height(4.dp))
        Text(s[Key.KB_LANGUAGES], style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("en" to "EN", "ru" to "RU").forEach { (lang, label) ->
                val enabled = lang in settings.languageList()
                FilterChip(
                    selected = enabled,
                    onClick = {
                        val current = settings.languageList().toMutableSet()
                        if (enabled) {
                            if (current.size > 1) current.remove(lang)
                        } else {
                            current.add(lang)
                        }
                        onChange(settings.copy(languages = current.joinToString(",")))
                    },
                    label = { Text(label) }
                )
            }
        }

        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(s[Key.KB_VOICE], fontWeight = FontWeight.Medium)
                Text(
                    s[Key.KB_VOICE_DESC],
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = settings.voice,
                onCheckedChange = { onChange(settings.copy(voice = it)) }
            )
        }

        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(s[Key.KB_LIFT_BUTTONS], fontWeight = FontWeight.Medium)
                Text(
                    s[Key.KB_LIFT_BUTTONS_DESC],
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = settings.liftButtons,
                onCheckedChange = { onChange(settings.copy(liftButtons = it)) }
            )
        }
    }
}

/**
 * Miniature of the in-game keyboard. Everything the settings can change is reflected here: key
 * size, key/panel opacity, palette, one-handed offset, available layouts and the voice key.
 */
@Composable
private fun KeyboardPreview(settings: KeyboardSettings, modifier: Modifier = Modifier) {
    val palette = settings.palette()
    val accent = Color(palette.accent)
    val panelColor = Color(palette.background).copy(alpha = settings.bgAlpha.coerceIn(0, 100) / 100f)
    val keyColor = Color.White.copy(alpha = settings.keyAlpha.coerceIn(2, 100) / 100f)
    val scale = (settings.keySize.coerceIn(60, 180) / 100f).coerceIn(0.6f, 1.8f)
    val languages = settings.languageList()

    Box(modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xFF12161C))) {
        Canvas(Modifier.fillMaxSize()) {
            val gap = size.width * 0.006f
            val inner = gap
            val keyH = (size.height * 0.115f * scale)
                .coerceIn(size.height * 0.055f, size.height * 0.15f)
            // Combined F1-F12/toolbar row + three letter rows + bottom row.
            val compactH = keyH * 0.75f
            val rowCount = 5
            val panelH = compactH + keyH * 4f + gap * (rowCount + 1)
            val panelW = when (settings.oneHanded) {
                "full" -> size.width - inner * 2
                else -> size.width * 0.68f
            }
            val left = when (settings.oneHanded) {
                "right" -> size.width - inner - panelW
                "left" -> inner
                else -> inner
            }
            val top = size.height - panelH - inner
            val contentW = panelW - inner * 2
            val corner = CornerRadius(3.dp.toPx())

            drawRoundRect(
                panelColor,
                topLeft = Offset(left, top),
                size = Size(panelW, panelH),
                cornerRadius = CornerRadius(10.dp.toPx())
            )

            var y = top + inner
            fun drawRow(
                weights: List<Float>,
                labels: List<String?> = emptyList(),
                accentKeys: Set<Int> = emptySet(),
                rowHeight: Float = keyH
            ) {
                val totalGap = gap * (weights.size - 1)
                val unit = ((contentW - totalGap) / weights.sum()).coerceAtLeast(0f)
                var x = left + inner
                weights.forEachIndexed { index, weight ->
                    val keyW = unit * weight
                    val fill = if (index in accentKeys) accent.copy(alpha = 0.35f) else keyColor
                    drawRoundRect(
                        fill,
                        topLeft = Offset(x, y),
                        size = Size(keyW, rowHeight),
                        cornerRadius = corner
                    )
                    labels.getOrNull(index)?.let { text ->
                        previewLabel(text, x + keyW / 2f, y + rowHeight / 2f, rowHeight * 0.42f)
                    }
                    x += keyW + gap
                }
                y += rowHeight + gap
            }

            // F1-F12 and toolbar keys share one row, matching the in-game keyboard.
            drawRow(
                List(12) { 1f } + listOf(1.15f, 1.25f, 1.3f, 0.95f),
                List(12) { "F${it + 1}" } + listOf("Esc", "Copy", "Paste", "⚙"),
                accentKeys = (0 until 12).toSet(),
                rowHeight = compactH
            )
            drawRow(List(10) { 1f })
            drawRow(List(9) { 1f })
            drawRow(
                listOf(1.4f) + List(7) { 1f } + listOf(1.4f),
                listOf("⇧", "", "", "", "", "", "", "", "⌫"),
                setOf(0)
            )

            // Gboard-style bottom row.
            val bottomWeights = mutableListOf(1.3f, 1f)
            val bottomLabels = mutableListOf<String?>("", ",")
            val bottomAccent = mutableSetOf<Int>()
            if (languages.size > 1) {
                bottomAccent.add(bottomWeights.size)
                bottomWeights.add(1f)
                bottomLabels.add(if (languages.first() == "ru") "RU" else "EN")
            }
            if (settings.voice) {
                bottomAccent.add(bottomWeights.size)
                bottomWeights.add(1f)
                bottomLabels.add("🎤")
            }
            bottomWeights.add(4f)
            bottomLabels.add("")
            bottomWeights.add(1f)
            bottomLabels.add(".")
            bottomWeights.add(1.4f)
            bottomLabels.add("⏎")
            drawRow(bottomWeights, bottomLabels, bottomAccent)
        }
    }
}

// Reused across frames: allocating a Paint per label caused jank in the gesture guide.
private val previewPaint = android.graphics.Paint().apply {
    textAlign = android.graphics.Paint.Align.CENTER
    isAntiAlias = true
    typeface = android.graphics.Typeface.DEFAULT_BOLD
    color = android.graphics.Color.WHITE
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.previewLabel(
    text: String,
    cx: Float,
    cy: Float,
    sizePx: Float
) {
    if (text.isEmpty() || sizePx < 4f) return
    previewPaint.textSize = sizePx
    previewPaint.color = android.graphics.Color.argb(220, 255, 255, 255)
    drawContext.canvas.nativeCanvas.drawText(text, cx, cy + sizePx * 0.35f, previewPaint)
}

@Composable
private fun LabeledSlider(
    label: String,
    value: Int,
    from: Float,
    to: Float,
    steps: Int,
    onChange: (Int) -> Unit,
) {
    Text("$label: $value", style = MaterialTheme.typography.bodySmall)
    Slider(
        value = value.toFloat().coerceIn(from, to),
        onValueChange = { onChange(it.toInt()) },
        valueRange = from..to,
        steps = steps,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
    )
}
