package com.fileflow.studio.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.fileflow.studio.data.model.OutputFile
import com.fileflow.studio.data.model.ProcessedOutput
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.util.Matrix as PdfMatrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.coroutineContext
import kotlin.math.min

enum class PdfPageSizePreset(val label: String, val widthPt: Float?, val heightPt: Float?) {
    A4("A4", 595f, 842f),
    LETTER("Letter", 612f, 792f),
    FIT_IMAGE("Fit Image", null, null),
}

enum class PageNumberPosition(val label: String) {
    BOTTOM_CENTER("Bottom Center"),
    BOTTOM_RIGHT("Bottom Right"),
    TOP_CENTER("Top Center"),
    TOP_RIGHT("Top Right"),
}

data class OrganizedPageItem(
    val id: String,
    val originalIndex: Int,
    val rotationDelta: Int = 0,
    val isBlank: Boolean = false,
)

class PdfProcessor(
    private val context: Context,
    private val storage: FileStorageManager,
) {
    val advanced = PdfAdvancedProcessor(context, storage, this)

    fun validatePdf(file: File): Int {
        if (!file.exists() || file.length() == 0L) error("Generated PDF file is empty.")
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer -> return renderer.pageCount }
            }
        } catch (e: Throwable) { // PdfRenderer can throw LinkageError under Robolectric; PDFBox fallback
            PDDocument.load(file).use { return it.numberOfPages }
        }
    }

    fun getPdfPageCount(uri: Uri): Int = runCatching {
        val temp = storage.copyUriToTempFileSync(uri)
        try {
            validatePdf(temp)
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }.getOrDefault(0)

    fun renderPageThumbnail(file: File, pageIndex: Int, targetWidthPx: Int = 260): Bitmap? = runCatching {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                if (pageIndex !in 0 until renderer.pageCount) return null
                renderer.openPage(pageIndex).use { page ->
                    val scale = targetWidthPx.toFloat() / page.width.coerceAtLeast(1)
                    val w = targetWidthPx.coerceAtLeast(64)
                    val h = (page.height * scale).toInt().coerceAtLeast(64)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            }
        }
    }.getOrNull()

    suspend fun mergePdfs(
        inputs: List<Pair<Uri, Pair<String, Long>>>,
        outputName: String = "merged_document.pdf",
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        require(inputs.size >= 2) { "Select at least 2 PDF files to merge." }
        val temps = mutableListOf<File>()
        try {
            val totalIn = inputs.sumOf { it.second.second }
            inputs.forEachIndexed { idx, (uri, meta) ->
                coroutineContext.ensureActive()
                onProgress(idx.toFloat() / (inputs.size + 1), "Staging ${meta.first}…")
                temps.add(storage.copyUriToTempFile(uri, "m_$idx", "pdf"))
            }
            val cleanName = if (outputName.endsWith(".pdf", true)) outputName else "$outputName.pdf"
            val outFile = storage.createOutputFile(cleanName)
            onProgress(0.8f, "Merging ${inputs.size} PDFs locally…")
            // Manual page import: PDFMergerUtility hits IoUtils methods missing on some runtimes.
            PDDocument().use { merged ->
                temps.forEach { f ->
                    PDDocument.load(f).use { src ->
                        src.pages.forEach { page -> merged.importPage(page) }
                    }
                }
                merged.save(outFile)
            }
            val pages = validatePdf(outFile)
            onProgress(1f, "Done")
            ProcessedOutput(
                files = listOf(OutputFile(outFile, cleanName, "application/pdf")),
                summary = "Merged ${inputs.size} PDFs → $pages pages · ${FileStorageManager.formatBytes(outFile.length())}",
                validationNote = "Validated $pages readable page(s) via PdfRenderer",
                inputTotalBytes = totalIn,
                durationMs = System.currentTimeMillis() - start,
            )
        } finally {
            storage.cleanupTempFiles(*temps.toTypedArray())
        }
    }

    suspend fun splitPdf(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        rangeSpec: String,
        everyNPages: Int = 0,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val temp = storage.copyUriToTempFile(uri, "split", "pdf")
        try {
            PDDocument.load(temp).use { src ->
                val totalPages = src.numberOfPages
                val groups: List<List<Int>> = when {
                    everyNPages > 0 -> (0 until totalPages).chunked(everyNPages)
                    rangeSpec.isBlank() -> (0 until totalPages).map { listOf(it) }
                    else -> parsePageRanges(rangeSpec, totalPages)
                }
                require(groups.isNotEmpty()) { "No valid pages found in range '$rangeSpec'." }
                val baseName = inputName.substringBeforeLast('.')
                val outputs = mutableListOf<OutputFile>()
                groups.forEachIndexed { gi, indices ->
                    coroutineContext.ensureActive()
                    onProgress(gi.toFloat() / groups.size, "Writing part ${gi + 1}/${groups.size}…")
                    PDDocument().use { outDoc ->
                        indices.forEach { pageIdx -> outDoc.importPage(src.getPage(pageIdx)) }
                        val partName = "${baseName}_part${gi + 1}_p${indices.first() + 1}-${indices.last() + 1}.pdf"
                        val outFile = storage.createOutputFile(partName)
                        outDoc.save(outFile)
                        validatePdf(outFile)
                        outputs.add(OutputFile(outFile, partName, "application/pdf"))
                    }
                }
                onProgress(1f, "Done")
                ProcessedOutput(
                    files = outputs,
                    summary = "Split into ${outputs.size} PDF file(s) from $totalPages pages",
                    validationNote = "All ${outputs.size} output PDFs verified readable",
                    inputTotalBytes = inputBytes,
                    durationMs = System.currentTimeMillis() - start,
                )
            }
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    suspend fun organizePages(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        items: List<OrganizedPageItem>,
        insertPdfUri: Uri? = null,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        require(items.isNotEmpty()) { "Keep at least one page." }
        val temp = storage.copyUriToTempFile(uri, "org", "pdf")
        val extraTemp = insertPdfUri?.let { storage.copyUriToTempFile(it, "org_ins", "pdf") }
        try {
            PDDocument.load(temp).use { src ->
                val defaultBox = if (src.numberOfPages > 0) src.getPage(0).mediaBox else PDRectangle.A4
                PDDocument().use { outDoc ->
                    items.forEachIndexed { idx, item ->
                        coroutineContext.ensureActive()
                        onProgress(idx.toFloat() / items.size, "Building page ${idx + 1}/${items.size}…")
                        if (item.isBlank) {
                            outDoc.addPage(PDPage(defaultBox))
                        } else if (item.originalIndex in 0 until src.numberOfPages) {
                            val imported = outDoc.importPage(src.getPage(item.originalIndex))
                            val newRot = (imported.rotation + item.rotationDelta) % 360
                            imported.rotation = if (newRot < 0) newRot + 360 else newRot
                        }
                    }
                    if (extraTemp != null) {
                        PDDocument.load(extraTemp).use { extra ->
                            for (i in 0 until extra.numberOfPages) outDoc.importPage(extra.getPage(i))
                        }
                    }
                    val outName = "${inputName.substringBeforeLast('.')}_organized.pdf"
                    val outFile = storage.createOutputFile(outName)
                    outDoc.save(outFile)
                    val verified = validatePdf(outFile)
                    onProgress(1f, "Done")
                    ProcessedOutput(
                        files = listOf(OutputFile(outFile, outName, "application/pdf")),
                        summary = "Saved $verified organized page(s) · ${FileStorageManager.formatBytes(outFile.length())}",
                        validationNote = "Verified $verified page(s) via PdfRenderer",
                        inputTotalBytes = inputBytes,
                        durationMs = System.currentTimeMillis() - start,
                    )
                }
            }
        } finally {
            storage.cleanupTempFiles(temp, extraTemp)
        }
    }

    suspend fun cropPdf(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        marginLeftPt: Float,
        marginTopPt: Float,
        marginRightPt: Float,
        marginBottomPt: Float,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val temp = storage.copyUriToTempFile(uri, "crop", "pdf")
        try {
            PDDocument.load(temp).use { doc ->
                val count = doc.numberOfPages
                for (i in 0 until count) {
                    coroutineContext.ensureActive()
                    onProgress(i.toFloat() / count, "Cropping page ${i + 1}/$count…")
                    val page = doc.getPage(i)
                    val mb = page.cropBox ?: page.mediaBox
                    val llx = (mb.lowerLeftX + marginLeftPt).coerceAtMost(mb.upperRightX - 50f)
                    val lly = (mb.lowerLeftY + marginBottomPt).coerceAtMost(mb.upperRightY - 50f)
                    val urx = (mb.upperRightX - marginRightPt).coerceAtLeast(llx + 50f)
                    val ury = (mb.upperRightY - marginTopPt).coerceAtLeast(lly + 50f)
                    page.cropBox = PDRectangle(llx, lly, urx - llx, ury - lly)
                }
                val outName = "${inputName.substringBeforeLast('.')}_cropped.pdf"
                val outFile = storage.createOutputFile(outName)
                doc.save(outFile)
                val verified = validatePdf(outFile)
                onProgress(1f, "Done")
                ProcessedOutput(
                    files = listOf(OutputFile(outFile, outName, "application/pdf")),
                    summary = "Cropped $verified page(s) · ${FileStorageManager.formatBytes(outFile.length())}",
                    validationNote = "Updated CropBox on $verified page(s)",
                    inputTotalBytes = inputBytes,
                    durationMs = System.currentTimeMillis() - start,
                )
            }
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    suspend fun compressPdf(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        dpi: Int,
        jpegQuality: Int,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val temp = storage.copyUriToTempFile(uri, "comp", "pdf")
        try {
            val outPdf = PdfDocument()
            try {
                ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        val count = renderer.pageCount
                        for (i in 0 until count) {
                            coroutineContext.ensureActive()
                            onProgress(i.toFloat() / count, "Compressing page ${i + 1}/$count…")
                            renderer.openPage(i).use { page ->
                                val scale = (dpi / 72f).coerceIn(0.8f, 2.5f)
                                val bmpW = (page.width * scale).toInt().coerceIn(300, 1800)
                                val bmpH = (page.height * scale).toInt().coerceIn(300, 2400)
                                val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                                bmp.eraseColor(Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                                val baos = ByteArrayOutputStream()
                                bmp.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(25, 92), baos)
                                bmp.recycle()
                                val jpegBytes = baos.toByteArray()
                                val redecoded = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
                                try {
                                    val info = PdfDocument.PageInfo.Builder(page.width, page.height, i + 1).create()
                                    val outPage = outPdf.startPage(info)
                                    outPage.canvas.drawBitmap(
                                        redecoded, null,
                                        RectF(0f, 0f, page.width.toFloat(), page.height.toFloat()),
                                        Paint(Paint.FILTER_BITMAP_FLAG),
                                    )
                                    outPdf.finishPage(outPage)
                                } finally {
                                    redecoded.recycle()
                                }
                            }
                        }
                    }
                }
                val outName = "${inputName.substringBeforeLast('.')}_compressed.pdf"
                val outFile = storage.createOutputFile(outName)
                FileOutputStream(outFile).use { outPdf.writeTo(it) }
                val verified = validatePdf(outFile)
                onProgress(1f, "Done")
                ProcessedOutput(
                    files = listOf(OutputFile(outFile, outName, "application/pdf")),
                    summary = "${FileStorageManager.formatBytes(inputBytes)} → ${FileStorageManager.formatBytes(outFile.length())} (${FileStorageManager.formatSavingsPercent(inputBytes, outFile.length())})",
                    validationNote = "Verified $verified page(s) · ${dpi} DPI · Q$jpegQuality (rasterized)",
                    inputTotalBytes = inputBytes,
                    durationMs = System.currentTimeMillis() - start,
                )
            } finally {
                outPdf.close()
            }
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    suspend fun pdfToImages(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        format: ImageOutFormat,
        dpi: Int,
        rangeSpec: String,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val temp = storage.copyUriToTempFile(uri, "p2i", "pdf")
        try {
            val baseName = inputName.substringBeforeLast('.')
            val outputs = mutableListOf<OutputFile>()
            ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val indices = if (rangeSpec.isBlank()) {
                        (0 until renderer.pageCount).toList()
                    } else {
                        parsePageRanges(rangeSpec, renderer.pageCount).flatten().distinct().sorted()
                    }
                    require(indices.isNotEmpty()) { "No valid pages selected." }
                    indices.forEachIndexed { i, pageIdx ->
                        coroutineContext.ensureActive()
                        onProgress(i.toFloat() / indices.size, "Rendering page ${pageIdx + 1}…")
                        renderer.openPage(pageIdx).use { page ->
                            val scale = (dpi / 72f).coerceIn(1f, 3.5f)
                            val w = (page.width * scale).toInt().coerceIn(300, 2600)
                            val h = (page.height * scale).toInt().coerceIn(300, 3400)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val outName = "${baseName}_page${pageIdx + 1}.${format.ext}"
                            val outFile = storage.createOutputFile(outName)
                            FileOutputStream(outFile).use { fos ->
                                bmp.compress(format.compressFormat(), 90, fos)
                            }
                            bmp.recycle()
                            outputs.add(OutputFile(outFile, outName, format.mime))
                        }
                    }
                }
            }
            onProgress(1f, "Done")
            ProcessedOutput(
                files = outputs,
                summary = "Exported ${outputs.size} ${format.label} image(s) at ${dpi} DPI",
                validationNote = "Total size ${FileStorageManager.formatBytes(outputs.sumOf { it.sizeBytes })}",
                inputTotalBytes = inputBytes,
                durationMs = System.currentTimeMillis() - start,
            )
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    suspend fun imagesToPdf(
        inputs: List<Pair<Uri, Pair<String, Long>>>,
        imageProcessor: ImageProcessor,
        preset: PdfPageSizePreset,
        marginPt: Float,
        outputName: String = "images_bundle.pdf",
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        require(inputs.isNotEmpty()) { "Select at least one image." }
        val totalIn = inputs.sumOf { it.second.second }
        val doc = PdfDocument()
        try {
            inputs.forEachIndexed { idx, (uri, meta) ->
                coroutineContext.ensureActive()
                onProgress(idx.toFloat() / inputs.size, "Adding ${meta.first} (${idx + 1}/${inputs.size})…")
                val bmp = imageProcessor.decodeSampledBitmap(uri, 2000)
                try {
                    val pw = preset.widthPt?.toInt() ?: bmp.width.coerceIn(200, 1800)
                    val ph = preset.heightPt?.toInt() ?: bmp.height.coerceIn(200, 2400)
                    val info = PdfDocument.PageInfo.Builder(pw, ph, idx + 1).create()
                    val page = doc.startPage(info)
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)
                    val m = if (preset == PdfPageSizePreset.FIT_IMAGE) 0f else marginPt
                    val availW = (pw - m * 2).coerceAtLeast(10f)
                    val availH = (ph - m * 2).coerceAtLeast(10f)
                    val ratio = min(availW / bmp.width, availH / bmp.height)
                    val drawW = bmp.width * ratio
                    val drawH = bmp.height * ratio
                    val left = (pw - drawW) / 2f
                    val top = (ph - drawH) / 2f
                    canvas.drawBitmap(bmp, null, RectF(left, top, left + drawW, top + drawH), Paint(Paint.FILTER_BITMAP_FLAG))
                    doc.finishPage(page)
                } finally {
                    if (!bmp.isRecycled) bmp.recycle()
                }
            }
            val cleanName = if (outputName.endsWith(".pdf", true)) outputName else "$outputName.pdf"
            val outFile = storage.createOutputFile(cleanName)
            FileOutputStream(outFile).use { doc.writeTo(it) }
            val verified = validatePdf(outFile)
            onProgress(1f, "Done")
            ProcessedOutput(
                files = listOf(OutputFile(outFile, cleanName, "application/pdf")),
                summary = "Created $verified-page PDF (${preset.label}) · ${FileStorageManager.formatBytes(outFile.length())}",
                validationNote = "Verified $verified page(s) via PdfRenderer",
                inputTotalBytes = totalIn,
                durationMs = System.currentTimeMillis() - start,
            )
        } finally {
            doc.close()
        }
    }

    suspend fun addPageNumbers(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        position: PageNumberPosition,
        fontSize: Float,
        startNumber: Int,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val temp = storage.copyUriToTempFile(uri, "pnum", "pdf")
        try {
            PDDocument.load(temp).use { doc ->
                val font = PDType1Font.HELVETICA
                val count = doc.numberOfPages
                for (i in 0 until count) {
                    coroutineContext.ensureActive()
                    onProgress(i.toFloat() / count, "Numbering page ${i + 1}/$count…")
                    val page = doc.getPage(i)
                    val box = page.mediaBox
                    val label = "${startNumber + i} / ${startNumber + count - 1}"
                    val textWidth = font.getStringWidth(label) / 1000f * fontSize
                    val x = when (position) {
                        PageNumberPosition.BOTTOM_CENTER, PageNumberPosition.TOP_CENTER -> box.lowerLeftX + (box.width - textWidth) / 2f
                        PageNumberPosition.BOTTOM_RIGHT, PageNumberPosition.TOP_RIGHT -> box.upperRightX - textWidth - 28f
                    }
                    val y = when (position) {
                        PageNumberPosition.BOTTOM_CENTER, PageNumberPosition.BOTTOM_RIGHT -> box.lowerLeftY + 22f
                        PageNumberPosition.TOP_CENTER, PageNumberPosition.TOP_RIGHT -> box.upperRightY - 26f
                    }
                    PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                        cs.beginText()
                        cs.setFont(font, fontSize)
                        cs.setNonStrokingColor(80, 80, 90)
                        cs.newLineAtOffset(x, y)
                        cs.showText(sanitizePdfText(label))
                        cs.endText()
                    }
                }
                val outName = "${inputName.substringBeforeLast('.')}_numbered.pdf"
                val outFile = storage.createOutputFile(outName)
                doc.save(outFile)
                val verified = validatePdf(outFile)
                onProgress(1f, "Done")
                ProcessedOutput(
                    files = listOf(OutputFile(outFile, outName, "application/pdf")),
                    summary = "Numbered $verified page(s) (${position.label})",
                    validationNote = "Verified $verified page(s) · ${FileStorageManager.formatBytes(outFile.length())}",
                    inputTotalBytes = inputBytes,
                    durationMs = System.currentTimeMillis() - start,
                )
            }
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    suspend fun addTextWatermark(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        text: String,
        opacity: Float,
        fontSize: Float,
        diagonal: Boolean,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        require(text.isNotBlank()) { "Enter watermark text." }
        val temp = storage.copyUriToTempFile(uri, "wm", "pdf")
        try {
            PDDocument.load(temp).use { doc ->
                val font = PDType1Font.HELVETICA_BOLD
                val safeText = sanitizePdfText(text)
                val count = doc.numberOfPages
                for (i in 0 until count) {
                    coroutineContext.ensureActive()
                    onProgress(i.toFloat() / count, "Watermarking page ${i + 1}/$count…")
                    val page = doc.getPage(i)
                    val box = page.mediaBox
                    val gs = PDExtendedGraphicsState().apply {
                        nonStrokingAlphaConstant = opacity.coerceIn(0.08f, 0.9f)
                    }
                    PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                        cs.setGraphicsStateParameters(gs)
                        cs.beginText()
                        cs.setFont(font, fontSize)
                        cs.setNonStrokingColor(120, 120, 130)
                        val tw = font.getStringWidth(safeText) / 1000f * fontSize
                        if (diagonal) {
                            val cx = box.lowerLeftX + box.width / 2f
                            val cy = box.lowerLeftY + box.height / 2f
                            cs.setTextMatrix(PdfMatrix.getRotateInstance(Math.toRadians(35.0), cx - tw * 0.4f, cy - fontSize * 0.35f))
                        } else {
                            cs.newLineAtOffset(box.lowerLeftX + (box.width - tw) / 2f, box.lowerLeftY + box.height / 2f)
                        }
                        cs.showText(safeText)
                        cs.endText()
                    }
                }
                val outName = "${inputName.substringBeforeLast('.')}_watermarked.pdf"
                val outFile = storage.createOutputFile(outName)
                doc.save(outFile)
                val verified = validatePdf(outFile)
                onProgress(1f, "Done")
                ProcessedOutput(
                    files = listOf(OutputFile(outFile, outName, "application/pdf")),
                    summary = "Stamped watermark on $verified page(s)",
                    validationNote = "Verified $verified page(s) · ${FileStorageManager.formatBytes(outFile.length())}",
                    inputTotalBytes = inputBytes,
                    durationMs = System.currentTimeMillis() - start,
                )
            }
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    internal fun parsePageRanges(spec: String, totalPages: Int): List<List<Int>> {
        val result = mutableListOf<List<Int>>()
        spec.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { token ->
            if (token.contains('-')) {
                val parts = token.split('-')
                val a = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: return@forEach
                val b = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: return@forEach
                val s = min(a, b).coerceIn(1, totalPages) - 1
                val e = maxOf(a, b).coerceIn(1, totalPages) - 1
                result.add((s..e).toList())
            } else {
                token.toIntOrNull()?.takeIf { it in 1..totalPages }?.let {
                    result.add(listOf(it - 1))
                }
            }
        }
        return result
    }

    internal fun sanitizePdfText(input: String): String =
        input.map { if (it.code in 32..126) it else ' ' }.joinToString("")
}
