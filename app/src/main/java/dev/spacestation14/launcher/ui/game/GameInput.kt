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
    /** Physical grave/tilde key (the ё key on a Russian keyboard); toggles the SS14 console. */
    val Grave = GameKey("grave", "Backquote")
    /** Latin X — SS14's "swap hands" bind. */
    val X = GameKey("x", "KeyX")
    val F1 = GameKey("f1", "F1")
    val F2 = GameKey("f2", "F2")
    val F3 = GameKey("f3", "F3")
    val F4 = GameKey("f4", "F4")
    val F5 = GameKey("f5", "F5")
    val F6 = GameKey("f6", "F6")
    val F7 = GameKey("f7", "F7")
    val F8 = GameKey("f8", "F8")
    val F9 = GameKey("f9", "F9")
    val F10 = GameKey("f10", "F10")
    val F11 = GameKey("f11", "F11")
    val F12 = GameKey("f12", "F12")
    val functionKeys = listOf(F1, F2, F3, F4, F5, F6, F7, F8, F9, F10, F11, F12)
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
    /** Move the guest cursor to a fraction (0..1) of the game surface. Returns false if unavailable. */
    fun movePointer(x: Float, y: Float): Boolean = false

    fun copy() = Unit
    fun paste(text: String) = Unit
}