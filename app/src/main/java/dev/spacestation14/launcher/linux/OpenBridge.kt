package dev.spacestation14.launcher.linux

import android.system.Os
import android.util.Log
import java.io.File
import kotlin.concurrent.thread

/**
 * `xdg-open` for the Linux guest: the Robust client writes a URL to a FIFO in the
 * shared runtime dir, and we hand it to Android's browser with ACTION_VIEW.
 */
class OpenBridge(
    private val tmpDir: File,
    private val rootfsDir: File,
    private val onOpenUrl: (String) -> Unit,
) {
    private val fifo = File(tmpDir, "open.fifo")
    private val guestFifo = "/tmp/${fifo.name}"

    @Volatile
    private var started = false

    fun start() {
        if (started) return
        started = true
        // Directory setup and the xdg-open shim do file IO, so they run on the bridge thread
        // instead of blocking Application.onCreate.
        thread(name = "open-bridge", isDaemon = true) {
            runCatching {
                tmpDir.mkdirs()
                fifo.delete()
                installShim(rootfsDir)
            }
            while (true) {
                try {
                    if (!fifo.exists()) Os.mkfifo(fifo.path, "600".toInt(8))
                    // One writer per URL; reopen for the next one.
                    fifo.bufferedReader().useLines { lines -> lines.forEach(::open) }
                } catch (e: Exception) {
                    Log.w(TAG, "bridge failed; retrying", e)
                    Thread.sleep(1000)
                }
            }
        }
    }

    private fun open(target: String) {
        val url = target.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        // Never open silently: the UI asks the user first.
        onOpenUrl(url)
    }

    private fun installShim(rootfsDir: File) {
        runCatching {
            val bin = File(rootfsDir, "usr/local/bin")
            bin.mkdirs()
            val shim = File(bin, "xdg-open")
            shim.writeText(
                "#!/bin/sh\n" +
                    "# SS14 Mobile: open URLs in Android's browser (see OpenBridge.kt)\n" +
                    "timeout 2 sh -c 'printf \"%s\\n\" \"\$1\" > $guestFifo' sh \"\$1\"\n"
            )
            shim.setExecutable(true, false)
            val www = File(bin, "x-www-browser")
            www.writeText("#!/bin/sh\nexec xdg-open \"\$@\"\n")
            www.setExecutable(true, false)
        }.onFailure { Log.w(TAG, "could not install xdg-open shim", it) }
    }

    private companion object {
        const val TAG = "SS14Open"
    }
}