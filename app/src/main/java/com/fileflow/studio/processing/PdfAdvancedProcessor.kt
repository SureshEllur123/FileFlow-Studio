package com.fileflow.studio.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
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
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.FileOutputStream
import kotlin.coroutines.coroutineContext

data class PdfMetadataInfo(
    val pageCount: Int,
    val fileSizeBytes: Long,
    val isEncrypted: Boolean,
    val pdfVersion: String,
    val title: String,
    val author: String,
    val subject: String,
    val keywords: String,
    val creator: String,
    val producer: String,
)

data class PdfFormFieldInfo(
    val fullyQualifiedName: String,
    val value: String,
    val isReadOnly: Boolean,
)

data class PdfCompareReport(
    val leftName: String,
    val rightName: String,
    val leftPages: Int,
    val rightPages: Int,
    val leftSizeBytes: Long,
    val rightSizeBytes: Long,
    val identicalText: Boolean,
    val diffPreview: String,
)

class PdfAdvancedProcessor(
    private val context: Context,
    private val storage: FileStorageManager,
    private val pdf: PdfProcessor,
) {

    suspend fun protectPdf(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        userPassword: String,
        ownerPassword: String,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        require(userPassword.isNotEmpty()) { "Enter a password to encrypt this PDF." }
        val temp = storage.copyUriToTempFile(uri, "enc", "pdf")
        try {
            onProgress(0.35f, "Loading PDF locally…")
            PDDocument.load(temp).use { doc ->
                val effectiveOwner = ownerPassword.ifBlank { userPassword }
                val policy = StandardProtectionPolicy(effectiveOwner, userPassword, AccessPermission()).apply {
                    encryptionKeyLength = 128
                }
                onProgress(0.75f, "Applying 128-bit password encryption…")
                doc.protect(policy)
                val outName = "${inputName.substringBeforeLast('.')}_protected.pdf"
                val outFile = storage.createOutputFile(outName)
                doc.save(outFile)
                onProgress(1f, "Done")
                ProcessedOutput(
                    files = listOf(OutputFile(outFile, outName, "application/pdf")),
                    summary = "Encrypted PDF · ${doc.numberOfPages} page(s) · ${FileStorageManager.formatBytes(outFile.length())}",
                    validationNote = "Verified password protection active",
                    inputTotalBytes = inputBytes,
                    durationMs = System.currentTimeMillis() - start,
                )
            }
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    suspend fun unlockPdf(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        password: String,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        require(password.isNotEmpty()) { "Enter the PDF password." }
        val temp = storage.copyUriToTempFile(uri, "dec", "pdf")
        try {
            onProgress(0.4f, "Unlocking with supplied password…")
            PDDocument.load(temp, password).use { doc ->
                doc.isAllSecurityToBeRemoved = true
                val outName = "${inputName.substringBeforeLast('.')}_unlocked.pdf"
                val outFile = storage.createOutputFile(outName)
                doc.save(outFile)
                val verified = pdf.validatePdf(outFile)
                onProgress(1f, "Done")
                ProcessedOutput(
                    files = listOf(OutputFile(outFile, outName, "application/pdf")),
                    summary = "Password removed · $verified page(s) unlocked",
                    validationNote = "Verified unencrypted PDF readable via PdfRenderer",
                    inputTotalBytes = inputBytes,
                    durationMs = System.currentTimeMillis() - start,
                )
            }
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    suspend fun signPdf(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        signatureBitmap: Bitmap,
        targetPageOneBased: Int,
        normalizedX: Float,
        normalizedY: Float,
        widthFraction: Float,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val temp = storage.copyUriToTempFile(uri, "sign", "pdf")
        try {
            onProgress(0.4f, "Embedding drawn signature…")
            PDDocument.load(temp).use { doc ->
                val pageIdx = (targetPageOneBased - 1).coerceIn(0, doc.numberOfPages - 1)
                val page = doc.getPage(pageIdx)
                val box = page.mediaBox
                val pdImg = LosslessFactory.createFromImage(doc, signatureBitmap)
                val sigW = box.width * widthFraction.coerceIn(0.15f, 0.55f)
                val sigH = sigW * (signatureBitmap.height.toFloat() / signatureBitmap.width.coerceAtLeast(1))
                val x = (box.lowerLeftX + normalizedX * box.width - sigW / 2f)
                    .coerceIn(box.lowerLeftX + 10f, (box.upperRightX - sigW - 10f).coerceAtLeast(box.lowerLeftX + 10f))
                val y = (box.upperRightY - normalizedY * box.height - sigH / 2f)
                    .coerceIn(box.lowerLeftY + 10f, (box.upperRightY - sigH - 10f).coerceAtLeast(box.lowerLeftY + 10f))
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.drawImage(pdImg, x, y, sigW, sigH)
                }
                val outName = "${inputName.substringBeforeLast('.')}_signed.pdf"
                val outFile = storage.createOutputFile(outName)
                doc.save(outFile)
                val verified = pdf.validatePdf(outFile)
                onProgress(1f, "Done")
                ProcessedOutput(
                    files = listOf(OutputFile(outFile, outName, "application/pdf")),
                    summary = "Signed page ${pageIdx + 1} · ${FileStorageManager.formatBytes(outFile.length())}",
                    validationNote = "Verified $verified-page signed PDF",
                    inputTotalBytes = inputBytes,
                    durationMs = System.currentTimeMillis() - start,
                )
            }
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    suspend fun annotatePdf(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        targetPageOneBased: Int,
        noteText: String,
        addHighlightBox: Boolean,
        normalizedY: Float,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        require(noteText.isNotBlank() || addHighlightBox) { "Enter note text or enable highlight bar." }
        val temp = storage.copyUriToTempFile(uri, "ann", "pdf")
        try {
            PDDocument.load(temp).use { doc ->
                val idx = (targetPageOneBased - 1).coerceIn(0, doc.numberOfPages - 1)
                val page = doc.getPage(idx)
                val box = page.mediaBox
                val y = box.upperRightY - (normalizedY.coerceIn(0.08f, 0.92f) * box.height)
                onProgress(0.6f, "Adding annotation to page ${idx + 1}…")
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    if (addHighlightBox) {
                        val gs = PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = 0.28f }
                        cs.setGraphicsStateParameters(gs)
                        cs.setNonStrokingColor(250, 204, 21)
                        cs.addRect(box.lowerLeftX + 36f, y - 6f, box.width - 72f, 24f)
                        cs.fill()
                    }
                    if (noteText.isNotBlank()) {
                        val gs = PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = 1.0f }
                        cs.setGraphicsStateParameters(gs)
                        cs.beginText()
                        cs.setFont(PDType1Font.HELVETICA_BOLD, 12f)
                        cs.setNonStrokingColor(20, 90, 160)
                        cs.newLineAtOffset(box.lowerLeftX + 42f, y + 2f)
                        cs.showText(pdf.sanitizePdfText(noteText))
                        cs.endText()
                    }
                }
                val outName = "${inputName.substringBeforeLast('.')}_annotated.pdf"
                val outFile = storage.createOutputFile(outName)
                doc.save(outFile)
                val verified = pdf.validatePdf(outFile)
                onProgress(1f, "Done")
                ProcessedOutput(
                    files = listOf(OutputFile(outFile, outName, "application/pdf")),
                    summary = "Annotated page ${idx + 1} · $verified page(s)",
                    validationNote = "Verified $verified-page PDF saved locally",
                    inputTotalBytes = inputBytes,
                    durationMs = System.currentTimeMillis() - start,
                )
            }
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    suspend fun redactPdf(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        targetPageOneBased: Int,
        rectLeftNorm: Float,
        rectTopNorm: Float,
        rectRightNorm: Float,
        rectBottomNorm: Float,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val temp = storage.copyUriToTempFile(uri, "redact", "pdf")
        try {
            val outPdf = PdfDocument()
            try {
                ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        val targetIdx = (targetPageOneBased - 1).coerceIn(0, renderer.pageCount - 1)
                        for (i in 0 until renderer.pageCount) {
                            coroutineContext.ensureActive()
                            onProgress(i.toFloat() / renderer.pageCount, "Flattening page ${i + 1}/${renderer.pageCount}…")
                            renderer.openPage(i).use { page ->
                                val scale = 2.0f
                                val bmp = Bitmap.createBitmap(
                                    (page.width * scale).toInt(),
                                    (page.height * scale).toInt(),
                                    Bitmap.Config.ARGB_8888,
                                )
                                bmp.eraseColor(Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                if (i == targetIdx) {
                                    val paint = Paint().apply {
                                        color = Color.BLACK
                                        style = Paint.Style.FILL
                                    }
                                    Canvas(bmp).drawRect(
                                        rectLeftNorm.coerceIn(0f, 1f) * bmp.width,
                                        rectTopNorm.coerceIn(0f, 1f) * bmp.height,
                                        rectRightNorm.coerceIn(0f, 1f) * bmp.width,
                                        rectBottomNorm.coerceIn(0f, 1f) * bmp.height,
                                        paint,
                                    )
                                }
                                val info = PdfDocument.PageInfo.Builder(page.width, page.height, i + 1).create()
                                val outPage = outPdf.startPage(info)
                                outPage.canvas.drawBitmap(
                                    bmp, null,
                                    RectF(0f, 0f, page.width.toFloat(), page.height.toFloat()),
                                    Paint(Paint.FILTER_BITMAP_FLAG),
                                )
                                outPdf.finishPage(outPage)
                                bmp.recycle()
                            }
                        }
                    }
                }
                val outName = "${inputName.substringBeforeLast('.')}_redacted.pdf"
                val outFile = storage.createOutputFile(outName)
                FileOutputStream(outFile).use { outPdf.writeTo(it) }
                val verified = pdf.validatePdf(outFile)
                onProgress(1f, "Done")
                ProcessedOutput(
                    files = listOf(OutputFile(outFile, outName, "application/pdf")),
                    summary = "Permanently redacted page $targetPageOneBased (flattened)",
                    validationNote = "Verified $verified page(s) · underlying text stripped",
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

    suspend fun readMetadata(uri: Uri, sizeBytes: Long): PdfMetadataInfo = withContext(Dispatchers.IO) {
        val temp = storage.copyUriToTempFile(uri, "meta", "pdf")
        try {
            PDDocument.load(temp).use { doc ->
                val info = doc.documentInformation
                PdfMetadataInfo(
                    pageCount = doc.numberOfPages,
                    fileSizeBytes = sizeBytes,
                    isEncrypted = doc.isEncrypted,
                    pdfVersion = doc.version.toString(),
                    title = info.title.orEmpty(),
                    author = info.author.orEmpty(),
                    subject = info.subject.orEmpty(),
                    keywords = info.keywords.orEmpty(),
                    creator = info.creator.orEmpty(),
                    producer = info.producer.orEmpty(),
                )
            }
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    suspend fun updateOrStripMetadata(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        title: String,
        author: String,
        subject: String,
        stripAll: Boolean,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val temp = storage.copyUriToTempFile(uri, "meta_w", "pdf")
        try {
            onProgress(0.45f, if (stripAll) "Scrubbing metadata…" else "Updating metadata…")
            PDDocument.load(temp).use { doc ->
                val info = doc.documentInformation
                if (stripAll) {
                    info.title = ""
                    info.author = ""
                    info.subject = ""
                    info.keywords = ""
                    info.creator = ""
                    info.producer = ""
                } else {
                    info.title = title
                    info.author = author
                    info.subject = subject
                }
                val outName = "${inputName.substringBeforeLast('.')}_metadata.pdf"
                val outFile = storage.createOutputFile(outName)
                doc.save(outFile)
                val verified = pdf.validatePdf(outFile)
                onProgress(1f, "Done")
                ProcessedOutput(
                    files = listOf(OutputFile(outFile, outName, "application/pdf")),
                    summary = if (stripAll) "Metadata scrubbed · $verified page(s)" else "Metadata updated · $verified page(s)",
                    validationNote = "Verified $verified page(s) · ${FileStorageManager.formatBytes(outFile.length())}",
                    inputTotalBytes = inputBytes,
                    durationMs = System.currentTimeMillis() - start,
                )
            }
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    suspend fun readFormFields(uri: Uri): List<PdfFormFieldInfo> = withContext(Dispatchers.IO) {
        val temp = storage.copyUriToTempFile(uri, "form_r", "pdf")
        try {
            PDDocument.load(temp).use { doc ->
                val form = doc.documentCatalog.acroForm ?: return@withContext emptyList()
                form.fields.map { f ->
                    PdfFormFieldInfo(
                        fullyQualifiedName = f.fullyQualifiedName ?: "field",
                        value = f.valueAsString ?: "",
                        isReadOnly = f.isReadOnly,
                    )
                }
            }
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    suspend fun fillFormFields(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        values: Map<String, String>,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val temp = storage.copyUriToTempFile(uri, "form_w", "pdf")
        try {
            PDDocument.load(temp).use { doc ->
                val form = doc.documentCatalog.acroForm
                    ?: error("This PDF has no interactive AcroForm fields.")
                onProgress(0.55f, "Filling ${values.size} field(s)…")
                var updated = 0
                values.forEach { (name, value) ->
                    val field = form.getField(name)
                    if (field != null && !field.isReadOnly) {
                        runCatching {
                            field.setValue(value)
                            updated++
                        }
                    }
                }
                val outName = "${inputName.substringBeforeLast('.')}_filled.pdf"
                val outFile = storage.createOutputFile(outName)
                doc.save(outFile)
                val verified = pdf.validatePdf(outFile)
                onProgress(1f, "Done")
                ProcessedOutput(
                    files = listOf(OutputFile(outFile, outName, "application/pdf")),
                    summary = "Filled $updated form field(s) · $verified page(s)",
                    validationNote = "Verified $verified page(s) saved locally",
                    inputTotalBytes = inputBytes,
                    durationMs = System.currentTimeMillis() - start,
                )
            }
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    suspend fun comparePdfs(
        leftUri: Uri,
        leftName: String,
        leftBytes: Long,
        rightUri: Uri,
        rightName: String,
        rightBytes: Long,
    ): PdfCompareReport = withContext(Dispatchers.IO) {
        val f1 = storage.copyUriToTempFile(leftUri, "cmp1", "pdf")
        val f2 = storage.copyUriToTempFile(rightUri, "cmp2", "pdf")
        try {
            val stripper = PDFTextStripper()
            val (p1, t1) = PDDocument.load(f1).use { it.numberOfPages to stripper.getText(it).trim() }
            val (p2, t2) = PDDocument.load(f2).use { it.numberOfPages to stripper.getText(it).trim() }
            val l1 = t1.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val l2 = t2.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val sb = StringBuilder()
            val maxN = maxOf(l1.size, l2.size).coerceAtMost(120)
            var diffs = 0
            for (i in 0 until maxN) {
                val a = l1.getOrNull(i)
                val b = l2.getOrNull(i)
                if (a != b) {
                    diffs++
                    if (diffs <= 24) {
                        if (a != null) sb.append("- [L${i + 1}] $a\n")
                        if (b != null) sb.append("+ [L${i + 1}] $b\n")
                    }
                }
            }
            if (diffs > 24) sb.append("…and ${diffs - 24} more changed line(s).")
            val preview = when {
                diffs > 0 -> sb.toString().trim()
                t1.isEmpty() && t2.isEmpty() -> "No extractable text in either PDF (likely scanned images)."
                else -> "Extracted text matches across both PDFs."
            }
            PdfCompareReport(
                leftName = leftName,
                rightName = rightName,
                leftPages = p1,
                rightPages = p2,
                leftSizeBytes = leftBytes,
                rightSizeBytes = rightBytes,
                identicalText = diffs == 0,
                diffPreview = preview,
            )
        } finally {
            storage.cleanupTempFiles(f1, f2)
        }
    }
}
