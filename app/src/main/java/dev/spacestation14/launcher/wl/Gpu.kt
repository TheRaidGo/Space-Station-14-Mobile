package dev.spacestation14.launcher.wl

/**
 * When true the compositor stops reading guest dma-buf buffers on the CPU and
 * lets the GL renderer (cpp/wlgl.c) import them zero-copy. Only dma-buf planes
 * that the driver confirms as importable ([DmabufBuffer.gpuImportable]) skip the
 * CPU copy; everything else keeps the wl_shm style path.
 */
@Volatile
var gpuCompositionEnabled = false

/**
 * True only while a real EGL/GLES renderer is attached. [Surface.upload] then lets
 * wl_shm buffers be uploaded straight from the guest pool by wlgl.c instead of
 * copying/swizzling every frame into a PixelStore on the CPU.
 */
@Volatile
var gpuCompositionActive = false
