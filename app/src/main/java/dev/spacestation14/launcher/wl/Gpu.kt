package dev.spacestation14.launcher.wl

/**
 * When true the compositor stops reading guest dma-buf buffers on the CPU and
 * lets the GL renderer (cpp/wlgl.c) import them zero-copy. Only dma-buf planes
 * that the driver confirms as importable ([DmabufBuffer.gpuImportable]) skip the
 * CPU copy; everything else keeps the wl_shm style path.
 */
@Volatile
var gpuCompositionEnabled = false
