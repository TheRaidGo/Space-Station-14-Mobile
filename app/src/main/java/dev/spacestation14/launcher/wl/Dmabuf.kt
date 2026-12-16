package dev.spacestation14.launcher.wl

import android.util.Log

/**
 * Minimal zwp_linux_dmabuf_v1: a single mappable, linear plane is turned into a
 * PixelStore by reading the dmabuf fd. Anything else is refused with `failed`,
 * so SDL/Mesa falls back to wl_shm instead of presenting a black buffer.
 */
class LinuxDmabuf(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "zwp_linux_dmabuf_v1"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            1 -> client.register(DmabufParams(client, args.newId(), version))
        }
    }
}

private const val TAG = "wl.dmabuf"

/**
 * Set once a dma-buf plane could not be read on the CPU here. Some GPUs hand out layouts the CPU
 * cannot touch (a read faults), which used to kill the app and, once caught, left a frozen window.
 * After that we refuse dma-buf, so SDL falls back to wl_shm and the picture keeps updating.
 */
internal object DmabufSupport {
    @Volatile
    var disabled = false
}

private class DmabufParams(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "zwp_linux_buffer_params_v1"

    private class Plane(
        val fd: Int,
        val offset: Int,
        val stride: Int,
        val modifierHi: Int,
        val modifierLo: Int,
        val index: Int,
    )

    private val planes = ArrayList<Plane>()

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> {
                planes.forEach { Native.close(it.fd) }
                planes.clear()
                destroy()
            }
            1 -> {
                val fd = args.fd()
                val planeIdx = args.int()
                val offset = args.int()
                val stride = args.int()
                val modifierHi = args.uint()
                val modifierLo = args.uint()
                if (fd >= 0) planes += Plane(fd, offset, stride, modifierHi, modifierLo, planeIdx)
            }
            2 -> {
                val newId = args.newId()
                val width = args.int()
                val height = args.int()
                val drmFormat = args.uint()
                val flags = args.uint()
                if (DmabufSupport.disabled) {
                    // This device's dma-buf planes cannot be read here; refuse so the client
                    // switches to wl_shm instead of feeding us frames we cannot show.
                    planes.forEach { Native.close(it.fd) }
                    planes.clear()
                    send(event(1))
                    return
                }
                val plane = planes.singleOrNull()
                if (plane != null && plane.index != 0) {
                    planes.forEach { Native.close(it.fd) }
                    planes.clear()
                    send(event(1))
                    return
                }
                val modifier = ((plane?.modifierHi?.toLong() ?: 0L) shl 32) or
                    ((plane?.modifierLo?.toLong() ?: 0L) and 0xffffffffL)
                val format = when (drmFormat) {
                    DRM_ARGB8888 -> 0
                    DRM_XRGB8888 -> 1
                    else -> -1
                }
                val size = if (plane != null) plane.offset + plane.stride * height else 0
                val linear = plane != null && format >= 0 && modifier == 0L && width > 0 && height > 0 &&
                    plane.stride >= width * 4
                // With GPU composition on, ask the GL driver if it can import this plane; if it can,
                // the frame is never read on the CPU.
                val gpuImportable = linear && gpuCompositionEnabled &&
                    Native.dmabufProbe(plane!!.fd, width, height, plane.stride, plane.offset, drmFormat, plane.modifierHi, plane.modifierLo)
                val ptr = if (linear && !gpuImportable && size > 0) Native.mmap(plane!!.fd, size) else 0L
                if (!gpuImportable && ptr == 0L) {
                    planes.forEach { Native.close(it.fd) }
                    planes.clear()
                    send(event(1)) // failed
                    return
                }
                planes.clear() // fd ownership moves to the buffer
                val buffer = DmabufBuffer(
                    client, newId, width, height, plane!!.stride, format, plane.offset, ptr, size,
                    drmFormat, plane.modifierHi, plane.modifierLo, gpuImportable
                )
                buffer.keepFd(plane.fd)
                client.register(buffer)
                Log.i(
                    TAG,
                    "dmabuf ${width}x$height format=$format stride=${plane.stride} " +
                        if (gpuImportable) "gpu" else "mappable"
                )
                if (flags and 1 == 0) send(event(0).obj(newId)) // created
            }
        }
    }

    private companion object {
        const val DRM_ARGB8888 = 0x34325241
        const val DRM_XRGB8888 = 0x34325258
    }
}

internal class DmabufBuffer(
    client: Client,
    id: Int,
    override val width: Int,
    override val height: Int,
    val stride: Int,
    override val format: Int,
    val offset: Int,
    mapPtr: Long,
    private val size: Int,
    val drmFormat: Int,
    val modifierHi: Int,
    val modifierLo: Int,
    val gpuImportable: Boolean,
) : Resource(client, id, 1), GuestBuffer {

    override val iface = "wl_buffer"

    /** The dmabuf fd, kept alive for the GPU (EGL) import path. */
    @Volatile
    var fd = -1
        private set

    /** Stable identity for the GL renderer's EGLImage cache; never reused after GC. */
    val cacheId: Long = nextCacheId.getAndIncrement()

    /**
     * The mapping handed to the CPU blit. The client can destroy the buffer while our deferred
     * copy is still pending, and unmapping under that copy is what killed the app with a SIGSEGV
     * (and, once caught, left the window frozen). References keep the mapping alive until the
     * last user lets go.
     */
    @Volatile
    private var ptr = mapPtr

    private var refs = 1

    override fun copyTo(
        store: PixelStore,
        flat: IntArray,
        count: Int,
    ): Boolean {
        val p = ptr
        if (p == 0L) return false
        val rc = Native.storeCopy(p, offset, stride, format, width, height, store.ptr, flat, count)
        if (rc != 0) {
            // This plane could not be read on the CPU (a faulting layout on this GPU). Stop using
            // dma-buf so the client falls back to wl_shm instead of leaving a frozen picture.
            DmabufSupport.disabled = true
            Log.w(TAG, "dma-buf unreadable on the CPU, switching to wl_shm")
        }
        return rc == 0
    }

    override fun retain() {
        synchronized(this) { refs++ }
    }

    override fun drop() {
        val release = synchronized(this) { --refs == 0 }
        if (release) releaseMemory()
    }

    private fun releaseMemory() =
        synchronized(this) {
            if (ptr != 0L) {
                Native.munmap(ptr, size)
                ptr = 0L
            }
            // The fd was closed for the params list only when creation failed; on success it is
            // still owned by this buffer, so close it once nothing reads it any more.
            if (fd >= 0) {
                Native.close(fd)
                fd = -1
            }
        }

    override fun release() {
        if (client.alive) send(event(0))
    }

    override fun onDestroy() = drop()

    fun keepFd(value: Int) {
        fd = value
    }

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        if (opcode == 0) destroy()
    }

    private companion object {
        val nextCacheId = java.util.concurrent.atomic.AtomicLong(1)
    }
}
