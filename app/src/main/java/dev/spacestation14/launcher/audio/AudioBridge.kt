package dev.spacestation14.launcher.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import java.io.File
import java.io.FileInputStream

/**
 * Plays the raw PCM written by the guest's PulseAudio pipe-sink. The guest
 * cannot open /dev/snd, so audio is handed over as a FIFO of s16le stereo frames
 * which we forward to an [AudioTrack].
 */
class AudioBridge(private val fifo: File) {

    @Volatile private var running = false
    @Volatile private var track: AudioTrack? = null
    @Volatile private var input: FileInputStream? = null
    @Volatile private var worker: Thread? = null

    fun start() {
        if (running) return
        running = true
        worker = Thread({ loop() }, "ss14-audio").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        // Release the AudioTrack right away; a blocked FIFO read must not keep the track
        // alive after the game window is closed.
        val activeTrack = track
        track = null
        runCatching { activeTrack?.pause() }
        runCatching { activeTrack?.flush() }
        runCatching { activeTrack?.stop() }
        runCatching { activeTrack?.release() }
        val activeInput = input
        input = null
        runCatching { activeInput?.close() }
        worker?.interrupt()
        worker = null
    }

    private fun loop() {
        var localTrack: AudioTrack? = null
        try {
            var waited = 0
            while (running && !fifo.exists() && waited < 300) {
                Thread.sleep(100)
                waited++
            }
            if (!fifo.exists()) {
                Log.w(TAG, "audio fifo not found: $fifo")
                return
            }

            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            // A generous buffer absorbs the client's frame-time jitter under proot.
            val target = SAMPLE_RATE * FRAME_BYTES / 10
            val bufSize = maxOf(minBuf, target)
            val t = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(bufSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            localTrack = t
            track = t
            if (!running) return
            t.play()

            val stream = FileInputStream(fifo)
            input = stream
            stream.use { source ->
                val buf = ByteArray(SAMPLE_RATE * FRAME_BYTES / 50)
                while (running) {
                    val n = source.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    if (!running) break
                    var off = 0
                    while (off < n && running) {
                        val w = t.write(buf, off, n - off, AudioTrack.WRITE_BLOCKING)
                        if (w <= 0) {
                            Thread.sleep(5)
                        } else {
                            off += w
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "audio bridge stopped: ${e.message}")
        } finally {
            if (track === localTrack) track = null
            input = null
            runCatching { localTrack?.stop() }
            runCatching { localTrack?.release() }
        }
    }

    private companion object {
        const val TAG = "SS14Audio"
        const val SAMPLE_RATE = 48000
        const val FRAME_BYTES = 4
    }
}