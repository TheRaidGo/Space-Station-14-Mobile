package dev.spacestation14.launcher.wl

import android.content.Context
import android.util.Log
import android.view.SurfaceHolder
import android.view.SurfaceView

/** Hosts the single Linux toplevel of [wl] in an Android SurfaceView. */
class WlWindowView(
    context: Context,
    private val wl: WlServer
) : SurfaceView(context), SurfaceHolder.Callback {

    private var renderer: WindowRenderer? = null
    private var current: XdgToplevel? = null
    private var surfaceReady = false
    private var surfaceW = 0
    private var surfaceH = 0

    private var fixedW = 0
    private var fixedH = 0

    private val listener: (XdgToplevel?) -> Unit = { onWindow(it) }

    var background: Int = 0xFF101014.toInt()
        set(value) {
            field = value
            renderer?.background = value
        }

    /**
     * Present through EGL/GLES and import dma-buf frames zero-copy. The compositor-wide flag lets
     * surfaces skip their CPU read of importable dma-buf buffers.
     */
    var gpuComposition: Boolean = false
        set(value) {
            field = value
            gpuCompositionEnabled = value
            renderer?.gpuComposition = value
        }

    /** FPS callback installed by the game UI; survives the guest window being recreated. */
    var onFps: ((Int) -> Unit)? = null
        set(value) {
            field = value
            renderer?.onFps = value
        }

    init {
        holder.addCallback(this)
    }

    /**
     * Render the guest at this internal resolution; the buffer is scaled up to
     * the view by the system compositor. Keeps the CPU blit small, which is the
     * main FPS lever on this device.
     */
    fun setSurfaceSize(w: Int, h: Int) {
        if (w == fixedW && h == fixedH) return
        fixedW = w
        fixedH = h
        applyFixedSize()
    }

    private fun applyFixedSize() {
        if (fixedW > 0 && fixedH > 0 && surfaceReady) {
            if (surfaceW != fixedW || surfaceH != fixedH) holder.setFixedSize(fixedW, fixedH)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        wl.addListener(listener)
    }

    override fun onDetachedFromWindow() {
        wl.removeListener(listener)
        renderer?.release()
        renderer = null
        super.onDetachedFromWindow()
    }

    private fun onWindow(window: XdgToplevel?) {
        current = window
        if (window == null) {
            renderer?.release()
            renderer = null
            return
        }
        val r = WindowRenderer(wl.server, window)
        r.background = background
        r.gpuComposition = gpuComposition
        r.onFps = onFps
        window.renderer = r
        renderer = r
        if (surfaceReady) attachAndConfigure()
    }

    private fun attachAndConfigure() {
        val r = renderer ?: return
        if (surfaceW <= 0 || surfaceH <= 0) return
        r.attach(holder.surface, surfaceW, surfaceH)
        wl.resize(surfaceW, surfaceH)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        applyFixedSize()
        // On return from the background Android delivers surfaceCreated before surfaceChanged;
        // attach right away so pending frame callbacks can resume (attach dedupes the follow-up).
        if (surfaceW > 0 && surfaceH > 0) attachAndConfigure()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        Log.i("WlWindowView", "surfaceChanged ${width}x$height (fixed ${fixedW}x$fixedH)")
        surfaceW = width
        surfaceH = height
        surfaceReady = true
        attachAndConfigure()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        renderer?.detach()
    }
}