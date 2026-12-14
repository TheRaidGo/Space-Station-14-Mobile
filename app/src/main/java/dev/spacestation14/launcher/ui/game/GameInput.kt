package dev.spacestation14.launcher.ui.game

import android.webkit.WebView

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
    val Space = GameKey(" ", "Space")
    val Shift = GameKey("Shift", "ShiftLeft")
    val Tab = GameKey("Tab", "Tab")
    val Escape = GameKey("Escape", "Escape")
    val Backspace = GameKey("Backspace", "Backspace")
    val Enter = GameKey("Enter", "Enter")
}

/**
 * Sink for input produced by the touch overlay. Implementations decide how the
 * events reach the running game surface.
 */
interface GameInputTarget {
    fun key(key: GameKey, down: Boolean)
    fun mouseButton(button: Int, down: Boolean)
    fun look(deltaX: Float, deltaY: Float)
    fun typeChar(ch: Char)
}

object NoOpInputTarget : GameInputTarget {
    override fun key(key: GameKey, down: Boolean) = Unit
    override fun mouseButton(button: Int, down: Boolean) = Unit
    override fun look(deltaX: Float, deltaY: Float) = Unit
    override fun typeChar(ch: Char) = Unit
}

/** Forwards touch-overlay input to the local VNC (x11vnc) server. */
class VncInputTarget(private val vnc: VncClient) : GameInputTarget {
    override fun key(key: GameKey, down: Boolean) {
        vnc.sendKey(keysym(key), down)
    }

    override fun mouseButton(button: Int, down: Boolean) {
        vnc.mouseButton(button, down)
    }

    override fun look(deltaX: Float, deltaY: Float) {
        vnc.movePointerBy(deltaX, deltaY)
    }

    override fun typeChar(ch: Char) {
        val cp = ch.code
        val keysym = if (cp <= 0xFF) cp else 0x01000000 or cp
        vnc.sendKey(keysym, true)
        vnc.sendKey(keysym, false)
    }

    private fun keysym(key: GameKey): Int = when (key.key) {
        "Shift" -> 0xFFE1
        "Tab" -> 0xFF09
        "Escape" -> 0xFF1B
        "Backspace" -> 0xFF08
        "Enter" -> 0xFF0D
        else -> if (key.key.length == 1) key.key[0].code else 0
    }
}

/**
 * Dispatches synthetic keyboard / mouse / pointer events into the embedded
 * WebView game surface.
 */
class WebViewInputTarget(private val webView: WebView) : GameInputTarget {

    override fun key(key: GameKey, down: Boolean) {
        val type = if (down) "keydown" else "keyup"
        eval(
            """
            (function(){
              var init = {key:'${key.key}', code:'${key.code}', bubbles:true, cancelable:true};
              try { document.dispatchEvent(new KeyboardEvent('$type', init)); } catch (e) {}
              try { window.dispatchEvent(new KeyboardEvent('$type', init)); } catch (e) {}
              try {
                var a = document.activeElement;
                if (a && a !== document && a !== document.body) {
                  a.dispatchEvent(new KeyboardEvent('$type', init));
                }
              } catch (e) {}
            })();
            """.trimIndent()
        )
    }

    override fun mouseButton(button: Int, down: Boolean) {
        val type = if (down) "mousedown" else "mouseup"
        val buttons = if (down) (1 shl button) else 0
        eval(
            """
            (function(){
              var init = {button:$button, buttons:$buttons, bubbles:true, cancelable:true};
              try { document.dispatchEvent(new MouseEvent('$type', init)); } catch (e) {}
              try { window.dispatchEvent(new MouseEvent('$type', init)); } catch (e) {}
            })();
            """.trimIndent()
        )
    }

    override fun look(deltaX: Float, deltaY: Float) {
        val dx = if (deltaX.isFinite()) deltaX else 0f
        val dy = if (deltaY.isFinite()) deltaY else 0f
        eval(
            """
            (function(){
              try {
                var init = {bubbles:true, cancelable:true, movementX:$dx, movementY:$dy};
                document.dispatchEvent(new PointerEvent('pointermove', init));
                window.dispatchEvent(new PointerEvent('pointermove', init));
              } catch (e) {}
              try {
                var m = new MouseEvent('mousemove', {bubbles:true, cancelable:true});
                document.dispatchEvent(m);
                window.dispatchEvent(m);
              } catch (e) {}
            })();
            """.trimIndent()
        )
    }

    override fun typeChar(ch: Char) {
        val escaped = ch.toString().replace("\\", "\\\\").replace("'", "\\'")
        eval(
            """
            (function(){
              var init = {key:'$escaped', bubbles:true, cancelable:true};
              try { document.dispatchEvent(new KeyboardEvent('keydown', init)); } catch (e) {}
              try { document.dispatchEvent(new KeyboardEvent('keyup', init)); } catch (e) {}
            })();
            """.trimIndent()
        )
    }

    private fun eval(script: String) {
        webView.post { webView.evaluateJavascript(script, null) }
    }
}