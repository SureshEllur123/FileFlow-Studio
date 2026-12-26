package com.fileflow.studio.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.fileflow.studio.data.model.OutputFile
import com.fileflow.studio.data.model.ProcessedOutput
import com.fileflow.studio.processing.FileStorageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.FileOutputStream

class NativeEngineUnavailableException(message: String) : Exception(message)

/**
 * Offline Real-ESRGAN NCNN super-resolution engine orchestrator.
 * - Strictly refuses to simulate AI output with bicubic resizing.
 * - Honestly distinguishes true native 2x (realesr-animevideov3-x2) from
 *   4x model output saved at 2x size (realesrgan-x4plus / x4plus-anime / animevideov3-x4).
 */
class UpscalerEngine(
    private val context: Context,
    private val storage: FileStorageManager,
    private val modelManager: AiModelManager,
) {
    val isNativeReady: Boolean get() = NcnnUpscalerBridge.isNativeLibraryLoaded

    suspend fun upscaleImage(
        inputUri: Uri,
        inputDisplayName: String,
        inputSizeBytes: Long,
        spec: AiModelSpec,
        outputScale: Int,
        preferVulkan: Boolean = true,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.Default) {
        require(outputScale == 2 || outputScale == 4) { "Supported output scales are 2x and 4x." }
        val nativeScale = spec.nativeScale
        require(outputScale <= nativeScale) { "${spec.name} is a native ${nativeScale}x model and cannot upscale to ${outputScale}x." }

        val startMs = System.currentTimeMillis()
        onProgress(0.05f, "Checking local model files…")

        val installedDir = modelManager.installedDirectoryFor(spec.id)
            ?: throw IllegalStateException("${spec.name} is not installed yet. Download it first.")

        val paramFile = installedDir.walkTopDown().firstOrNull { it.isFile && it.extension.equals("param", true) }
        val binFile = installedDir.walkTopDown().firstOrNull { it.isFile && it.extension.equals("bin", true) }
        if (paramFile == null || binFile == null) {
            throw IllegalStateException("Installed model directory is missing .param or .bin weights.")
        }

        if (!NcnnUpscalerBridge.isNativeLibraryLoaded) {
            throw NativeEngineUnavailableException(
                "This APK was built without the native NCNN library (libfileflow_ncnn.so) because NDK/CMake were unavailable in the build environment. " +
                    "Build via GitHub Actions CI or locally with Android NDK + CMake + ncnn-20240820-android-vulkan.zip to run real neural inference. " +
                    "FileFlow Studio never fakes AI upscaling."
            )
        }

        currentCoroutineContext().ensureActive()
        onProgress(0.10f, "Decoding source image…")
        val inputBmp = context.contentResolver.openInputStream(inputUri)?.use { stream ->
            BitmapFactory.decodeStream(stream)
        } ?: throw IllegalStateException("Could not decode the selected image.")

        val w = inputBmp.width
        val h = inputBmp.height
        val useVulkan = preferVulkan && modelManager.deviceCapabilities.hasVulkanSupport
        val backend = if (useVulkan) "Vulkan GPU" else "CPU fallback"
        var handle = 0L
        var nativeOutBmp: Bitmap? = null
        var finalOutBmp: Bitmap? = null

        try {
            onProgress(0.15f, "Loading ${spec.name} ($backend)…")
            handle = NcnnUpscalerBridge.nativeInitModel(paramFile.absolutePath, binFile.absolutePath, nativeScale, useVulkan)
            if (handle == 0L) {
                throw IllegalStateException("Failed to initialize NCNN model from ${paramFile.name}.")
            }

            currentCoroutineContext().ensureActive()
            val inputPixels = IntArray(w * h)
            inputBmp.getPixels(inputPixels, 0, w, 0, 0, w, h)

            val jobContext = currentCoroutineContext()
            val callback = TileProgressCallback { done, total ->
                val ratio = if (total > 0) done.toFloat() / total.toFloat() else 0f
                val progress = 0.18f + (ratio * 0.67f)
                onProgress(progress, "Upscaling tile $done / $total ($backend)…")
                jobContext.isActive
            }

            val outputPixels = NcnnUpscalerBridge.nativeUpscaleArgb(
                handle = handle,
                inputPixels = inputPixels,
                width = w,
                height = h,
                tileSize = NcnnUpscalerBridge.DEFAULT_TILE_SIZE,
                tilePad = NcnnUpscalerBridge.DEFAULT_PREPADDING,
                callback = callback,
            )

            jobContext.ensureActive()
            if (outputPixels == null) {
                throw IllegalStateException("Native NCNN inference failed or was cancelled.")
            }

            val nativeW = w * nativeScale
            val nativeH = h * nativeScale
            nativeOutBmp = Bitmap.createBitmap(outputPixels, nativeW, nativeH, Bitmap.Config.ARGB_8888)

            finalOutBmp = if (outputScale < nativeScale) {
                onProgress(0.88f, "Downscaling ${nativeScale}x AI output to ${outputScale}x…")
                val targetW = w * outputScale
                val targetH = h * outputScale
                Bitmap.createScaledBitmap(nativeOutBmp, targetW, targetH, true)
            } else {
                nativeOutBmp
            }

            currentCoroutineContext().ensureActive()
            onProgress(0.92f, "Saving PNG locally…")
            val baseName = inputDisplayName.substringBeforeLast('.').ifBlank { "image" }
            val outName = "${baseName}_${spec.id}_${outputScale}x.png"
            val outFile = storage.createOutputFile(outName)
            FileOutputStream(outFile).use { fos ->
                finalOutBmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }

            val elapsed = System.currentTimeMillis() - startMs
            val outW = finalOutBmp.width
            val outH = finalOutBmp.height
            val scaleNote = if (outputScale < nativeScale) {
                "${nativeScale}x model, saved at ${outputScale}x size"
            } else {
                "native ${nativeScale}x model"
            }

            onProgress(1f, "Done")
            ProcessedOutput(
                files = listOf(
                    OutputFile(
                        file = outFile,
                        displayName = outName,
                        mimeType = "image/png",
                        sizeBytes = outFile.length(),
                    )
                ),
                summary = "${w}x${h} -> ${outW}x${outH} (${spec.name}, $scaleNote)",
                validationNote = "Processed 100% offline via Real-ESRGAN NCNN ($backend · prepadding ${NcnnUpscalerBridge.DEFAULT_PREPADDING}px).",
                inputTotalBytes = inputSizeBytes,
                durationMs = elapsed,
            )
        } catch (ce: CancellationException) {
            throw ce
        } finally {
            if (handle != 0L) NcnnUpscalerBridge.nativeReleaseModel(handle)
            if (finalOutBmp != null && finalOutBmp !== nativeOutBmp) finalOutBmp.recycle()
            nativeOutBmp?.recycle()
            inputBmp.recycle()
        }
    }
}
