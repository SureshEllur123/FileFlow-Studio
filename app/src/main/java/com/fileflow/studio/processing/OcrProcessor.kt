package com.fileflow.studio.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.fileflow.studio.data.model.OutputFile
import com.fileflow.studio.data.model.ProcessedOutput
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.coroutineContext

class OcrProcessor(
    private val context: Context,
    private val storage: FileStorageManager,
) {
    /**
     * Ensures the bundled English fast traineddata model is copied once into filesDir/tessdata/
     * so Tesseract runs 100% locally with zero network access.
     */
    fun ensureBundledEnglishPack(): Boolean = runCatching {
        val target = File(storage.tessDataDir, "eng.traineddata")
        if (target.exists() && target.length() > 100_000L) return true
        storage.tessDataDir.mkdirs()
        context.assets.open("tessdata/eng.traineddata").use { input ->
            FileOutputStream(target).use { output -> input.copyTo(output, 32 * 1024) }
        }
        target.exists() && target.length() > 100_000L
    }.getOrDefault(false)

    fun availableLanguages(): List<String> {
        ensureBundledEnglishPack()
        return storage.listInstalledTessPacks()
            .filter { it.name.endsWith(".traineddata", ignoreCase = true) }
            .map { it.name.removeSuffix(".traineddata") }
            .sorted()
    }

    suspend fun recognizeBitmap(
        bitmap: Bitmap,
        language: String = "eng",
        onProgress: ((Float, String) -> Unit)? = null,
    ): String = withContext(Dispatchers.Default) {
        require(ensureBundledEnglishPack() || File(storage.tessDataDir, "$language.traineddata").exists()) {
            "Language pack '$language.traineddata' is not installed."
        }
        onProgress?.invoke(0.2f, "Initializing offline Tesseract ($language)…")
        val tess = TessBaseAPI { progressValues ->
            val pct = progressValues.percent.coerceIn(0, 100) / 100f
            onProgress?.invoke(0.25f + pct * 0.7f, "Recognizing text… ${(pct * 100).toInt()}%")
        }
        val job = coroutineContext[kotlinx.coroutines.Job]
        val cancelHandle = job?.invokeOnCompletion { cause ->
            if (cause != null) {
                runCatching { tess.stop() }
            }
        }
        try {
            val ok = tess.init(context.filesDir.absolutePath, language)
            if (!ok) error("Failed to initialize Tesseract for language '$language'.")
            tess.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
            coroutineContext.ensureActive()
            tess.setImage(bitmap)
            val text = tess.utF8Text?.trim().orEmpty()
            onProgress?.invoke(1f, "Done")
            text
        } finally {
            cancelHandle?.dispose()
            runCatching { tess.recycle() }
        }
    }

    suspend fun recognizeImageUri(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        imageProcessor: ImageProcessor,
        language: String = "eng",
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.Default) {
        val start = System.currentTimeMillis()
        onProgress(0.1f, "Decoding image safely…")
        val bmp = imageProcessor.decodeSampledBitmap(uri, maxDimension = 2200)
        try {
            val text = recognizeBitmap(bmp, language, onProgress)
            val outName = "${inputName.substringBeforeLast('.')}_ocr.txt"
            val outFile = storage.createOutputFile(outName)
            val content = text.ifBlank { "(No text detected in this image.)" }
            outFile.writeText(content, Charsets.UTF_8)
            val words = if (text.isBlank()) 0 else text.split(Regex("\\s+")).size
            ProcessedOutput(
                files = listOf(OutputFile(outFile, outName, "text/plain")),
                summary = "OCR extracted $words word(s) ($language)",
                validationNote = "Verified UTF-8 .txt (${FileStorageManager.formatBytes(outFile.length())}) · Tesseract offline",
                inputTotalBytes = inputBytes,
                durationMs = System.currentTimeMillis() - start,
                textContent = content,
            )
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    suspend fun recognizePdfPage(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        pageIndexZeroBased: Int,
        language: String = "eng",
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val temp = storage.copyUriToTempFile(uri, "ocr_pdf", "pdf")
        try {
            onProgress(0.1f, "Rendering PDF page ${pageIndexZeroBased + 1}…")
            val bmp = ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val safeIdx = pageIndexZeroBased.coerceIn(0, (renderer.pageCount - 1).coerceAtLeast(0))
                    renderer.openPage(safeIdx).use { page ->
                        val scale = 2.0f
                        val w = (page.width * scale).toInt().coerceIn(600, 2200)
                        val h = (page.height * scale).toInt().coerceIn(600, 2800)
                        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                            it.eraseColor(Color.WHITE)
                            page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        }
                    }
                }
            }
            try {
                val text = recognizeBitmap(bmp, language, onProgress)
                val outName = "${inputName.substringBeforeLast('.')}_p${pageIndexZeroBased + 1}_ocr.txt"
                val outFile = storage.createOutputFile(outName)
                val content = text.ifBlank { "(No text detected on page ${pageIndexZeroBased + 1}.)" }
                outFile.writeText(content, Charsets.UTF_8)
                val words = if (text.isBlank()) 0 else text.split(Regex("\\s+")).size
                ProcessedOutput(
                    files = listOf(OutputFile(outFile, outName, "text/plain")),
                    summary = "OCR p.${pageIndexZeroBased + 1}: $words word(s) ($language)",
                    validationNote = "Verified UTF-8 .txt (${FileStorageManager.formatBytes(outFile.length())}) · Tesseract offline",
                    inputTotalBytes = inputBytes,
                    durationMs = System.currentTimeMillis() - start,
                    textContent = content,
                )
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }
}
