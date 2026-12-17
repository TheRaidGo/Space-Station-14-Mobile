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

    override fun movePointer(x: Float, y: Float): Boolean {
        val win = wl.window ?: return false
        val hit = win.renderer?.hitTestFraction(x, y) ?: return false
        if (hit.surface.destroyed) return false
        wl.server.input.pointerMotion(hit.surface, hit.x, hit.y)
        return true
    }

    override fun typeChar(ch: Char) {
        if ((ch == 'ё' || ch == 'Ё') && !wl.server.input.hasTextFocus()) {
            // On a Russian layout ё is the physical grave/tilde key, which SS14 binds to
            // the console toggle. Outside a text field send that key code instead of a
            // unicode character so the on-screen ё behaves like a hardware ё key.
            key(GameKeys.Grave, true)
            key(GameKeys.Grave, false)
            return
        }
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
        "grave" -> 41
        "f" -> 33
        "x" -> 45
        "f1" -> 59
        "f2" -> 60
        "f3" -> 61
        "f4" -> 62
        "f5" -> 63
        "f6" -> 64
        "f7" -> 65
        "f8" -> 66
        "f9" -> 67
        "f10" -> 68
        "f11" -> 87
        "f12" -> 88
        " " -> 57
        "Shift" -> 42
        "Tab" -> 15
        "Escape" -> 1
        "Backspace" -> 14
        "Enter" -> 28
        else -> 0
    }
}
