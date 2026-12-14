package dev.spacestation14.launcher.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.spacestation14.launcher.data.local.KEYBOARD_PALETTES
import dev.spacestation14.launcher.data.local.KeyboardSettings
import dev.spacestation14.launcher.data.local.languageList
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
    }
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
