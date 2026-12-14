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
        val platform = listOfNotNull(
            getprop("ro.board.platform"),
            getprop("ro.hardware"),
            getprop("ro.hardware.egl"),
            getprop("ro.soc.manufacturer"),
            getprop("ro.soc.model"),
            Build.HARDWARE,
            Build.BOARD,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else null,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MANUFACTURER else null
        ).joinToString(" ").lowercase()

        val renderer = firstNonBlank(
            "/proc/gpuinfo",
            "/sys/kernel/gpu/gpu_model",
            "/sys/class/kgsl/kgsl-3d0/gpu_model"
        )

        val hasKgsl = File("/dev/kgsl-3d0").exists() ||
            File("/sys/class/kgsl/kgsl-3d0").exists()
        val hasAdreno = hasKgsl ||
            platform.contains("qcom") || platform.contains("adreno") ||
            platform.contains("sm8") || platform.contains("msm") ||
            platform.contains("qualcomm") || platform.contains("snapdragon")
        val hasMali = File("/sys/class/misc/mali0").exists() ||
            File("/sys/class/mali").exists() ||
            platform.contains("mali") || platform.contains("mediatek") ||
            platform.contains("helio") || platform.contains("dimensity") ||
            Regex("(^|[^a-z])mt\\d{4}").containsMatchIn(platform) ||
            platform.contains("exynos") || platform.contains("tensor") ||
            platform.contains("gs101") || platform.contains("gs2")
        val hasPowerVr = File("/dev/pvrsrvkm").exists() ||
            platform.contains("powervr") || platform.contains("imagination") ||
            platform.contains("rogue") || platform.contains("pvr")

        // Turnip supports Adreno 6xx and newer; older Adreno falls back to llvmpipe.
        val adrenoModel = adrenoModelNumber(renderer)

        return when {
            hasAdreno && (adrenoModel == null || adrenoModel >= 600) ->
                GpuInfo("Adreno", renderer, GpuDriver.TURNIP_ZINK)

            hasAdreno ->
                GpuInfo("Adreno ${adrenoModel ?: ""}".trim() + " (unsupported)", renderer, GpuDriver.SOFTWARE)

            hasMali -> GpuInfo("Mali", renderer, GpuDriver.PANVK_ZINK)

            hasPowerVr -> GpuInfo("PowerVR", renderer, GpuDriver.SOFTWARE)

            else -> GpuInfo("Unknown", renderer, GpuDriver.SOFTWARE)
        }
    }

    private fun adrenoModelNumber(renderer: String?): Int? {
        if (renderer.isNullOrBlank()) return null
        val named = Regex("(?i)adreno\\D*(\\d{3})").find(renderer)
        val token = named ?: Regex("(?<!\\d)(\\d{3})(?!\\d)").find(renderer.trim())
        return token?.groupValues?.get(1)?.toIntOrNull()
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