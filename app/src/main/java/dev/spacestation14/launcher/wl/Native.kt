package dev.spacestation14.launcher.wl

import android.view.Surface
import java.nio.ByteBuffer

/** cpp/wlbridge.c. Negative int results are -errno; 0 pointers mean failure. */
object Native {
    init {
        System.loadLibrary("wlbridge")
        installSigbusGuard()
    }

    @JvmStatic external fun listen(path: String): Int

    @JvmStatic external fun accept(fd: Int): Int

    @JvmStatic external fun recv(fd: Int, buf: ByteBuffer, off: Int, fds: IntArray): Int

    @JvmStatic external fun send(fd: Int, buf: ByteBuffer, len: Int, fds: IntArray, nfds: Int): Int

    @JvmStatic external fun close(fd: Int)

    @JvmStatic external fun shutdown(fd: Int)

    @JvmStatic external fun openReadOnly(path: String): Int

    @JvmStatic external fun mmap(fd: Int, size: Int): Long

    @JvmStatic external fun munmap(ptr: Long, size: Int)

    @JvmStatic private external fun installSigbusGuard()

    @JvmStatic external fun storeAlloc(width: Int, height: Int): Long

    @JvmStatic external fun storeFree(ptr: Long)

    @JvmStatic external fun storeCopy(shm: Long, offset: Int, stride: Int, format: Int, bufWidth: Int, bufHeight: Int, store: Long, rects: IntArray, count: Int): Int

    @JvmStatic external fun windowCreate(surface: Surface, width: Int, height: Int, translucent: Boolean): Long

    @JvmStatic external fun windowRelease(window: Long)

    @JvmStatic external fun windowBegin(window: Long): Long

    @JvmStatic external fun windowCanary(window: Long): Long

    @JvmStatic external fun windowClear(window: Long, rect: IntArray, background: Int)

    @JvmStatic external fun windowBlit(window: Long, store: Long, x: Int, y: Int, width: Int, height: Int, opaque: Boolean)

    @JvmStatic external fun windowEnd(window: Long)

    // ---- GPU (EGL/GLES) path, cpp/wlgl.c. 0 means "unavailable, use the CPU path". ----

    /** True when a GL driver can import this linear dma-buf plane as an EGLImage. */
    @JvmStatic external fun dmabufProbe(
        fd: Int,
        width: Int,
        height: Int,
        stride: Int,
        offset: Int,
        fourcc: Int,
        modifierHi: Int,
        modifierLo: Int,
    ): Boolean

    @JvmStatic external fun glCreate(surface: Surface, width: Int, height: Int, translucent: Boolean): Long

    @JvmStatic external fun glRelease(gl: Long)

    @JvmStatic external fun glBegin(gl: Long, background: Int, rect: IntArray): Boolean

    @JvmStatic external fun glDrawDmabuf(
        gl: Long,
        fd: Int,
        cacheId: Long,
        importWidth: Int,
        importHeight: Int,
        stride: Int,
        offset: Int,
        fourcc: Int,
        modifierHi: Int,
        modifierLo: Int,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        opaque: Boolean,
    ): Boolean

    @JvmStatic external fun glDrawStore(gl: Long, store: Long, x: Int, y: Int, width: Int, height: Int, opaque: Boolean)

    @JvmStatic external fun glEnd(gl: Long)
}
