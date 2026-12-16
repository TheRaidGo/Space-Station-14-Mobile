package dev.spacestation14.launcher.ui.game

import dev.spacestation14.launcher.wl.BTN_LEFT
import dev.spacestation14.launcher.wl.BTN_RIGHT
import dev.spacestation14.launcher.wl.WlServer

/** Forwards touch-overlay input to the guest through the Wayland seat. */
class WlInputTarget(private val wl: WlServer) : GameInputTarget {
    override fun key(key: GameKey, down: Boolean) {
        wl.server.input.key(evdev(key), down)
    }

    override fun mouseButton(button: Int, down: Boolean) {
        wl.server.input.pointerButton(if (button == 2) BTN_RIGHT else BTN_LEFT, down)
    }

    override fun look(deltaX: Float, deltaY: Float) = Unit

    override fun typeChar(ch: Char) {
        wl.server.input.typeText(ch.toString())
    }

    override fun copy() = wl.copySelection()

    override fun paste(text: String) = wl.paste(text)

    private fun evdev(key: GameKey): Int = when (key.key) {
        "w" -> 17
        "a" -> 30
        "s" -> 31
        "d" -> 32
        "e" -> 18
        "r" -> 19
        "q" -> 16
        "f" -> 33
        "x" -> 45
        " " -> 57
        "Shift" -> 42
        "Tab" -> 15
        "Escape" -> 1
        "Backspace" -> 14
        "Enter" -> 28
        else -> 0
    }
}
