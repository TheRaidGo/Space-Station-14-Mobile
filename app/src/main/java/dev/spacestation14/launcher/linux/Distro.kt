package dev.spacestation14.launcher.linux

enum class PackageManager { APT }

enum class DistroKind(
    val displayName: String,
    val url: String,
    val approxSizeMb: Int,
    val approxInstalledSizeMb: Int,
    val packageManager: PackageManager
) {
    UBUNTU_2404_MINIMAL(
        displayName = "Ubuntu 24.04 minimal",
        url = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.3-base-arm64.tar.gz",
        approxSizeMb = 29,
        approxInstalledSizeMb = 640,
        packageManager = PackageManager.APT
    ),
    UBUNTU_2404(
        displayName = "Ubuntu 24.04",
        url = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.3-base-arm64.tar.gz",
        approxSizeMb = 29,
        approxInstalledSizeMb = 755,
        packageManager = PackageManager.APT
    )
}

val DEFAULT_DISTRO: DistroKind = DistroKind.UBUNTU_2404_MINIMAL

/**
 * New installs default to minimal, while an existing rootfs keeps the distribution it was
 * installed with unless the user explicitly picked another one.
 */
fun resolveDistro(preferred: DistroKind?, installedName: String?): DistroKind {
    if (preferred != null) return preferred
    if (!installedName.isNullOrBlank()) {
        DistroKind.entries.firstOrNull { it.name == installedName }?.let { return it }
    }
    return DEFAULT_DISTRO
}

val APT_PACKAGES = listOf(
    "ca-certificates", "curl", "wget", "xz-utils", "gzip", "tar", "dpkg", "zstd",
    "libc6", "libstdc++6",
    "libsdl2-2.0-0", "libopenal1", "libpulse0", "libasound2t64",
    "libgl1", "libegl1", "libegl-mesa0", "libgles2", "libgl1-mesa-dri",
    "libvulkan1", "mesa-vulkan-drivers", "vulkan-tools", "mesa-utils", "libgbm1", "libdrm2",
    "libxkbcommon0", "libdbus-1-3", "libudev1",
    "libdecor-0-0", "libwayland-client0", "libwayland-cursor0", "libwayland-egl1",
    "libpipewire-0.3-0t64", "libsndio7.0", "libayatana-appindicator3-1",
    "libfreetype6", "libfontconfig1", "fontconfig", "fonts-dejavu-core",
    "libzstd1", "procps", "libsodium23", "libsodium-dev", "libxkbcommon-tools", "xkb-data",
    "libexpat1", "libglvnd0", "pulseaudio",
    "libxfixes3", "libxss1", "libxcb-keysyms1", "spirv-tools",
    "libx11-xcb1", "libxcb-dri3-0", "libxcb-present0", "libxcb-sync1",
    "libxcb-randr0", "libxcb-shm0", "libxcb-xfixes0", "libxshmfence1"
)

/**
 * Trimmed package set: drops wget/legacy SDL2 and the system Mesa Vulkan drivers (the launcher
 * ships its own Turnip/PanVK/Zink stack), while keeping the SDL3/audio/font fallback libraries.
 */
val APT_PACKAGES_MINIMAL = listOf(
    "ca-certificates", "curl", "xz-utils", "gzip", "tar", "zstd", "procps",
    "libc6", "libstdc++6", "libexpat1", "libzstd1",
    "libopenal1", "libpulse0", "libasound2t64", "pulseaudio",
    "libgl1", "libegl1", "libegl-mesa0", "libgles2", "libgl1-mesa-dri", "libglvnd0",
    "libvulkan1", "libgbm1", "libdrm2",
    "libxkbcommon0", "libxkbcommon-tools", "xkb-data",
    "libdbus-1-3", "libudev1",
    "libdecor-0-0", "libwayland-client0", "libwayland-cursor0", "libwayland-egl1",
    "libpipewire-0.3-0t64", "libsndio7.0", "libayatana-appindicator3-1",
    "libfreetype6", "libfontconfig1", "fontconfig", "fonts-dejavu-core",
    "libsodium23", "libsodium-dev",
    "libxfixes3", "libxss1", "libxcb-keysyms1", "spirv-tools",
    "libx11-xcb1", "libxcb-dri3-0", "libxcb-present0", "libxcb-sync1",
    "libxcb-randr0", "libxcb-shm0", "libxcb-xfixes0", "libxshmfence1",
    "mesa-utils", "vulkan-tools"
)
