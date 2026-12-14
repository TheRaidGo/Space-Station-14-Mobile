package dev.spacestation14.launcher.ui.game

import android.graphics.Bitmap
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors

/**
 * Minimal RFB (VNC 3.8) client using only Raw encoding. Displays the Xvfb
 * framebuffer and forwards pointer/keyboard events. Designed for the local
 * x11vnc instance that the launcher starts on 127.0.0.1:5900.
 */
class VncClient(
    private val host: String = "127.0.0.1",
    private val port: Int = 5900
) {
    data class Status(val connected: Boolean = false, val message: String = "Подключение к экрану…")

    val status = MutableStateFlow(Status())
    @Volatile var bitmap: Bitmap? = null
        private set
    @Volatile var onFrame: (() -> Unit)? = null
    @Volatile var frameWidth: Int = 0
        private set
    @Volatile var frameHeight: Int = 0
        private set

    private var socket: Socket? = null
    private var din: DataInputStream? = null
    private var dout: DataOutputStream? = null
    private var job: Job? = null
    @Volatile private var running = false

    private val writer = Executors.newSingleThreadExecutor { r ->
        Thread(r, "vnc-input-writer").apply { isDaemon = true }
    }

    private var fbW = 0
    private var fbH = 0
    private var working: Bitmap? = null

    private var pBpp = 32
    private var pBigEndian = false
    private var pRMax = 255
    private var pGMax = 255
    private var pBMax = 255
    private var pRShift = 16
    private var pGShift = 8
    private var pBShift = 0

    private fun parsePixelFormat(pf: ByteArray) {
        fun u(i: Int) = pf[i].toInt() and 0xFF
        pBpp = u(0)
        pBigEndian = u(2) != 0
        pRMax = (u(4) shl 8) or u(5)
        pGMax = (u(6) shl 8) or u(7)
        pBMax = (u(8) shl 8) or u(9)
        pRShift = u(10)
        pGShift = u(11)
        pBShift = u(12)
        if (u(3) == 0) Log.w("SS14Vnc", "pixel format is not true-color")
    }

    @Volatile var pointerX = 0
        private set
    @Volatile var pointerY = 0
        private set
    @Volatile private var buttonMask = 0

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        running = true
        job = scope.launch(Dispatchers.IO) {
            while (running) {
                try {
                    connectAndRun()
                } catch (e: Exception) {
                    Log.w("SS14Vnc", "vnc error: ${e.message}")
                    status.value = Status(false, "Экран ещё не готов: ${e.message}")
                    runCatching { socket?.close() }
                    delay(1500)
                }
            }
        }
    }

    fun stop() {
        running = false
        runCatching { socket?.close() }
        job?.cancel()
    }

    private fun connectAndRun() {
        status.value = Status(false, "Подключение к экрану…")
        val s = Socket()
        s.tcpNoDelay = true
        s.connect(InetSocketAddress(host, port), 4000)
        socket = s
        val input = DataInputStream(BufferedInputStream(s.getInputStream()))
        val output = DataOutputStream(BufferedOutputStream(s.getOutputStream()))
        din = input
        dout = output

        val version = ByteArray(12)
        input.readFully(version)
        output.write("RFB 003.008\n".toByteArray(Charsets.US_ASCII))
        output.flush()

        val numSec = input.readUnsignedByte()
        val types = ByteArray(numSec)
        input.readFully(types)
        if (!types.contains(1.toByte())) {
            throw IOException("сервер не предлагает None-авторизацию (${types.joinToString()})")
        }
        output.writeByte(1)
        output.flush()
        val secResult = input.readInt()
        if (secResult != 0) throw IOException("ошибка авторизации $secResult")

        output.writeByte(1) // shared
        output.flush()

        val w = input.readUnsignedShort()
        val h = input.readUnsignedShort()
        val pf = ByteArray(16)
        input.readFully(pf)
        parsePixelFormat(pf)
        val nameLen = input.readInt()
        if (nameLen > 0) input.readFully(ByteArray(nameLen))

        fbW = w; fbH = h
        frameWidth = w; frameHeight = h
        pointerX = w / 2
        pointerY = h / 2
        working = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bitmap = working

        sendEncodings()
        requestUpdate(incremental = false)

        status.value = Status(true, "Экран подключён (${w}x$h)")
        Log.i("SS14Vnc", "connected ${w}x$h")

        while (running && isActiveSocket()) {
            val type = input.readUnsignedByte()
            when (type) {
                0 -> readFramebufferUpdate()
                1 -> readColourMap()
                2 -> Unit
                3 -> readCutText()
                else -> throw IOException("неизвестное сообщение $type")
            }
        }
    }

    private fun isActiveSocket(): Boolean = !socket!!.isClosed

    private fun sendPixelFormat() {
        val out = dout ?: return
        out.writeByte(0) // SetPixelFormat
        out.writeByte(0); out.writeByte(0); out.writeByte(0)
        out.writeByte(32) // bits per pixel
        out.writeByte(24) // depth
        out.writeByte(0)  // big endian = false
        out.writeByte(1)  // true color
        out.writeShort(255) // red max
        out.writeShort(255) // green max
        out.writeShort(255) // blue max
        out.writeByte(16) // red shift
        out.writeByte(8)  // green shift
        out.writeByte(0)  // blue shift
        out.writeByte(0); out.writeByte(0); out.writeByte(0)
        out.flush()
    }

    private fun sendEncodings() {
        val out = dout ?: return
        out.writeByte(2) // SetEncodings
        out.writeByte(0)
        out.writeShort(1)
        out.writeInt(0) // Raw
        out.flush()
    }

    private fun requestUpdate(incremental: Boolean) {
        val out = dout ?: return
        synchronized(out) {
            out.writeByte(3) // FramebufferUpdateRequest
            out.writeByte(if (incremental) 1 else 0)
            out.writeShort(0)
            out.writeShort(0)
            out.writeShort(fbW)
            out.writeShort(fbH)
            out.flush()
        }
    }

    private fun readFramebufferUpdate() {
        val input = din ?: return
        input.readUnsignedByte() // padding
        val rects = input.readUnsignedShort()
        for (i in 0 until rects) {
            val x = input.readUnsignedShort()
            val y = input.readUnsignedShort()
            val w = input.readUnsignedShort()
            val h = input.readUnsignedShort()
            val enc = input.readInt()
            when (enc) {
                0 -> readRawRect(input, x, y, w, h)
                -223 -> resize(w, h) // DesktopSize pseudo-encoding
                -224 -> {} // LastRect
                else -> throw IOException("неподдерживаемое кодирование $enc")
            }
        }
        publishFrame()
        requestUpdate(incremental = true)
    }

    private fun readRawRect(input: DataInputStream, x: Int, y: Int, w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val bpp = (pBpp / 8).coerceIn(1, 4)
        val bytes = ByteArray(w * h * bpp)
        input.readFully(bytes)
        val px = IntArray(w * h)
        val fast = bpp == 4 && !pBigEndian && pRMax == 255 && pGMax == 255 && pBMax == 255 &&
            pRShift == 16 && pGShift == 8 && pBShift == 0
        if (fast) {
            var o = 0
            for (i in px.indices) {
                px[i] = (0xFF shl 24) or
                    ((bytes[o + 2].toInt() and 0xFF) shl 16) or
                    ((bytes[o + 1].toInt() and 0xFF) shl 8) or
                    (bytes[o].toInt() and 0xFF)
                o += 4
            }
        } else {
            var o = 0
            for (i in px.indices) {
                var v = 0
                if (pBigEndian) {
                    for (j in 0 until bpp) v = (v shl 8) or (bytes[o + j].toInt() and 0xFF)
                } else {
                    for (j in bpp - 1 downTo 0) v = (v shl 8) or (bytes[o + j].toInt() and 0xFF)
                }
                o += bpp
                val r = if (pRMax > 0) (((v ushr pRShift) and pRMax) * 255 / pRMax) else 0
                val g = if (pGMax > 0) (((v ushr pGShift) and pGMax) * 255 / pGMax) else 0
                val b = if (pBMax > 0) (((v ushr pBShift) and pBMax) * 255 / pBMax) else 0
                px[i] = (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
            }
        }
        val bmp = working ?: return
        if (x + w <= bmp.width && y + h <= bmp.height) {
            bmp.setPixels(px, 0, w, x, y, w, h)
        }
    }

    private fun resize(w: Int, h: Int) {
        if (w == fbW && h == fbH) return
        fbW = w; fbH = h
        frameWidth = w; frameHeight = h
        val old = working
        working = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        if (old != null) {
            android.graphics.Canvas(working!!).drawBitmap(old, 0f, 0f, null)
        }
        pointerX = pointerX.coerceIn(0, w - 1)
        pointerY = pointerY.coerceIn(0, h - 1)
    }

    private fun publishFrame() {
        val bmp = working ?: return
        bitmap = bmp
        onFrame?.invoke()
    }

    private fun readColourMap() {
        val input = din ?: return
        input.readUnsignedByte()
        input.readUnsignedShort()
        val count = input.readUnsignedShort()
        repeat(count) { input.readUnsignedShort() }
    }

    private fun readCutText() {
        val input = din ?: return
        input.readUnsignedByte(); input.readUnsignedByte(); input.readUnsignedByte()
        val len = input.readInt()
        if (len > 0) input.readFully(ByteArray(len))
    }

    // ---- Input ----

    fun movePointerBy(dx: Float, dy: Float) {
        pointerX = (pointerX + dx.toInt()).coerceIn(0, (fbW - 1).coerceAtLeast(0))
        pointerY = (pointerY + dy.toInt()).coerceIn(0, (fbH - 1).coerceAtLeast(0))
        sendPointer()
    }

    fun setPointerAbsolute(x: Int, y: Int) {
        pointerX = x.coerceIn(0, (fbW - 1).coerceAtLeast(0))
        pointerY = y.coerceIn(0, (fbH - 1).coerceAtLeast(0))
        sendPointer()
    }

    fun mouseButton(buttonIndex: Int, down: Boolean) {
        val bit = 1 shl buttonIndex
        buttonMask = if (down) buttonMask or bit else buttonMask and bit.inv()
        sendPointer()
    }

    private fun sendPointer() {
        val mask = buttonMask
        val px = pointerX
        val py = pointerY
        writer.execute {
            val out = dout ?: return@execute
            try {
                synchronized(out) {
                    out.writeByte(5)
                    out.writeByte(mask)
                    out.writeShort(px)
                    out.writeShort(py)
                    out.flush()
                }
            } catch (_: Exception) {
            }
        }
    }

    fun sendKey(keysym: Int, down: Boolean) {
        writer.execute {
            val out = dout ?: return@execute
            try {
                synchronized(out) {
                    out.writeByte(4)
                    out.writeByte(if (down) 1 else 0)
                    out.writeShort(0)
                    out.writeInt(keysym)
                    out.flush()
                }
            } catch (_: Exception) {
            }
        }
    }
}