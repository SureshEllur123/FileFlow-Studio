package com.fileflow.studio.ai

/**
 * Callback invoked by native C++ tile loop after each tile completes.
 * Return false to abort inference cleanly.
 */
fun interface TileProgressCallback {
    fun onTileProgress(completedTiles: Int, totalTiles: Int): Boolean
}

/**
 * JNI bridge for Real-ESRGAN NCNN native inference (Vulkan GPU with CPU fallback).
 *
 * The C++/CMake build lives at app/src/main/cpp/ (CMakeLists.txt & ncnn_bridge.cpp).
 * app/build.gradle.kts automatically enables externalNativeBuild whenever the NCNN
 * Android Vulkan SDK is present at app/src/main/cpp/ncnn-android-vulkan/ (fetched
 * automatically by GitHub Actions CI or locally via script/manual extract).
 *
 * Never fakes neural output when libfileflow_ncnn.so is absent.
 */
object NcnnUpscalerBridge {
    const val LIB_NAME = "fileflow_ncnn"
    const val DEFAULT_TILE_SIZE = 200
    const val DEFAULT_PREPADDING = 10

    val isNativeLibraryLoaded: Boolean by lazy {
        runCatching {
            System.loadLibrary(LIB_NAME)
            true
        }.getOrDefault(false)
    }

    val nativeStatusSummary: String
        get() = if (isNativeLibraryLoaded) {
            "NCNN native engine loaded (Vulkan GPU with CPU fallback)"
        } else {
            "NCNN native library not compiled in this build environment (NDK/CMake unavailable)"
        }

    external fun nativeInitModel(paramPath: String, binPath: String, scale: Int, useVulkan: Boolean): Long

    external fun nativeUpscaleArgb(
        handle: Long,
        inputPixels: IntArray,
        width: Int,
        height: Int,
        tileSize: Int,
        tilePad: Int,
        callback: TileProgressCallback?,
    ): IntArray?

    external fun nativeReleaseModel(handle: Long)
}
