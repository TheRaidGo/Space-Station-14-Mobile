package dev.spacestation14.launcher.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import dev.spacestation14.launcher.R

object Ss14Colors {
    val Background = Color(0xFF25252A)
    val Popup = Color(0xFF202025)
    val Foreground = Color(0xFFEEEEEE)
    val Muted = Color(0xFF666666)
    val ControlMid = Color(0xFF464966)
    val ControlHigh = Color(0xFF3E6C45)
    val NanoGold = Color(0xFFADA24B)
    val SubText = Color(0xFFAAAAAA)
    val ButtonHovered = Color(0xFF575B7F)
    val TabSelected = Color(0xCC3E6C45)
    val TabHovered = Color(0xCC575B7F)
    val ListSeparator = Color(0xAA575B7F)
    val ListBackground = Color(0xFF1E1E22)
    val Stripe = Color(0xFF262626)
    val HeaderBackground = Color(0xFF212126)
    val Separator = Color(0xFF2E2E35)
}

val Ss14FontFamily = FontFamily(
    Font(R.font.noto_sans_regular, FontWeight.Normal),
    Font(R.font.noto_sans_bold, FontWeight.Bold)
)

private val Ss14Dark = darkColorScheme(
    primary = Ss14Colors.ControlMid,
    onPrimary = Ss14Colors.Foreground,
    primaryContainer = Ss14Colors.ControlHigh,
    onPrimaryContainer = Ss14Colors.Foreground,
    secondary = Ss14Colors.NanoGold,
    onSecondary = Ss14Colors.ListBackground,
    secondaryContainer = Color(0xFF3A3320),
    onSecondaryContainer = Color(0xFFE8DDA0),
    tertiary = Ss14Colors.ButtonHovered,
    onTertiary = Ss14Colors.Foreground,
    background = Ss14Colors.Background,
    onBackground = Ss14Colors.Foreground,
    surface = Ss14Colors.Popup,
    onSurface = Ss14Colors.Foreground,
    surfaceVariant = Color(0xFF2A2A30),
    onSurfaceVariant = Ss14Colors.SubText,
    outline = Color(0xFF3A3A42),
    outlineVariant = Ss14Colors.Separator,
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF3A0000)
)

private val Ss14Typography = Typography().withFontFamily(Ss14FontFamily)

private fun Typography.withFontFamily(font: FontFamily): Typography = Typography(
    displayLarge = displayLarge.copy(fontFamily = font),
    displayMedium = displayMedium.copy(fontFamily = font),
    displaySmall = displaySmall.copy(fontFamily = font),
    headlineLarge = headlineLarge.copy(fontFamily = font),
    headlineMedium = headlineMedium.copy(fontFamily = font),
    headlineSmall = headlineSmall.copy(fontFamily = font),
    titleLarge = titleLarge.copy(fontFamily = font),
    titleMedium = titleMedium.copy(fontFamily = font),
    titleSmall = titleSmall.copy(fontFamily = font),
    bodyLarge = bodyLarge.copy(fontFamily = font),
    bodyMedium = bodyMedium.copy(fontFamily = font),
    bodySmall = bodySmall.copy(fontFamily = font),
    labelLarge = labelLarge.copy(fontFamily = font),
    labelMedium = labelMedium.copy(fontFamily = font),
    labelSmall = labelSmall.copy(fontFamily = font)
)

@Composable
fun SS14Theme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = Ss14Dark,
        typography = Ss14Typography,
        content = content
    )
}