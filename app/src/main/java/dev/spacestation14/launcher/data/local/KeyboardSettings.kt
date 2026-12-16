package dev.spacestation14.launcher.data.local

import kotlinx.serialization.Serializable

@Serializable
data class KeyboardSettings(
    /** Key width/height in percent of the default. */
    val keySize: Int = 100,
    /** Key background alpha in percent. */
    val keyAlpha: Int = 14,
    /** Keyboard panel background alpha in percent. */
    val bgAlpha: Int = 80,
    /** gold | blue | green | pink | mono */
    val palette: String = "gold",
    /** full | left | right */
    val oneHanded: String = "full",
    /** Comma-separated enabled layouts: en, ru */
    val languages: String = "en,ru",
    val defaultLanguage: String = "en",
    /** Show the microphone key and use Android speech recognition. */
    val voice: Boolean = false,
    /** Move the small overlay buttons above the keyboard while it is open. */
    val liftButtons: Boolean = true,
)

data class KeyboardPalette(
    val name: String,
    val accent: Long,
    val background: Long,
)

val KEYBOARD_PALETTES = listOf(
    KeyboardPalette("gold", 0xFFFFB74D, 0xFF101014),
    KeyboardPalette("blue", 0xFF64B5F6, 0xFF0E1626),
    KeyboardPalette("green", 0xFF81C784, 0xFF0E1A12),
    KeyboardPalette("pink", 0xFFF48FB1, 0xFF1A0E14),
    KeyboardPalette("mono", 0xFFFFFFFF, 0xFF101010),
)

fun KeyboardSettings.palette(): KeyboardPalette =
    KEYBOARD_PALETTES.firstOrNull { it.name == palette } ?: KEYBOARD_PALETTES.first()

fun KeyboardSettings.languageList(): List<String> =
    languages.split(',').map { it.trim() }.filter { it == "en" || it == "ru" }.distinct().ifEmpty { listOf("en") }
