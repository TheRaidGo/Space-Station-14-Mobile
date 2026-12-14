package dev.spacestation14.launcher.linux

import android.os.Build
import java.io.File

enum class GpuDriver { TURNIP_ZINK, PANVK_ZINK, SOFTWARE }

data class GpuInfo(
    val vendor: String,
    val renderer: String?,
    val driver: GpuDriver
)

object GpuDetector {

    fun detect(): GpuInfo {
        val hardware = listOfNotNull(
            getprop("ro.hardware"),
            getprop("ro.board.platform"),
            getprop("ro.hardware.egl"),
            getprop("ro.soc.manufacturer"),
            getprop("ro.soc.model"),
            Build.HARDWARE,
            Build.BOARD
        ).joinToString(" ").lowercase()

        val hasAdreno = File("/dev/kgsl-3d0").exists() ||
            File("/sys/class/kgsl/kgsl-3d0").exists() ||
            hardware.contains("qcom") || hardware.contains("adreno") ||
            hardware.contains("sm8") || hardware.contains("msm")
        val hasMali = File("/sys/class/misc/mali0").exists() ||
            File("/sys/class/mali").exists() ||
            hardware.contains("mali") || hardware.contains("mt") ||
            hardware.contains("exynos") || hardware.contains("tensor")

        val renderer = firstNonBlank(
            "/proc/gpuinfo",
            "/sys/kernel/gpu/gpu_model",
            "/sys/class/kgsl/kgsl-3d0/gpu_model"
        )

        return when {
            hasAdreno -> GpuInfo("Adreno", renderer, GpuDriver.TURNIP_ZINK)
            hasMali -> GpuInfo("Mali", renderer, GpuDriver.PANVK_ZINK)
            else -> GpuInfo("Unknown", renderer, GpuDriver.SOFTWARE)
        }
    }

    private fun getprop(name: String): String? = runCatching {
        val process = ProcessBuilder("getprop", name).redirectErrorStream(true).start()
        val value = process.inputStream.bufferedReader().readText().trim()
        process.waitFor()
        value.ifBlank { null }
    }.getOrNull()

    private fun firstNonBlank(vararg paths: String): String? {
        for (path in paths) {
            runCatching {
                val file = File(path)
                if (file.exists()) {
                    val text = file.readText().trim()
                    if (text.isNotBlank()) return text
                }
            }
        }
        return null
    }
}