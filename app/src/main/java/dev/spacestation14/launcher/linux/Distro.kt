package dev.spacestation14.launcher.linux

enum class PackageManager { APT }

enum class DistroKind(
    val displayName: String,
    val url: String,
    val approxSizeMb: Int,
    val packageManager: PackageManager
) {
    UBUNTU_2404(
        displayName = "Ubuntu 24.04 (лёгкий)",
        url = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.3-base-arm64.tar.gz",
        approxSizeMb = 30,
        packageManager = PackageManager.APT
    )
}

val APT_PACKAGES = listOf(
    "ca-certificates", "curl", "wget", "xz-utils", "gzip", "tar", "dpkg", "zstd",
    "libc6", "libstdc++6",
    "libsdl2-2.0-0", "libopenal1", "libpulse0", "libasound2t64",
    "libgl1", "libglx-mesa0", "libegl1", "libegl-mesa0", "libgles2", "libgl1-mesa-dri",
    "libvulkan1", "mesa-vulkan-drivers", "vulkan-tools", "libgbm1", "libdrm2",
    "libx11-6", "libxext6", "libxrender1", "libxi6", "libxcursor1", "libxrandr2",
    "libxfixes3", "libxss1", "libxkbcommon0", "libdbus-1-3", "libudev1", "xvfb", "x11vnc",
    "libdecor-0-0", "libwayland-client0", "libwayland-cursor0", "libwayland-egl1",
    "libpipewire-0.3-0t64", "libsndio7.0", "libayatana-appindicator3-1",
    "libfreetype6", "libfontconfig1", "fontconfig", "fonts-dejavu-core",
    "libice6", "libsm6", "libzstd1", "procps", "libsodium23", "libsodium-dev", "libxkbcommon-tools", "xkb-data",
    "libxcb1", "libx11-xcb1", "libxcb-dri3-0", "libxcb-present0", "libxcb-xfixes0", "libxcb-sync1",
    "libxcb-randr0", "libxcb-shm0", "libxshmfence1", "libexpat1", "libglvnd0", "pulseaudio"
)