package dev.spacestation14.launcher.wl

import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Choreographer
import androidx.annotation.AnyThread
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.roundToInt

internal data class Layer(
    val surface: Surface,
    val store: PixelStore?,
    val dmabuf: DmabufBuffer?,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val scale: Float,
    val inPopup: Boolean,
)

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
    private val thread = HandlerThread("wl-render").apply { start() }
    private val handler = Handler(thread.looper)
    private var choreographer: Choreographer? = null
    private val frameRequested = AtomicBoolean(false)

    private val lock = ReentrantLock()
    private var native = 0L
    private var gl = 0L
    private var width = 0
    private var height = 0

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

    private var drawn: List<Layer> = emptyList()

    @Volatile
    private var redrawAll = true
    private val dirty = IntArray(4)

    private var buffers = BufferDamage()
    private val callback = Choreographer.FrameCallback(::frame)

    @Volatile
    internal var scene: List<Layer> = emptyList()
        private set

    fun attach(
        surface: android.view.Surface,
        w: Int,
        h: Int,
    ) {
        lock.withLock {
            if (native != 0L) Native.windowRelease(native)
            if (gl != 0L) Native.glRelease(gl)
            native = 0L
            gl = 0L
            if (gpuComposition) gl = Native.glCreate(surface, w, h, translucent)
            // If the GL context could not be created, fall back to the CPU blit.
            if (gl == 0L) native = Native.windowCreate(surface, w, h, translucent)
            width = w
            height = h
            buffers = BufferDamage()
            redrawAll = true
            fpsFrames = 0
            fpsStartNanos = 0L
            Log.i("WlWindowView", "renderer ${w}x$h path=${if (gl != 0L) "gpu" else "cpu"}")
            if (gl == 0L && gpuComposition) Log.w("WlWindowView", "GPU composition unavailable, using the CPU blit")
        }
        requestFrame()
    }

    /** SurfaceHolder requires that no frame uses the surface once this returns. */
    fun detach() =
        lock.withLock {
            if (native != 0L) Native.windowRelease(native)
            if (gl != 0L) Native.glRelease(gl)
            native = 0L
            gl = 0L
        }

    fun release() {
        detach()
        thread.quitSafely()
    }

    @AnyThread
    fun requestFrame() {
        if (!frameRequested.compareAndSet(false, true)) return
        handler.post {
            val c = choreographer ?: Choreographer.getInstance().also { choreographer = it }
            c.postFrameCallback(callback)
        }
    }

    private fun frame(nanos: Long) {
        frameRequested.set(false)
        fpsFrames++
        if (fpsStartNanos == 0L) fpsStartNanos = nanos
        val elapsed = nanos - fpsStartNanos
        if (elapsed >= 500_000_000L) {
            val fps = ((fpsFrames * 1_000_000_000L + elapsed / 2) / elapsed).toInt()
            fpsFrames = 0
            fpsStartNanos = nanos
            onFps?.invoke(fps)
        }
        try {
            lock.withLock {
                if (native == 0L && gl == 0L) return
                val layers = synchronized(server) { buildScene() }
                redrawAll = if (gl != 0L) !drawGpu(layers) else collectDirty(layers) && !draw(layers)
                drawn = layers
                scene = layers
            }
            synchronized(server) {
                val time = (nanos / 1_000_000).toInt()
                for (l in scene) l.surface.flushFrames(time)
            }
        } catch (t: Throwable) {
            // A bad frame must not stop the compositor for good: the next commit re-arms us.
            Log.w("WlWindowView", "frame failed: ${t.message}")
        }
    }

    private fun collectDirty(layers: List<Layer>): Boolean {
        var l = Int.MAX_VALUE
        var t = Int.MAX_VALUE
        var r = Int.MIN_VALUE
        var b = Int.MIN_VALUE
        for (layer in layers) {
            val store = layer.store ?: continue
            val d = synchronized(store) { store.takeDamage() } ?: continue
            val sx = layer.width.toFloat() / store.width
            val sy = layer.height.toFloat() / store.height
            l = minOf(l, layer.x + (d[0] * sx).toInt())
            t = minOf(t, layer.y + (d[1] * sy).toInt())
            r = maxOf(r, layer.x + kotlin.math.ceil(d[2] * sx).toInt())
            b = maxOf(b, layer.y + kotlin.math.ceil(d[3] * sy).toInt())
        }
        if (redrawAll || layers != drawn) {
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
     * GPU path: clear the dirty rect and draw every layer as a texture. dma-buf layers are
     * imported zero-copy; wl_shm layers are uploaded. Full redraws are cheap on the GPU, so the
     * whole scene is drawn each frame and scissored to the dirty rect.
     */
    private fun drawGpu(layers: List<Layer>): Boolean {
        dirty[0] = 0
        dirty[1] = 0
        dirty[2] = width
        dirty[3] = height
        if (!Native.glBegin(gl, background, dirty)) return false
        for (layer in layers) {
            val d = layer.dmabuf
            if (d != null && d.fd >= 0 && d.width > 0 && d.height > 0 &&
                Native.glDrawDmabuf(
                    gl, d.fd, d.cacheId, d.width, d.height, d.stride, d.offset, d.drmFormat, d.modifierHi, d.modifierLo,
                    layer.x, layer.y, layer.width, layer.height, d.format == 1
                )
            ) {
                continue
            }
            val store = layer.store ?: continue
            synchronized(store) {
                if (store.ptr != 0L) {
                    Native.glDrawStore(gl, store.ptr, layer.x, layer.y, layer.width, layer.height, store.opaque)
                }
            }
        }
        Native.glEnd(gl)
        return true
    }

    private fun buildScene(): List<Layer> {
        val g = window.xdg.effectiveGeometry
        val output = server.output.scale
        val scale = output * fillScale(g.width * output, g.height * output, width, visibleBottom())
        val contentW = g.width * output * scale
        val contentH = g.height * output * scale
        val offX = (width - contentW) / 2f
        val offY = (visibleBottom() - contentH) / 2f
        val layers = ArrayList<Layer>()
        addTree(layers, window.surface, offX - g.x * scale, offY - g.y * scale, scale, inPopup = false)
        for (popup in server.popups) {
            if (server.toplevelOf(popup.surface) !== window) continue
            val origin = geometryOrigin(popup.xdg, scale, offX, offY) ?: continue
            val pg = popup.xdg.effectiveGeometry
            addTree(layers, popup.surface, origin.first - pg.x * scale, origin.second - pg.y * scale, scale, inPopup = true)
        }
        return layers
    }

    private fun addTree(
        layers: MutableList<Layer>,
        surface: Surface,
        x: Float,
        y: Float,
        scale: Float,
        inPopup: Boolean,
    ) {
        for (sub in surface.children) if (sub.below) addTree(layers, sub.surface, x + sub.x * scale, y + sub.y * scale, scale, inPopup)
        val store = surface.store
        val w = ((store?.width ?: surface.bufferWidth) * scale / surface.bufferScale).roundToInt()
        val h = ((store?.height ?: surface.bufferHeight) * scale / surface.bufferScale).roundToInt()
        layers += Layer(surface, store, surface.dmabuf, x.roundToInt(), y.roundToInt(), w, h, scale, inPopup)
        for (sub in surface.children) if (!sub.below) addTree(layers, sub.surface, x + sub.x * scale, y + sub.y * scale, scale, inPopup)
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
    ): SurfaceHit? {
        val layers = scene
        for (l in layers.asReversed()) {
            if ((l.store == null && l.dmabuf == null) || l.surface.destroyed || x < l.x || y < l.y || x >= l.x + l.width || y >= l.y + l.height) continue
            val lx = (x - l.x) / l.scale
            val ly = (y - l.y) / l.scale
            if (!l.surface.takesInput(lx, ly)) continue
            return SurfaceHit(l.surface, lx, ly, l.inPopup, l.scale)
        }
        val base = layers.firstOrNull { it.surface === window.surface } ?: return null
        return SurfaceHit(base.surface, (x - base.x) / base.scale, (y - base.y) / base.scale, scale = base.scale)
    }

    val hasPopups get() = scene.any { it.inPopup }
}
