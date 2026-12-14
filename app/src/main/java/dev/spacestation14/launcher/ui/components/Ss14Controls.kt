package dev.spacestation14.launcher.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.spacestation14.launcher.ui.theme.Ss14Colors

class AngleShape(
    private val corner: Dp = 10.dp,
    private val openLeft: Boolean = false,
    private val openRight: Boolean = false
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val c = with(density) { corner.toPx() }.coerceAtMost(minOf(size.width, size.height) / 2f)
        val path = Path().apply {
            moveTo(0f, 0f)
            if (openRight) {
                lineTo(size.width, 0f)
            } else {
                lineTo(size.width - c, 0f)
                lineTo(size.width, c)
            }
            lineTo(size.width, size.height)
            if (openLeft) {
                lineTo(0f, size.height)
            } else {
                lineTo(c, size.height)
                lineTo(0f, size.height - c)
            }
            close()
        }
        return Outline.Generic(path)
    }
}

@Composable
fun Ss14Button(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    openLeft: Boolean = false,
    openRight: Boolean = false,
    big: Boolean = false,
    fontSize: Int = if (big) 20 else 15,
    horizontalPadding: Dp = 14.dp,
    content: (@Composable RowScope.() -> Unit)? = null
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val background = when {
        !enabled -> Ss14Colors.ControlMid.copy(alpha = 0.4f)
        pressed -> Ss14Colors.ControlHigh
        else -> Ss14Colors.ControlMid
    }
    val shape = remember(openLeft, openRight) { AngleShape(10.dp, openLeft, openRight) }

    Row(
        modifier = modifier
            .clip(shape)
            .background(background)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .padding(horizontal = horizontalPadding, vertical = if (big) 7.dp else 4.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (content != null) {
            content()
        } else {
            Text(
                text = text,
                color = if (enabled) Ss14Colors.Foreground else Ss14Colors.SubText,
                fontSize = fontSize.sp
            )
        }
    }
}

@Composable
fun Ss14ConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    title: String? = null,
    message: String? = null,
    confirmText: String? = null,
    dismissText: String? = null
) {
    val s = dev.spacestation14.launcher.i18n.LocalStrings.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title ?: s[dev.spacestation14.launcher.i18n.Key.CONFIRM_TITLE]) },
        text = { Text(message ?: s[dev.spacestation14.launcher.i18n.Key.CONFIRM_MESSAGE]) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmText ?: s[dev.spacestation14.launcher.i18n.Key.YES])
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(dismissText ?: s[dev.spacestation14.launcher.i18n.Key.CANCEL])
            }
        }
    )
}

data class Ss14Tab(val route: String, val label: String)

@Composable
fun Ss14MiniButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Box(
        modifier = modifier
            .clip(AngleShape(8.dp))
            .background(if (enabled) Ss14Colors.ControlMid else Ss14Colors.ControlMid.copy(alpha = 0.4f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, color = Ss14Colors.Foreground, fontSize = 13.sp)
    }
}

@Composable
fun Ss14GoldLine(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(2.dp).background(Ss14Colors.NanoGold))
}

@Composable
fun Ss14StripeBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(modifier.background(Ss14Colors.ListBackground)) {
        Canvas(Modifier.matchParentSize()) {
            val stripeWidth = 16.dp.toPx()
            var x = -size.height
            while (x < size.width) {
                drawLine(
                    color = Ss14Colors.Stripe,
                    start = Offset(x, 0f),
                    end = Offset(x + size.height, size.height),
                    strokeWidth = stripeWidth
                )
                x += stripeWidth * 2
            }
        }
        content()
    }
}

@Composable
fun Ss14TabBar(
    tabs: List<Ss14Tab>,
    isSelected: (String) -> Boolean,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxWidth().background(Ss14Colors.HeaderBackground)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ss14Colors.Separator))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEach { tab ->
                Ss14TabItem(
                    label = tab.label,
                    selected = isSelected(tab.route),
                    onClick = { onSelect(tab.route) }
                )
            }
        }
    }
}

@Composable
private fun Ss14TabItem(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val background = when {
        selected -> Ss14Colors.TabSelected
        pressed -> Ss14Colors.TabHovered
        else -> Color.Transparent
    }
    Box(
        modifier = modifier
            .background(background)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = Ss14Colors.Foreground,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1
        )
    }
}