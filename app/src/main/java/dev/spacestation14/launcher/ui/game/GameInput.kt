package dev.spacestation14.launcher.ui.game

data class GameKey(val key: String, val code: String)

object GameKeys {
    val W = GameKey("w", "KeyW")
    val A = GameKey("a", "KeyA")
    val S = GameKey("s", "KeyS")
    val D = GameKey("d", "KeyD")
    val E = GameKey("e", "KeyE")
    val R = GameKey("r", "KeyR")
    val Q = GameKey("q", "KeyQ")
    val F = GameKey("f", "KeyF")
    /** Latin X — SS14's "swap hands" bind. */
    val X = GameKey("x", "KeyX")
    val Space = GameKey(" ", "Space")
    val Shift = GameKey("Shift", "ShiftLeft")
    val Tab = GameKey("Tab", "Tab")
    val Escape = GameKey("Escape", "Escape")
    val Backspace = GameKey("Backspace", "Backspace")
    val Enter = GameKey("Enter", "Enter")
}

/**
 * Sink for input produced by the touch overlay. The Wayland implementation is
 * [WlInputTarget]; clipboard actions are optional for other surfaces.
 */
interface GameInputTarget {
    fun key(key: GameKey, down: Boolean)
    fun mouseButton(button: Int, down: Boolean)
    fun look(deltaX: Float, deltaY: Float)
    fun typeChar(ch: Char)

    fun copy() = Unit
    fun paste(text: String) = Unit
}