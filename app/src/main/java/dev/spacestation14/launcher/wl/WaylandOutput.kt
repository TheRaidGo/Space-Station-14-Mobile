package dev.spacestation14.launcher.wl

/**
 * Internal render size for the game. The value is taken verbatim from the
 * "WxH" setting so the client keeps its own aspect ratio; the compositor then
 * centres it inside the Android surface, leaving equal black bars on the sides.
 */
object WaylandOutput {

    fun sizeOf(resolution: String, native: Pair<Int, Int>? = null): Pair<Int, Int> {
        if (resolution == "native") {
            val w = native?.first?.takeIf { it in 160..7680 }
            val h = native?.second?.takeIf { it in 120..4320 }
            if (w != null && h != null) return w to h
            return 960 to 540
        }
        val parts = resolution.split("x")
        val w = parts.getOrNull(0)?.toIntOrNull()?.takeIf { it in 160..7680 }
        val h = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 120..4320 }
        return if (w != null && h != null) w to h else 960 to 540
    }
}