package dev.spacestation14.launcher.launch

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Rolling on-disk log of everything the launcher prints, so past sessions stay reviewable and
 * copyable. Kept under a size cap; the oldest half is dropped when it grows too large.
 */
class LogArchive(private val dir: File) {
    private val file = File(dir, "launcher.log")
    private val stamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
    private val lock = Any()

    fun append(line: String) {
        synchronized(lock) {
            runCatching {
                dir.mkdirs()
                if (file.length() > MAX_BYTES) trimLocked()
                file.appendText(stamp.format(Date()) + "  " + line + "\n")
            }
        }
    }

    private fun trimLocked() {
        val text = file.readText()
        val from = (text.length - KEEP_BYTES).coerceAtLeast(0)
        val newline = text.indexOf('\n', from)
        val cut = if (newline >= 0) newline + 1 else from
        file.writeText(text.substring(cut))
    }

    fun read(): String = runCatching { if (file.exists()) file.readText() else "" }.getOrDefault("")

    fun clear() {
        synchronized(lock) { runCatching { file.delete() } }
    }

    private companion object {
        const val MAX_BYTES = 2L * 1024 * 1024
        const val KEEP_BYTES = 1024 * 1024
    }
}
