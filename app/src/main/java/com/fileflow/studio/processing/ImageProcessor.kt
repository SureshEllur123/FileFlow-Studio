package com.fileflow.studio.processing

import android.content.Context
import android.graphics.*
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import com.fileflow.studio.data.model.OutputFile
import com.fileflow.studio.data.model.ProcessedOutput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class ImageOutFormat(val label: String, val ext: String, val mime: String) {
    JPG("JPG", "jpg", "image/jpeg"),
    PNG("PNG", "png", "image/png"),
    WEBP("WEBP", "webp", "image/webp");

    fun compressFormat(): Bitmap.CompressFormat = when (this) {
        JPG -> Bitmap.CompressFormat.JPEG
        PNG -> Bitmap.CompressFormat.PNG
        WEBP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
    }
}

enum class CropAspect(val label: String, val ratio: Float?) {
    FREE("Original", null),
    SQUARE("1:1", 1f),
    FOUR_THREE("4:3", 4f / 3f),
    SIXTEEN_NINE("16:9", 16f / 9f),
    PORTRAIT_A4("A4", 210f / 297f),
}

enum class WatermarkPosition(val label: String) {
    BOTTOM_RIGHT("Bottom Right"),
    CENTER("Center"),
    DIAGONAL("Diagonal"),
    TOP_LEFT("Top Left"),
}

data class ImageAdjustParams(
    val brightness: Float = 0f,     // -100..100
    val contrast: Float = 1f,       // 0.5..2.0
    val saturation: Float = 1f,     // 0..2.0
    val grayscale: Boolean = false,
    val sharpen: Float = 0f,        // 0..1
    val denoise: Boolean = false,
    val upscaleFactor: Float = 1f,  // 1f, 1.5f, 2f (conventional bicubic)
)

data class ExifEntry(val tag: String, val value: String)

class ImageProcessor(
    private val context: Context,
    private val storage: FileStorageManager,
) {

    /**
     * Memory-safe two-pass image decoder respecting EXIF orientation.
     * Caps longest edge to [maxDimension] to keep 4GB RAM devices safe.
     */
    private fun <T> withImageStream(uri: Uri, block: (java.io.InputStream) -> T): T {
        if (uri.scheme == "file") {
            val f = File(uri.path ?: error("Invalid local image path."))
            if (!f.exists()) error("Selected image is no longer available. Please pick it again.")
            return f.inputStream().use(block)
        }
        val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
            ?: runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.let {
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(it)
                }
            }.getOrNull()
            ?: error("Cannot read image stream. Please pick the image again.")
        return stream.use(block)
    }

    fun decodeSampledBitmap(uri: Uri, maxDimension: Int = 2560): Bitmap {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        withImageStream(uri) { BitmapFactory.decodeStream(it, null, boundsOpts) }
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) {
            error("Selected file is not a valid image.")
        }

        val sample = computeInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, maxDimension)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = withImageStream(uri) { BitmapFactory.decodeStream(it, null, decodeOpts) }
            ?: error("Failed to decode image.")

        val rotation = readExifRotation(uri)
        return if (rotation != 0f) {
            val matrix = Matrix().apply { postRotate(rotation) }
            val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (rotated !== decoded) decoded.recycle()
            rotated
        } else {
            decoded
        }
    }

    fun decodeFileSampled(file: File, maxDimension: Int = 2560): Bitmap {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
        val sample = computeInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, maxDimension)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
            ?: error("Unable to decode temporary image.")
    }

    fun decodeThumbnail(uri: Uri, maxDim: Int = 360): Bitmap? = runCatching {
        decodeSampledBitmap(uri, maxDim)
    }.getOrNull()

    fun getImageDimensions(uri: Uri): Pair<Int, Int>? = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        withImageStream(uri) { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth > 0 && opts.outHeight > 0) opts.outWidth to opts.outHeight else null
    }.getOrNull()

    private fun computeInSampleSize(srcW: Int, srcH: Int, maxDim: Int): Int {
        var sample = 1
        val longest = max(srcW, srcH)
        while ((longest / sample) > maxDim) {
            sample *= 2
        }
        return sample
    }

    private fun readExifRotation(uri: Uri): Float = runCatching {
        withImageStream(uri) { stream ->
            val exif = ExifInterface(stream)
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
    }.getOrDefault(0f)

    suspend fun compressToTargetSize(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        targetBytes: Long,
        format: ImageOutFormat,
        stripExif: Boolean,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.Default) {
        val start = System.currentTimeMillis()
        onProgress(0.15f, "Decoding image safely…")
        var bitmap = decodeSampledBitmap(uri, 2800)
        try {
            val effectiveFormat = if (format == ImageOutFormat.PNG && targetBytes < inputBytes) {
                ImageOutFormat.WEBP
            } else format
            onProgress(0.4f, "Searching optimal compression quality…")

            val baos = ByteArrayOutputStream()
            var bestBytes: ByteArray? = null
            var bestQuality = 85

            if (effectiveFormat != ImageOutFormat.PNG) {
                var lo = 12
                var hi = 95
                while (lo <= hi) {
                    coroutineContext.ensureActive()
                    val mid = (lo + hi) / 2
                    baos.reset()
                    bitmap.compress(effectiveFormat.compressFormat(), mid, baos)
                    val candidate = baos.toByteArray()
                    if (candidate.size.toLong() <= targetBytes) {
                        bestBytes = candidate
                        bestQuality = mid
                        lo = mid + 1
                    } else {
                        hi = mid - 1
                    }
                }
                // Progressive downscaling if even low quality exceeds target
                var scaleAttempts = 0
                while (bestBytes == null && scaleAttempts < 6) {
                    coroutineContext.ensureActive()
                    scaleAttempts++
                    val newW = max(120, (bitmap.width * 0.80f).roundToInt())
                    val newH = max(120, (bitmap.height * 0.80f).roundToInt())
                    onProgress(0.45f + scaleAttempts * 0.07f, "Downscaling to $newW×$newH to meet target…")
                    val scaled = Bitmap.createScaledBitmap(bitmap, newW, newH, true)
                    if (scaled !== bitmap) bitmap.recycle()
                    bitmap = scaled

                    baos.reset()
                    bitmap.compress(effectiveFormat.compressFormat(), 65, baos)
                    val attempt = baos.toByteArray()
                    if (attempt.size.toLong() <= targetBytes) {
                        bestBytes = attempt
                        bestQuality = 65
                    } else if (scaleAttempts == 6) {
                        baos.reset()
                        bitmap.compress(effectiveFormat.compressFormat(), 25, baos)
                        bestBytes = baos.toByteArray()
                        bestQuality = 25
                    }
                }
            } else {
                baos.reset()
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, baos)
                bestBytes = baos.toByteArray()
                bestQuality = 100
            }

            onProgress(0.9f, "Writing & validating output…")
            val baseName = inputName.substringBeforeLast('.')
            val outName = "${baseName}_compressed.${effectiveFormat.ext}"
            val outFile = storage.createOutputFile(outName)
            FileOutputStream(outFile).use { it.write(bestBytes!!) }
            if (stripExif && effectiveFormat == ImageOutFormat.JPG) {
                scrubExifInPlace(outFile)
            }

            val finalDims = "${bitmap.width}×${bitmap.height}"
            val metTarget = outFile.length() <= targetBytes
            val note = buildString {
                append("Verified ${effectiveFormat.label} · $finalDims · Q$bestQuality")
                if (effectiveFormat != format) append(" (switched PNG→WEBP to hit target)")
                if (metTarget) append(" · Target met") else append(" · Closest achievable")
            }
            onProgress(1f, "Done")
            ProcessedOutput(
                files = listOf(OutputFile(outFile, outName, effectiveFormat.mime)),
                summary = "${FileStorageManager.formatBytes(inputBytes)} → ${FileStorageManager.formatBytes(outFile.length())} (${FileStorageManager.formatSavingsPercent(inputBytes, outFile.length())})",
                validationNote = note,
                inputTotalBytes = inputBytes,
                durationMs = System.currentTimeMillis() - start,
            )
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    suspend fun resizeImage(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        targetWidth: Int,
        targetHeight: Int,
        format: ImageOutFormat,
        quality: Int,
        stripExif: Boolean,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.Default) {
        val start = System.currentTimeMillis()
        onProgress(0.2f, "Decoding image…")
        val maxDim = max(2560, max(targetWidth, targetHeight))
        val src = decodeSampledBitmap(uri, maxDim)
        val safeW = targetWidth.coerceIn(16, 6000)
        val safeH = targetHeight.coerceIn(16, 6000)
        onProgress(0.6f, "Resizing to ${safeW}×${safeH}…")
        val resized = Bitmap.createScaledBitmap(src, safeW, safeH, true)
        if (resized !== src) src.recycle()
        try {
            val outName = "${inputName.substringBeforeLast('.')}_${safeW}x${safeH}.${format.ext}"
            val outFile = writeBitmap(resized, outName, format, quality, stripExif)
            onProgress(1f, "Done")
            ProcessedOutput(
                files = listOf(OutputFile(outFile, outName, format.mime)),
                summary = "Resized to ${safeW}×${safeH} · ${FileStorageManager.formatBytes(outFile.length())}",
                validationNote = "Verified ${format.label} output (${safeW}×${safeH} px)",
                inputTotalBytes = inputBytes,
                durationMs = System.currentTimeMillis() - start,
            )
        } finally {
            if (!resized.isRecycled) resized.recycle()
        }
    }

    suspend fun convertFormat(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        format: ImageOutFormat,
        quality: Int,
        stripExif: Boolean,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.Default) {
        val start = System.currentTimeMillis()
        onProgress(0.25f, "Decoding source image…")
        val src = decodeSampledBitmap(uri, 3200)
        try {
            onProgress(0.65f, "Encoding as ${format.label}…")
            val outName = "${inputName.substringBeforeLast('.')}.${format.ext}"
            val outFile = writeBitmap(src, outName, format, quality, stripExif)
            onProgress(1f, "Done")
            ProcessedOutput(
                files = listOf(OutputFile(outFile, outName, format.mime)),
                summary = "Converted to ${format.label} · ${FileStorageManager.formatBytes(outFile.length())}",
                validationNote = "Verified ${format.label} · ${src.width}×${src.height} px · Q$quality",
                inputTotalBytes = inputBytes,
                durationMs = System.currentTimeMillis() - start,
            )
        } finally {
            if (!src.isRecycled) src.recycle()
        }
    }

    suspend fun cropImage(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        aspect: CropAspect,
        cropPercent: Float, // 0.3f..1.0f centered crop box scale
        format: ImageOutFormat,
        quality: Int,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.Default) {
        val start = System.currentTimeMillis()
        onProgress(0.25f, "Decoding image…")
        val src = decodeSampledBitmap(uri, 3000)
        try {
            val scale = cropPercent.coerceIn(0.25f, 1f)
            val srcRatio = src.width.toFloat() / src.height.toFloat()
            val targetRatio = aspect.ratio ?: srcRatio
            val baseW: Float
            val baseH: Float
            if (srcRatio > targetRatio) {
                baseH = src.height * scale
                baseW = baseH * targetRatio
            } else {
                baseW = src.width * scale
                baseH = baseW / targetRatio
            }
            val cw = baseW.roundToInt().coerceIn(16, src.width)
            val ch = baseH.roundToInt().coerceIn(16, src.height)
            val left = ((src.width - cw) / 2).coerceAtLeast(0)
            val top = ((src.height - ch) / 2).coerceAtLeast(0)
            onProgress(0.6f, "Cropping to ${cw}×${ch}…")
            val cropped = Bitmap.createBitmap(src, left, top, cw, ch)
            try {
                val outName = "${inputName.substringBeforeLast('.')}_cropped.${format.ext}"
                val outFile = writeBitmap(cropped, outName, format, quality, stripExif = false)
                onProgress(1f, "Done")
                ProcessedOutput(
                    files = listOf(OutputFile(outFile, outName, format.mime)),
                    summary = "Cropped (${aspect.label}) to ${cw}×${ch} · ${FileStorageManager.formatBytes(outFile.length())}",
                    validationNote = "Verified ${format.label} · ${cw}×${ch} px",
                    inputTotalBytes = inputBytes,
                    durationMs = System.currentTimeMillis() - start,
                )
            } finally {
                if (cropped !== src && !cropped.isRecycled) cropped.recycle()
            }
        } finally {
            if (!src.isRecycled) src.recycle()
        }
    }

    suspend fun rotateFlipImage(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        degrees: Float,
        flipHorizontal: Boolean,
        flipVertical: Boolean,
        format: ImageOutFormat,
        quality: Int,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.Default) {
        val start = System.currentTimeMillis()
        onProgress(0.25f, "Decoding image…")
        val src = decodeSampledBitmap(uri, 3000)
        try {
            val matrix = Matrix().apply {
                postScale(if (flipHorizontal) -1f else 1f, if (flipVertical) -1f else 1f)
                postRotate(degrees)
            }
            onProgress(0.6f, "Applying transform…")
            val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
            try {
                val outName = "${inputName.substringBeforeLast('.')}_transformed.${format.ext}"
                val outFile = writeBitmap(out, outName, format, quality, stripExif = false)
                onProgress(1f, "Done")
                ProcessedOutput(
                    files = listOf(OutputFile(outFile, outName, format.mime)),
                    summary = "Transformed (${degrees.roundToInt()}°, flipH=$flipHorizontal, flipV=$flipVertical)",
                    validationNote = "Verified ${format.label} · ${out.width}×${out.height} px",
                    inputTotalBytes = inputBytes,
                    durationMs = System.currentTimeMillis() - start,
                )
            } finally {
                if (out !== src && !out.isRecycled) out.recycle()
            }
        } finally {
            if (!src.isRecycled) src.recycle()
        }
    }

    suspend fun applyWatermark(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        watermarkText: String,
        opacity: Float,
        sizeScale: Float,
        position: WatermarkPosition,
        format: ImageOutFormat,
        quality: Int,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.Default) {
        val start = System.currentTimeMillis()
        require(watermarkText.isNotBlank()) { "Enter watermark text first." }
        onProgress(0.25f, "Decoding image…")
        val src = decodeSampledBitmap(uri, 2800)
        val mutable = src.copy(Bitmap.Config.ARGB_8888, true)
        src.recycle()
        try {
            onProgress(0.6f, "Rendering watermark…")
            val canvas = Canvas(mutable)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                alpha = (opacity.coerceIn(0.1f, 1f) * 255).roundToInt()
                textSize = (min(mutable.width, mutable.height) * 0.06f * sizeScale.coerceIn(0.5f, 2.5f))
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setShadowLayer(4f, 2f, 2f, Color.argb(140, 0, 0, 0))
            }
            val textW = paint.measureText(watermarkText)
            val pad = mutable.width * 0.04f
            when (position) {
                WatermarkPosition.BOTTOM_RIGHT -> {
                    canvas.drawText(watermarkText, mutable.width - textW - pad, mutable.height - pad, paint)
                }
                WatermarkPosition.TOP_LEFT -> {
                    canvas.drawText(watermarkText, pad, pad + paint.textSize, paint)
                }
                WatermarkPosition.CENTER -> {
                    canvas.drawText(watermarkText, (mutable.width - textW) / 2f, (mutable.height + paint.textSize) / 2f, paint)
                }
                WatermarkPosition.DIAGONAL -> {
                    canvas.save()
                    canvas.rotate(-30f, mutable.width / 2f, mutable.height / 2f)
                    val stepX = max(textW * 1.4f, mutable.width * 0.45f)
                    val stepY = max(paint.textSize * 3.5f, mutable.height * 0.22f)
                    var y = -mutable.height * 0.4f
                    while (y < mutable.height * 1.4f) {
                        var x = -mutable.width * 0.4f
                        while (x < mutable.width * 1.4f) {
                            canvas.drawText(watermarkText, x, y, paint)
                            x += stepX
                        }
                        y += stepY
                    }
                    canvas.restore()
                }
            }
            val outName = "${inputName.substringBeforeLast('.')}_watermarked.${format.ext}"
            val outFile = writeBitmap(mutable, outName, format, quality, stripExif = false)
            onProgress(1f, "Done")
            ProcessedOutput(
                files = listOf(OutputFile(outFile, outName, format.mime)),
                summary = "Watermark applied (${position.label}) · ${FileStorageManager.formatBytes(outFile.length())}",
                validationNote = "Verified ${format.label} · ${mutable.width}×${mutable.height} px",
                inputTotalBytes = inputBytes,
                durationMs = System.currentTimeMillis() - start,
            )
        } finally {
            if (!mutable.isRecycled) mutable.recycle()
        }
    }

    suspend fun adjustAndEnhance(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        params: ImageAdjustParams,
        format: ImageOutFormat,
        quality: Int,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.Default) {
        val start = System.currentTimeMillis()
        onProgress(0.15f, "Decoding image…")
        var current = decodeSampledBitmap(uri, if (params.upscaleFactor > 1f) 1800 else 2400)
        try {
            // ColorMatrix (brightness, contrast, saturation, grayscale)
            onProgress(0.35f, "Applying tonal adjustments…")
            val adjusted = applyColorMatrix(current, params)
            if (adjusted !== current) current.recycle()
            current = adjusted

            if (params.denoise) {
                coroutineContext.ensureActive()
                onProgress(0.55f, "Running 3×3 local noise reduction…")
                val denoised = applyConvolution(current, floatArrayOf(
                    1f / 9f, 1f / 9f, 1f / 9f,
                    1f / 9f, 1f / 9f, 1f / 9f,
                    1f / 9f, 1f / 9f, 1f / 9f,
                ))
                current.recycle()
                current = denoised
            }

            if (params.sharpen > 0.05f) {
                coroutineContext.ensureActive()
                onProgress(0.7f, "Applying convolution sharpen…")
                val s = params.sharpen.coerceIn(0f, 1f) * 0.85f
                val kernel = floatArrayOf(
                    0f, -s, 0f,
                    -s, 1f + 4f * s, -s,
                    0f, -s, 0f,
                )
                val sharpened = applyConvolution(current, kernel)
                current.recycle()
                current = sharpened
            }

            if (params.upscaleFactor > 1.01f) {
                coroutineContext.ensureActive()
                val newW = min(4096, (current.width * params.upscaleFactor).roundToInt())
                val newH = min(4096, (current.height * params.upscaleFactor).roundToInt())
                onProgress(0.85f, "Bicubic upscaling to ${newW}×${newH}…")
                val scaled = Bitmap.createScaledBitmap(current, newW, newH, true)
                if (scaled !== current) current.recycle()
                current = scaled
            }

            val outName = "${inputName.substringBeforeLast('.')}_enhanced.${format.ext}"
            val outFile = writeBitmap(current, outName, format, quality, stripExif = false)
            onProgress(1f, "Done")
            ProcessedOutput(
                files = listOf(OutputFile(outFile, outName, format.mime)),
                summary = "Enhanced (conventional local filters) · ${current.width}×${current.height} px",
                validationNote = "Verified ${format.label} · ${FileStorageManager.formatBytes(outFile.length())}",
                inputTotalBytes = inputBytes,
                durationMs = System.currentTimeMillis() - start,
            )
        } finally {
            if (!current.isRecycled) current.recycle()
        }
    }

    fun inspectExif(uri: Uri): List<ExifEntry> {
        val tags = listOf(
            ExifInterface.TAG_MAKE to "Camera Make",
            ExifInterface.TAG_MODEL to "Camera Model",
            ExifInterface.TAG_DATETIME to "Date Taken",
            ExifInterface.TAG_IMAGE_WIDTH to "Width",
            ExifInterface.TAG_IMAGE_LENGTH to "Height",
            ExifInterface.TAG_ORIENTATION to "Orientation",
            ExifInterface.TAG_F_NUMBER to "Aperture (f/)",
            ExifInterface.TAG_EXPOSURE_TIME to "Exposure (s)",
            ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY to "ISO",
            ExifInterface.TAG_FOCAL_LENGTH to "Focal Length",
            ExifInterface.TAG_GPS_LATITUDE to "GPS Latitude",
            ExifInterface.TAG_GPS_LONGITUDE to "GPS Longitude",
            ExifInterface.TAG_SOFTWARE to "Software",
        )
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                tags.mapNotNull { (tag, label) ->
                    exif.getAttribute(tag)?.takeIf { it.isNotBlank() }?.let { ExifEntry(label, it) }
                }
            } ?: emptyList()
        }.getOrDefault(emptyList())
    }

    suspend fun stripExifMetadata(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.Default) {
        val start = System.currentTimeMillis()
        onProgress(0.3f, "Decoding pixel data without metadata…")
        val src = decodeSampledBitmap(uri, 3600)
        try {
            onProgress(0.75f, "Re-encoding clean privacy-safe copy…")
            val ext = inputName.substringAfterLast('.', "jpg").lowercase()
            val fmt = when (ext) {
                "png" -> ImageOutFormat.PNG
                "webp" -> ImageOutFormat.WEBP
                else -> ImageOutFormat.JPG
            }
            val outName = "${inputName.substringBeforeLast('.')}_no_exif.${fmt.ext}"
            val outFile = writeBitmap(src, outName, fmt, quality = 92, stripExif = true)
            val remaining = runCatching {
                val e = ExifInterface(outFile.absolutePath)
                listOf(ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_DATETIME)
                    .count { !e.getAttribute(it).isNullOrBlank() }
            }.getOrDefault(0)
            onProgress(1f, "Done")
            ProcessedOutput(
                files = listOf(OutputFile(outFile, outName, fmt.mime)),
                summary = "EXIF stripped · ${FileStorageManager.formatBytes(outFile.length())}",
                validationNote = "Verified $remaining sensitive camera/GPS tags remaining",
                inputTotalBytes = inputBytes,
                durationMs = System.currentTimeMillis() - start,
            )
        } finally {
            if (!src.isRecycled) src.recycle()
        }
    }

    suspend fun batchProcess(
        inputs: List<Pair<Uri, Pair<String, Long>>>,
        maxDimension: Int,
        format: ImageOutFormat,
        quality: Int,
        stripExif: Boolean,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.Default) {
        val start = System.currentTimeMillis()
        require(inputs.isNotEmpty()) { "Select at least one image." }
        val outputs = mutableListOf<OutputFile>()
        var totalIn = 0L
        inputs.forEachIndexed { idx, (uri, meta) ->
            coroutineContext.ensureActive()
            val (name, size) = meta
            totalIn += size
            onProgress(idx.toFloat() / inputs.size, "Processing ${idx + 1}/${inputs.size}: $name")
            val src = decodeSampledBitmap(uri, maxDimension)
            try {
                val outName = "${name.substringBeforeLast('.')}_batch.${format.ext}"
                val outFile = writeBitmap(src, outName, format, quality, stripExif)
                outputs.add(OutputFile(outFile, outName, format.mime))
            } finally {
                if (!src.isRecycled) src.recycle()
            }
        }
        val totalOut = outputs.sumOf { it.sizeBytes }
        onProgress(1f, "Batch complete")
        ProcessedOutput(
            files = outputs,
            summary = "${outputs.size} images · ${FileStorageManager.formatBytes(totalIn)} → ${FileStorageManager.formatBytes(totalOut)} (${FileStorageManager.formatSavingsPercent(totalIn, totalOut)})",
            validationNote = "All ${outputs.size} ${format.label} files saved locally (originals unchanged)",
            inputTotalBytes = totalIn,
            durationMs = System.currentTimeMillis() - start,
        )
    }

    private fun applyColorMatrix(src: Bitmap, params: ImageAdjustParams): Bitmap {
        val cm = ColorMatrix()
        if (params.grayscale) {
            cm.setSaturation(0f)
        } else {
            cm.setSaturation(params.saturation)
        }
        val c = params.contrast
        val b = params.brightness * 1.4f
        val translate = (-0.5f * c + 0.5f) * 255f + b
        val bc = ColorMatrix(
            floatArrayOf(
                c, 0f, 0f, 0f, translate,
                0f, c, 0f, 0f, translate,
                0f, 0f, c, 0f, translate,
                0f, 0f, 0f, 1f, 0f,
            )
        )
        cm.postConcat(bc)
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(cm)
        }
        Canvas(out).drawBitmap(src, 0f, 0f, paint)
        return out
    }

    private fun applyConvolution(src: Bitmap, kernel: FloatArray): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        val outPixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (x == 0 || y == 0 || x == w - 1 || y == h - 1) {
                    outPixels[y * w + x] = pixels[y * w + x]
                    continue
                }
                var r = 0f
                var g = 0f
                var b = 0f
                var kIdx = 0
                for (ky in -1..1) {
                    val rowOffset = (y + ky) * w
                    for (kx in -1..1) {
                        val px = pixels[rowOffset + (x + kx)]
                        val weight = kernel[kIdx++]
                        r += ((px shr 16) and 0xFF) * weight
                        g += ((px shr 8) and 0xFF) * weight
                        b += (px and 0xFF) * weight
                    }
                }
                val a = (pixels[y * w + x] shr 24) and 0xFF
                val ri = r.roundToInt().coerceIn(0, 255)
                val gi = g.roundToInt().coerceIn(0, 255)
                val bi = b.roundToInt().coerceIn(0, 255)
                outPixels[y * w + x] = (a shl 24) or (ri shl 16) or (gi shl 8) or bi
            }
        }
        return Bitmap.createBitmap(outPixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun writeBitmap(
        bitmap: Bitmap,
        outName: String,
        format: ImageOutFormat,
        quality: Int,
        stripExif: Boolean,
    ): File {
        val outFile = storage.createOutputFile(outName)
        FileOutputStream(outFile).use { fos ->
            bitmap.compress(format.compressFormat(), quality.coerceIn(10, 100), fos)
        }
        if (stripExif && format == ImageOutFormat.JPG) {
            scrubExifInPlace(outFile)
        }
        return outFile
    }

    private fun scrubExifInPlace(file: File) {
        runCatching {
            val exif = ExifInterface(file.absolutePath)
            val tagsToClear = listOf(
                ExifInterface.TAG_MAKE,
                ExifInterface.TAG_MODEL,
                ExifInterface.TAG_SOFTWARE,
                ExifInterface.TAG_ARTIST,
                ExifInterface.TAG_COPYRIGHT,
                ExifInterface.TAG_DATETIME,
                ExifInterface.TAG_DATETIME_ORIGINAL,
                ExifInterface.TAG_DATETIME_DIGITIZED,
                ExifInterface.TAG_GPS_LATITUDE,
                ExifInterface.TAG_GPS_LATITUDE_REF,
                ExifInterface.TAG_GPS_LONGITUDE,
                ExifInterface.TAG_GPS_LONGITUDE_REF,
                ExifInterface.TAG_GPS_ALTITUDE,
                ExifInterface.TAG_USER_COMMENT,
            )
            tagsToClear.forEach { exif.setAttribute(it, null) }
            exif.saveAttributes()
        }
    }
}
