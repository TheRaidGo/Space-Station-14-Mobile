package dev.spacestation14.launcher.wl

import android.util.Log
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Hosts the Wayland compositor for a single Linux app (the SS14 client).
 * The guest connects through the unix socket at [socketPath] (bound into proot).
 */
class WlServer(
    private val socketPath: String,
    width: Int,
    height: Int
) {
    @Volatile
    var width: Int = width
        private set
    @Volatile
    var height: Int = height
        private set

    private val listeners = CopyOnWriteArrayList<(XdgToplevel?) -> Unit>()

    private val hooks = object : WindowManagerHooks {
        override fun toplevelCreated(toplevel: XdgToplevel) {
            Log.i(TAG, "toplevel created: ${toplevel.title} (${toplevel.appId})")
            window = toplevel
            toplevel.configure(width, height, active = true, force = true)
            listeners.forEach { it(toplevel) }
        }

        override fun toplevelDestroyed(toplevel: XdgToplevel) {
            if (window === toplevel) {
                window = null
                listeners.forEach { it(null) }
            }
        }
    }

    val server = WaylandServer(socketPath, hooks)

    @Volatile
    var window: XdgToplevel? = null
        private set

    @Volatile
    private var started = false

    init {
        server.updateOutput(OutputInfo(width, height, 1, 70, 150))
    }

    fun resize(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        width = w
        height = h
        server.updateOutput(OutputInfo(w, h, 1, 70, 150))
        window?.configure(w, h, active = true, force = true)
    }

    fun addListener(l: (XdgToplevel?) -> Unit) {
        listeners += l
        l(window)
    }

    /** Copy the guest's selection into Android's clipboard. */
    fun copySelection() {
        server.postInput { server.selection.copy() }
    }

    /** Paste Android clipboard text into the guest via zwp_text_input_v3. */
    fun paste(text: String) {
        if (text.isEmpty()) return
        server.postInput { server.selection.insert(text) }
    }

    fun removeListener(l: (XdgToplevel?) -> Unit) {
        listeners -= l
    }

    @Synchronized
    fun start() {
        if (started) return
        started = true
        server.start()
    }

    private companion object {
        const val TAG = "WlServer"
    }
}
