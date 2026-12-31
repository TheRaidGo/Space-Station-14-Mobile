package dev.spacestation14.launcher.wl

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.Choreographer
import androidx.annotation.AnyThread
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.roundToInt

/**
 * One visible surface in the scene. Instances are reused between frames by [WindowRenderer]
 * so steady-state rendering does not allocate per-layer objects.
 */
internal class Layer {
    var surface: Surface? = null
    var store: PixelStore? = null
    var dmabuf: DmabufBuffer? = null
    var gpuShm: GpuShmBuffer? = null
    var x = 0
    var y = 0
    var width = 0
    var height = 0
    var scale = 1f
    var inPopup = false

    /** Surface commit serial captured with the snapshot above, and the last one drawn. */
    var commitSerial = 0L
    var drawnSerial = Long.MIN_VALUE
}

data class SurfaceHit(
    val surface: Surface,
    val x: Float,
    val y: Float,
    val inPopup: Boolean = false,
    val scale: Float = 1f,
)

/** Some Linux apps can't get as small as a phone screen: a minimum size wider than a phone, a big dialog. */
internal fun fitScale(
    w: Int,
    h: Int,
    viewW: Int,
    viewH: Int,
): Float = if (w <= 0 || h <= 0 || viewW <= 0 || viewH <= 0) 1f else minOf(1f, viewW.toFloat() / w, viewH.toFloat() / h)

/**
 * Scale that makes the game fill the view (upscaling allowed). The output size
 * keeps the view aspect, so this maps the internal resolution up to the surface.
 */
internal fun fillScale(
    w: Int,
    h: Int,
    viewW: Int,
    viewH: Int,
): Float = if (w <= 0 || h <= 0 || viewW <= 0 || viewH <= 0) 1f else minOf(viewW.toFloat() / w, viewH.toFloat() / h)

class WindowRenderer(
    private val server: WaylandServer,
    private val window: XdgToplevel,
    private val translucent: Boolean = false,
) {
    private val thread = HandlerThread("wl-render", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)
    private var choreographer: Choreographer? = null
    private val frameRequested = AtomicBoolean(false)

    private val lock = ReentrantLock()
    private var native = 0L
    private var gl = 0L
    private var width = 0
    private var height = 0
    private var attachedSurface: android.view.Surface? = null

    /** When true, present through EGL/GLES (cpp/wlgl.c) instead of the CPU blit. */
    @Volatile
    var gpuComposition = false

    /** Called about twice a second with the presented frame rate, from the render thread. */
    @Volatile
    var onFps: ((Int) -> Unit)? = null

    private var fpsFrames = 0
    private var fpsStartNanos = 0L

    @Volatile
    var background = 0xFF1A1B26.toInt()
        set(value) {
            if (value == field) return
            field = value
            redrawAll = true
            requestFrame()
        }

    @Volatile
    var visibleHeight = 0

    @Volatile
    private var redrawAll = true
    private val dirty = IntArray(4)

    private var buffers = BufferDamage()
    private val callback = Choreographer.FrameCallback(::onVsync)
    private val scheduleRunnable = Runnable(::scheduleFrame)
    private val timeoutRunnable = Runnable(::onFrameTimeout)
    private val timerRunnable = Runnable(::onTimerFrame)

    // Frame-scheduler state. Only touched on the render thread.
    private var callbackPosted = false
    private var timeoutPosted = false
    private var timerScheduled = false
    private var fallbackPump = false
    private var lastFrameEndNanos = 0L

    /** Guards [sceneLayers] against [hitTest] on the UI thread while the render thread rebuilds it. */
    private val sceneLock = Any()
    private val sceneLayers = ArrayList<Layer>()
    private var builtLayers = 0
    private var builtStamp = 0L
    private var builtGpuStamp = 0L
    private var sceneStamp = 1L
    private var drawnStamp = 0L
    private var gpuLayoutStamp = 1L
    private var gpuDrawnLayoutStamp = 0L

    fun attach(
        surface: android.view.Surface,
        w: Int,
        h: Int,
    ) {
        var oldNative = 0L
        var oldGl = 0L
        var recreate = false
        lock.withLock {
            // surfaceChanged is delivered again after surfaceCreated (and on every layout pass with
            // the same geometry). Keep the existing EGL context and its cached textures then: a
            // needless teardown made static wl_shm layers vanish while their textures were rebuilt.
            if (attachedSurface === surface && (native != 0L || gl != 0L) && width == w && height == h) {
                redrawAll = true
            } else {
                oldNative = native
                oldGl = gl
                native = 0L
                gl = 0L
                gpuCompositionActive = false
                width = w
                height = h
                attachedSurface = surface
                buffers = BufferDamage()
                redrawAll = true
                fpsFrames = 0
                fpsStartNanos = 0L
                recreate = true
            }
        }
        // Old EGL resources belong to the render thread; detach must not wait on it while holding
        // the frame lock, so release them before creating the replacement.
        if (oldNative != 0L) Native.windowRelease(oldNative)
        if (oldGl != 0L) releaseGlOnRenderThread(oldGl)
        if (recreate) {
            var newGl = 0L
            var newNative = 0L
            if (gpuComposition) newGl = Native.glCreate(surface, w, h, translucent)
            // If the GL context could not be created, fall back to the CPU blit.
            if (newGl == 0L) newNative = Native.windowCreate(surface, w, h, translucent)
            lock.withLock {
                gl = newGl
                native = newNative
                gpuCompositionActive = newGl != 0L
                Log.i("WlWindowView", "renderer ${w}x$h path=${if (newGl != 0L) "gpu" else "cpu"}")
                if (newGl == 0L && gpuComposition) Log.w("WlWindowView", "GPU composition unavailable, using the CPU blit")
            }
        }
        requestFrame()
    }

    /** SurfaceHolder requires that no frame uses the surface once this returns. */
    fun detach() {
        var oldNative = 0L
        var oldGl = 0L
        lock.withLock {
            gpuCompositionActive = false
            attachedSurface = null
            oldNative = native
            oldGl = gl
            native = 0L
            gl = 0L
        }
        if (oldNative != 0L) Native.windowRelease(oldNative)
        // The EGL context stays current on the render thread between frames, so teardown has to
        // run there too.
        if (oldGl != 0L) releaseGlOnRenderThread(oldGl)
    }

    private fun releaseGlOnRenderThread(handle: Long) {
        if (Looper.myLooper() === thread.looper) {
            Native.glRelease(handle)
            return
        }
        val done = CountDownLatch(1)
        val posted = handler.post {
            try {
                Native.glRelease(handle)
            } finally {
                done.countDown()
            }
        }
        if (!posted) {
            Log.w("WlWindowView", "render thread unavailable; leaking GL handle $handle")
            return
        }
        var interrupted = false
        while (true) {
            try {
                done.await()
                break
            } catch (_: InterruptedException) {
                interrupted = true
            }
        }
        if (interrupted) Thread.currentThread().interrupt()
    }

    fun release() {
        detach()
        handler.removeCallbacksAndMessages(null)
        thread.quitSafely()
    }

    @AnyThread
    fun requestFrame() {
        if (!frameRequested.compareAndSet(false, true)) return
        handler.post(scheduleRunnable)
    }

    /** Runs on the render thread. Arm exactly one frame delivery: vsync or timer fallback. */
    private fun scheduleFrame() {
        if (!frameRequested.get()) return
        if (fallbackPump) {
            if (timerScheduled) return
            timerScheduled = true
            val due = lastFrameEndNanos + FALLBACK_FRAME_GAP_NS
            val delayMs = ((due - System.nanoTime()) / 1_000_000L).coerceAtLeast(0L)
            if (delayMs > 0) handler.postDelayed(timerRunnable, delayMs) else handler.post(timerRunnable)
            return
        }
        if (callbackPosted) return
        val c = choreographer ?: Choreographer.getInstance().also { choreographer = it }
        callbackPosted = true
        c.postFrameCallback(callback)
        if (!timeoutPosted) {
            timeoutPosted = true
            handler.postDelayed(timeoutRunnable, VSYNC_TIMEOUT_MS)
        }
    }

    private fun onVsync(frameTimeNanos: Long) {
        callbackPosted = false
        if (timeoutPosted) {
            timeoutPosted = false
            handler.removeCallbacks(timeoutRunnable)
        }
        if (frameRequested.compareAndSet(true, false)) frame(frameTimeNanos)
    }

    /**
     * Some ROMs stop delivering Choreographer vsync callbacks to a non-main HandlerThread while
     * the app is foregrounded, which freezes the Wayland frame callback loop until the task is
     * switched out and back. If a requested vsync never arrives, cancel it and keep delivering
     * frames from the render handler timer instead.
     */
    private fun onFrameTimeout() {
        timeoutPosted = false
        if (!callbackPosted || !frameRequested.get()) return
        callbackPosted = false
        choreographer?.removeFrameCallback(callback)
        if (!fallbackPump) {
            fallbackPump = true
            Log.w("WlWindowView", "vsync callback stalled; switching to timer frame pump")
        }
        if (frameRequested.compareAndSet(true, false)) frame(System.nanoTime())
    }

    private fun onTimerFrame() {
        timerScheduled = false
        if (frameRequested.compareAndSet(true, false)) frame(System.nanoTime())
    }

    private fun frame(nanos: Long) {
        fpsFrames++
        if (fpsStartNanos == 0L) fpsStartNanos = nanos
        val elapsed = nanos - fpsStartNanos
        if (elapsed >= 500_000_000L) {
            val fps = ((fpsFrames * 1_000_000_000L + elapsed / 2) / elapsed).toInt()
            fpsFrames = 0
            fpsStartNanos = nanos
            runCatching { onFps?.invoke(fps) }
        }
        var attached = false
        try {
            lock.withLock {
                if (native == 0L && gl == 0L) return@withLock
                attached = true
                val layers = synchronized(server) {
                    synchronized(sceneLock) {
                        buildScene()
                        sceneLayers
                    }
                }
                redrawAll = if (gl != 0L) !drawGpu(layers) else collectDirty(layers) && !draw(layers)
                if (gl == 0L) drawnStamp = sceneStamp
            }
        } catch (t: Throwable) {
            // A bad frame must not stop the compositor for good: the next commit re-arms us.
            Log.w("WlWindowView", "frame failed: ${t.message}")
        } finally {
            // Always release pending wl_callback frame callbacks while attached, even if drawing
            // failed. Otherwise the client can block forever waiting for the next vsync and the
            // window stays frozen until a surface reconfigure (e.g. switching apps) wakes it.
            if (attached) {
                try {
                    synchronized(server) {
                        val time = (nanos / 1_000_000).toInt()
                        for (l in sceneLayers) l.surface?.flushFrames(time)
                    }
                } catch (t: Throwable) {
                    Log.w("WlWindowView", "frame callback flush failed: ${t.message}")
                }
            }
            lastFrameEndNanos = System.nanoTime()
        }
    }

    private fun collectDirty(layers: List<Layer>): Boolean {
        var l = Int.MAX_VALUE
        var t = Int.MAX_VALUE
        var r = Int.MIN_VALUE
        var b = Int.MIN_VALUE
        for (layer in layers) {
            val store = layer.store ?: continue
            synchronized(store) {
                val d = store.takeDamage() ?: return@synchronized
                val sx = layer.width.toFloat() / store.width
                val sy = layer.height.toFloat() / store.height
                l = minOf(l, layer.x + (d[0] * sx).toInt())
                t = minOf(t, layer.y + (d[1] * sy).toInt())
                r = maxOf(r, layer.x + kotlin.math.ceil(d[2] * sx).toInt())
                b = maxOf(b, layer.y + kotlin.math.ceil(d[3] * sy).toInt())
            }
        }
        if (redrawAll || sceneStamp != drawnStamp) {
            l = 0
            t = 0
            r = width
            b = height
        }
        dirty[0] = l.coerceAtLeast(0)
        dirty[1] = t.coerceAtLeast(0)
        dirty[2] = r.coerceAtMost(width)
        dirty[3] = b.coerceAtMost(height)
        return dirty[0] < dirty[2] && dirty[1] < dirty[3]
    }

    private fun draw(layers: List<Layer>): Boolean {
        val buffer = Native.windowBegin(native)
        if (buffer == 0L) return false
        buffers.repaint(buffer, Native.windowCanary(native), dirty, width, height)
        Native.windowClear(native, dirty, background)
        for (layer in layers) {
            val store = layer.store ?: continue
            synchronized(store) {
                if (store.ptr != 0L) Native.windowBlit(native, store.ptr, layer.x, layer.y, layer.width, layer.height, store.opaque)
            }
        }
        buffers.drawn(buffer, Native.windowCanary(native))
        Native.windowEnd(native)
        return true
    }

    /**
     * GPU path: clear (unless an opaque fullscreen layer covers the viewport) and draw every
     * layer as a texture. dma-buf layers are imported zero-copy; wl_shm layers are uploaded
     * straight from the guest pool and PixelStore layers from a per-surface texture cache.
     * The full scene is still redrawn each frame, while the changed rect is passed to
     * eglSwapBuffersWithDamage so the system compositor can skip untouched pixels.
     */
    private fun drawGpu(layers: List<Layer>): Boolean {
        if (!computeGpuDamage(layers)) return true
        val skipClear = hasOpaqueFullscreen(layers)
        if (!Native.glBegin(gl, background, skipClear)) return false
        for (layer in layers) {
            val surface = layer.surface ?: continue
            val d = layer.dmabuf
            if (d != null && d.fd >= 0 && d.width > 0 && d.height > 0 &&
                Native.glDrawDmabuf(
                    gl, d.fd, d.cacheId, d.width, d.height, d.stride, d.offset, d.drmFormat, d.modifierHi, d.modifierLo,
                    layer.x, layer.y, layer.width, layer.height, d.format == 1
                )
            ) {
                continue
            }
            val shm = layer.gpuShm
            if (shm != null && shm.draw(gl, surface.cacheId, layer.x, layer.y, layer.width, layer.height)) {
                continue
            }
            val store = layer.store ?: continue
            synchronized(store) {
                if (store.ptr != 0L) {
                    Native.glDrawStore(
                        gl, store.ptr, surface.cacheId, store.serial,
                        layer.x, layer.y, layer.width, layer.height, store.opaque
                    )
                }
            }
        }
        Native.glEnd(gl, dirty[0], dirty[1], dirty[2] - dirty[0], dirty[3] - dirty[1])
        gpuDrawnLayoutStamp = gpuLayoutStamp
        for (layer in layers) layer.drawnSerial = layer.commitSerial
        return true
    }

    /** Fills [dirty] with the rect whose pixels changed since the last GPU frame, or returns false if none. */
    private fun computeGpuDamage(layers: List<Layer>): Boolean {
        if (redrawAll || gpuDrawnLayoutStamp != gpuLayoutStamp) {
            dirty[0] = 0
            dirty[1] = 0
            dirty[2] = width
            dirty[3] = height
            return width > 0 && height > 0
        }
        var l = Int.MAX_VALUE
        var t = Int.MAX_VALUE
        var r = Int.MIN_VALUE
        var b = Int.MIN_VALUE
        for (layer in layers) {
            if (layer.commitSerial == layer.drawnSerial) continue
            val x0 = maxOf(0, layer.x)
            val y0 = maxOf(0, layer.y)
            val x1 = minOf(width, layer.x + layer.width)
            val y1 = minOf(height, layer.y + layer.height)
            if (x0 >= x1 || y0 >= y1) continue
            l = minOf(l, x0)
            t = minOf(t, y0)
            r = maxOf(r, x1)
            b = maxOf(b, y1)
        }
        if (l >= r || t >= b) {
            dirty[0] = 0
            dirty[1] = 0
            dirty[2] = 0
            dirty[3] = 0
            return false
        }
        dirty[0] = l
        dirty[1] = t
        dirty[2] = r
        dirty[3] = b
        return true
    }

    /** True when a layer the GPU path will draw opaque covers the whole output. */
    private fun hasOpaqueFullscreen(layers: List<Layer>): Boolean {
        for (layer in layers) {
            if (layer.x > 0 || layer.y > 0 || layer.x + layer.width < width || layer.y + layer.height < height) continue
            val d = layer.dmabuf
            if (d != null && d.fd >= 0 && d.width > 0 && d.height > 0) {
                if (d.format == 1) return true
                continue
            }
            val shm = layer.gpuShm
            if (shm != null) {
                if (shm.opaqueAvailable()) return true
                continue
            }
            val store = layer.store ?: continue
            if (store.opaque) {
                synchronized(store) {
                    if (store.ptr != 0L) return true
                }
            }
        }
        return false
    }

    private fun mix(h: Long, v: Int): Long = (h xor (v.toLong() and 0xffffffffL)) * 0x100000001b3L

    private fun mix(h: Long, v: Long): Long = (h xor v) * 0x100000001b3L

    private fun mix(h: Long, v: Float): Long = mix(h, v.toRawBits().toLong())

    private fun addLayer(
        surface: Surface,
        store: PixelStore?,
        dmabuf: DmabufBuffer?,
        gpuShm: GpuShmBuffer?,
        commitSerial: Long,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        scale: Float,
        inPopup: Boolean,
    ) {
        val i = builtLayers++
        val layer = if (i < sceneLayers.size) sceneLayers[i] else Layer().also { sceneLayers.add(it) }
        layer.surface = surface
        layer.store = store
        layer.dmabuf = dmabuf
        layer.gpuShm = gpuShm
        layer.commitSerial = commitSerial
        layer.x = x
        layer.y = y
        layer.width = w
        layer.height = h
        layer.scale = scale
        layer.inPopup = inPopup
        var hsh = builtStamp
        hsh = mix(hsh, System.identityHashCode(surface))
        hsh = mix(hsh, System.identityHashCode(store))
        hsh = mix(hsh, System.identityHashCode(dmabuf))
        hsh = mix(hsh, System.identityHashCode(gpuShm))
        hsh = mix(hsh, x)
        hsh = mix(hsh, y)
        hsh = mix(hsh, w)
        hsh = mix(hsh, h)
        hsh = mix(hsh, scale)
        hsh = mix(hsh, if (inPopup) 1 else 0)
        builtStamp = hsh
        // GPU layout stamp: exclude buffer identities so a new frame buffer only damages this
        // layer's rect instead of forcing a full-screen redraw.
        var gsh = builtGpuStamp
        gsh = mix(gsh, System.identityHashCode(surface))
        gsh = mix(gsh, x)
        gsh = mix(gsh, y)
        gsh = mix(gsh, w)
        gsh = mix(gsh, h)
        gsh = mix(gsh, scale)
        gsh = mix(gsh, if (inPopup) 1 else 0)
        builtGpuStamp = gsh
    }

    private fun buildScene() {
        builtLayers = 0
        builtStamp = 0x14650fb0739d0383L
        builtGpuStamp = 0x14650fb0739d0383L
        val g = window.xdg.effectiveGeometry
        val output = server.output.scale
        val scale = output * fillScale(g.width * output, g.height * output, width, visibleBottom())
        val contentW = g.width * output * scale
        val contentH = g.height * output * scale
        val offX = (width - contentW) / 2f
        val offY = (visibleBottom() - contentH) / 2f
        addTree(window.surface, offX - g.x * scale, offY - g.y * scale, scale, inPopup = false)
        for (popup in server.popups) {
            if (server.toplevelOf(popup.surface) !== window) continue
            val origin = geometryOrigin(popup.xdg, scale, offX, offY) ?: continue
            val pg = popup.xdg.effectiveGeometry
            addTree(popup.surface, origin.first - pg.x * scale, origin.second - pg.y * scale, scale, inPopup = true)
        }
        while (sceneLayers.size > builtLayers) sceneLayers.removeAt(sceneLayers.size - 1)
        val nextStamp = mix(builtStamp, builtLayers)
        sceneStamp = if (nextStamp == 0L) 1L else nextStamp
        val nextGpuStamp = mix(builtGpuStamp, builtLayers)
        gpuLayoutStamp = if (nextGpuStamp == 0L) 1L else nextGpuStamp
    }

    private fun addTree(
        surface: Surface,
        x: Float,
        y: Float,
        scale: Float,
        inPopup: Boolean,
    ) {
        for (sub in surface.children) if (sub.below) addTree(sub.surface, x + sub.x * scale, y + sub.y * scale, scale, inPopup)
        var store: PixelStore? = null
        var dmabuf: DmabufBuffer? = null
        var gpuShm: GpuShmBuffer? = null
        var commitSerial = 0L
        synchronized(surface) {
            store = surface.store
            dmabuf = surface.dmabuf
            gpuShm = surface.gpuShm
            commitSerial = surface.commitSerial
        }
        if (store != null || dmabuf != null || gpuShm != null) {
            val w = ((store?.width ?: surface.bufferWidth) * scale / surface.bufferScale).roundToInt()
            val h = ((store?.height ?: surface.bufferHeight) * scale / surface.bufferScale).roundToInt()
            val lx = x.roundToInt()
            val ly = y.roundToInt()
            // Skip empty or fully off-screen layers; their children are still visited below.
            if (w > 0 && h > 0 && lx < width && ly < height && lx + w > 0 && ly + h > 0) {
                addLayer(surface, store, dmabuf, gpuShm, commitSerial, lx, ly, w, h, scale, inPopup)
            }
        }
        for (sub in surface.children) if (!sub.below) addTree(sub.surface, x + sub.x * scale, y + sub.y * scale, scale, inPopup)
    }

    private fun geometryOrigin(
        xdg: XdgSurface,
        scale: Float,
        baseX: Float,
        baseY: Float,
        depth: Int = 0,
    ): Pair<Float, Float>? {
        if (xdg.toplevel === window) return baseX to baseY
        val popup = xdg.popup ?: return null
        if (depth >= MAX_NESTING) return null
        val parent = geometryOrigin(popup.parent ?: return null, scale, baseX, baseY, depth + 1) ?: return null
        val p = popup.position
        val x = (parent.first + p.x * scale).coerceIn(0f, (width - p.width * scale).coerceAtLeast(0f))
        val y = (parent.second + p.y * scale).coerceIn(0f, (visibleBottom() - p.height * scale).coerceAtLeast(0f))
        return x to y
    }

    private fun visibleBottom() = visibleHeight.takeIf { it in 1..height } ?: height

    fun hitTest(
        x: Float,
        y: Float,
    ): SurfaceHit? =
        synchronized(sceneLock) {
            for (i in sceneLayers.indices.reversed()) {
                val l = sceneLayers[i]
                val surface = l.surface ?: continue
                if ((l.store == null && l.dmabuf == null && l.gpuShm == null) || surface.destroyed ||
                    x < l.x || y < l.y || x >= l.x + l.width || y >= l.y + l.height
                ) {
                    continue
                }
                val lx = (x - l.x) / l.scale
                val ly = (y - l.y) / l.scale
                if (!surface.takesInput(lx, ly)) continue
                return SurfaceHit(surface, lx, ly, l.inPopup, l.scale)
            }
            val base = sceneLayers.firstOrNull { it.surface === window.surface } ?: return null
            SurfaceHit(base.surface!!, (x - base.x) / base.scale, (y - base.y) / base.scale, scale = base.scale)
        }

    /** Hit test at a fraction (0..1) of the renderer surface, e.g. (0.5, 0.5) for the centre. */
    fun hitTestFraction(fx: Float, fy: Float): SurfaceHit? {
        val w: Int
        val h: Int
        lock.withLock {
            w = width
            h = height
        }
        if (w <= 0 || h <= 0) return null
        return hitTest(w * fx, h * fy)
    }

    val hasPopups get() = synchronized(sceneLock) { sceneLayers.any { it.inPopup } }

    private companion object {
        /** If vsync has not arrived in this long, fall back to timer-driven frames. */
        const val VSYNC_TIMEOUT_MS = 150L

        /** ~120 Hz pacing for the fallback timer pump so a fast guest cannot busy-loop it. */
        const val FALLBACK_FRAME_GAP_NS = 8_000_000L
    }
}
