package com.fileflow.studio.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import com.fileflow.studio.data.model.OutputFile
import com.fileflow.studio.data.model.ProcessedOutput
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume

class DocumentConverter(
    private val context: Context,
    private val storage: FileStorageManager,
) {

    suspend fun extractPdfText(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val temp = storage.copyUriToTempFile(uri, "txt", "pdf")
        try {
            onProgress(0.35f, "Extracting text locally…")
            val (pages, text) = PDDocument.load(temp).use { doc ->
                val stripper = PDFTextStripper()
                doc.numberOfPages to stripper.getText(doc).trim()
            }
            val outName = "${inputName.substringBeforeLast('.')}.txt"
            val outFile = storage.createOutputFile(outName)
            val content = text.ifBlank { "(No selectable text found. This PDF may contain scanned images.)" }
            outFile.writeText(content, Charsets.UTF_8)
            val words = if (text.isBlank()) 0 else text.split(Regex("\\s+")).size
            onProgress(1f, "Done")
            ProcessedOutput(
                files = listOf(OutputFile(outFile, outName, "text/plain")),
                summary = "Extracted $words word(s) from $pages page(s)",
                validationNote = "Saved UTF-8 .txt (${FileStorageManager.formatBytes(outFile.length())})",
                inputTotalBytes = inputBytes,
                durationMs = System.currentTimeMillis() - start,
                textContent = content,
            )
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    suspend fun pdfToDocx(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val temp = storage.copyUriToTempFile(uri, "p2d", "pdf")
        try {
            onProgress(0.3f, "Reading PDF text paragraphs…")
            val (pages, text) = PDDocument.load(temp).use { doc ->
                doc.numberOfPages to PDFTextStripper().getText(doc)
            }
            val paragraphs = text.lines().map { it.trimEnd() }
            onProgress(0.7f, "Building OOXML .docx archive…")
            val outName = "${inputName.substringBeforeLast('.')}.docx"
            val outFile = storage.createOutputFile(outName)
            writeMinimalDocx(outFile, paragraphs.ifEmpty { listOf("(No extractable text found.)") })
            onProgress(1f, "Done")
            ProcessedOutput(
                files = listOf(OutputFile(outFile, outName, FileStorageManager.guessMimeFromName(outName))),
                summary = "Created editable DOCX from $pages page(s) (${paragraphs.size} lines)",
                validationNote = "Basic text-only conversion · layout/fonts simplified",
                inputTotalBytes = inputBytes,
                durationMs = System.currentTimeMillis() - start,
            )
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    suspend fun pdfToXlsx(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val temp = storage.copyUriToTempFile(uri, "p2x", "pdf")
        try {
            onProgress(0.3f, "Scanning text rows & tabular columns…")
            val text = PDDocument.load(temp).use { PDFTextStripper().getText(it) }
            val rows = text.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { line ->
                    when {
                        line.contains('\t') -> line.split('\t').map { it.trim() }
                        line.contains(Regex("\\s{2,}")) -> line.split(Regex("\\s{2,}")).map { it.trim() }
                        else -> listOf(line)
                    }
                }
            onProgress(0.75f, "Writing OOXML .xlsx workbook…")
            val outName = "${inputName.substringBeforeLast('.')}.xlsx"
            val outFile = storage.createOutputFile(outName)
            writeMinimalXlsx(outFile, rows.ifEmpty { listOf(listOf("No extractable table text found")) })
            onProgress(1f, "Done")
            ProcessedOutput(
                files = listOf(OutputFile(outFile, outName, FileStorageManager.guessMimeFromName(outName))),
                summary = "Exported ${rows.size} row(s) to XLSX workbook",
                validationNote = "Basic whitespace/tab table split · review complex tables",
                inputTotalBytes = inputBytes,
                durationMs = System.currentTimeMillis() - start,
            )
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    suspend fun pdfToPptx(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val temp = storage.copyUriToTempFile(uri, "p2p", "pdf")
        try {
            val slideImages = mutableListOf<ByteArray>()
            ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val count = renderer.pageCount.coerceAtMost(40)
                    for (i in 0 until count) {
                        coroutineContext.ensureActive()
                        onProgress(i.toFloat() / (count + 1), "Rendering slide ${i + 1}/$count…")
                        renderer.openPage(i).use { page ->
                            val scale = 1280f / page.width.coerceAtLeast(1)
                            val w = 1280
                            val h = (page.height * scale).toInt().coerceIn(300, 1280)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val baos = ByteArrayOutputStream()
                            bmp.compress(Bitmap.CompressFormat.JPEG, 82, baos)
                            bmp.recycle()
                            slideImages.add(baos.toByteArray())
                        }
                    }
                }
            }
            onProgress(0.88f, "Packaging .pptx slides…")
            val outName = "${inputName.substringBeforeLast('.')}.pptx"
            val outFile = storage.createOutputFile(outName)
            writeImageSlidesPptx(outFile, slideImages)
            onProgress(1f, "Done")
            ProcessedOutput(
                files = listOf(OutputFile(outFile, outName, FileStorageManager.guessMimeFromName(outName))),
                summary = "Built ${slideImages.size}-slide PPTX deck · ${FileStorageManager.formatBytes(outFile.length())}",
                validationNote = "Page-based image slides (max 40 pages)",
                inputTotalBytes = inputBytes,
                durationMs = System.currentTimeMillis() - start,
            )
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    suspend fun docxToPdf(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val temp = storage.copyUriToTempFile(uri, "d2p", "docx")
        try {
            onProgress(0.3f, "Parsing DOCX XML locally…")
            val docXml = readZipEntryText(temp, "word/document.xml")
                ?: error("Invalid DOCX file (word/document.xml missing).")
            val paragraphs = parseDocxParagraphs(docXml)
            onProgress(0.7f, "Rendering paginated A4 PDF…")
            val outName = "${inputName.substringBeforeLast('.')}.pdf"
            val outFile = storage.createOutputFile(outName)
            val pages = renderTextLinesToPdf(outFile, inputName.substringBeforeLast('.'), paragraphs)
            onProgress(1f, "Done")
            ProcessedOutput(
                files = listOf(OutputFile(outFile, outName, "application/pdf")),
                summary = "Converted DOCX → $pages PDF page(s)",
                validationNote = "Basic text parser · tables/images/custom fonts simplified",
                inputTotalBytes = inputBytes,
                durationMs = System.currentTimeMillis() - start,
            )
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    suspend fun xlsxToPdf(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val temp = storage.copyUriToTempFile(uri, "x2p", "xlsx")
        try {
            onProgress(0.3f, "Reading XLSX shared strings & sheet…")
            val sharedXml = readZipEntryText(temp, "xl/sharedStrings.xml")
            val sheetXml = readZipEntryText(temp, "xl/worksheets/sheet1.xml")
                ?: error("Invalid XLSX file (sheet1.xml missing).")
            val sharedStrings = if (sharedXml != null) parseSharedStrings(sharedXml) else emptyList()
            val rows = parseXlsxRows(sheetXml, sharedStrings)
            onProgress(0.7f, "Rendering spreadsheet grid to PDF…")
            val outName = "${inputName.substringBeforeLast('.')}.pdf"
            val outFile = storage.createOutputFile(outName)
            val pages = renderGridToLandscapePdf(outFile, inputName.substringBeforeLast('.'), rows)
            onProgress(1f, "Done")
            ProcessedOutput(
                files = listOf(OutputFile(outFile, outName, "application/pdf")),
                summary = "Rendered ${rows.size} row(s) onto $pages landscape PDF page(s)",
                validationNote = "First sheet only · cached formula values",
                inputTotalBytes = inputBytes,
                durationMs = System.currentTimeMillis() - start,
            )
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    suspend fun pptxToPdf(
        uri: Uri,
        inputName: String,
        inputBytes: Long,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val temp = storage.copyUriToTempFile(uri, "pp2p", "pptx")
        try {
            onProgress(0.35f, "Reading slide XML entries…")
            val slides = readAllSlideTexts(temp)
            require(slides.isNotEmpty()) { "No readable slides found in PPTX." }
            onProgress(0.7f, "Drawing ${slides.size} widescreen PDF slide(s)…")
            val outName = "${inputName.substringBeforeLast('.')}.pdf"
            val outFile = storage.createOutputFile(outName)
            renderSlidesToPdf(outFile, slides)
            onProgress(1f, "Done")
            ProcessedOutput(
                files = listOf(OutputFile(outFile, outName, "application/pdf")),
                summary = "Converted ${slides.size} slide(s) to 16:9 PDF",
                validationNote = "Extracted text content only · themes/media omitted",
                inputTotalBytes = inputBytes,
                durationMs = System.currentTimeMillis() - start,
            )
        } finally {
            storage.cleanupTempFiles(temp)
        }
    }

    /**
     * Sandboxed offline HTML -> PDF using WebView with network & JS disabled.
     */
    suspend fun htmlToPdf(
        htmlContent: String,
        baseFileName: String,
        inputBytes: Long,
        onProgress: (Float, String) -> Unit,
    ): ProcessedOutput = withContext(Dispatchers.Main) {
        val start = System.currentTimeMillis()
        require(htmlContent.isNotBlank()) { "Provide HTML content or choose an .html file." }
        onProgress(0.25f, "Rendering HTML in offline sandbox…")
        val webView = WebView(context).apply {
            settings.javaScriptEnabled = false
            settings.blockNetworkLoads = true
            settings.blockNetworkImage = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        }
        try {
            suspendCancellableCoroutine<Unit> { cont ->
                webView.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: android.webkit.WebResourceRequest?,
                    ): android.webkit.WebResourceResponse? {
                        val scheme = request?.url?.scheme?.lowercase().orEmpty()
                        return if (scheme == "data" || scheme == "about") {
                            null
                        } else {
                            // Hard-block all remote/file/content requests inside HTML converter
                            android.webkit.WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
                        }
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: android.webkit.WebResourceRequest?,
                    ): Boolean = true

                    override fun onPageFinished(view: WebView?, url: String?) {
                        if (cont.isActive) cont.resume(Unit)
                    }
                }
                webView.loadDataWithBaseURL(null, htmlContent, "text/html", "UTF-8", null)
            }
            val pageW = 595
            val pageH = 842
            val widthSpec = View.MeasureSpec.makeMeasureSpec(pageW * 2, View.MeasureSpec.EXACTLY)
            val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            webView.measure(widthSpec, heightSpec)
            val contentH = webView.measuredHeight.coerceAtLeast(pageH * 2)
            webView.layout(0, 0, pageW * 2, contentH)

            onProgress(0.7f, "Exporting paginated PDF…")
            val doc = PdfDocument()
            try {
                val sliceH = pageH * 2
                val totalPages = ((contentH + sliceH - 1) / sliceH).coerceIn(1, 30)
                for (i in 0 until totalPages) {
                    val info = PdfDocument.PageInfo.Builder(pageW, pageH, i + 1).create()
                    val page = doc.startPage(info)
                    page.canvas.save()
                    page.canvas.scale(0.5f, 0.5f)
                    page.canvas.translate(0f, -(i * sliceH).toFloat())
                    webView.draw(page.canvas)
                    page.canvas.restore()
                    doc.finishPage(page)
                }
                val clean = "${baseFileName.substringBeforeLast('.')}.pdf"
                val outFile = storage.createOutputFile(clean)
                withContext(Dispatchers.IO) {
                    FileOutputStream(outFile).use { doc.writeTo(it) }
                }
                onProgress(1f, "Done")
                ProcessedOutput(
                    files = listOf(OutputFile(outFile, clean, "application/pdf")),
                    summary = "Rendered offline HTML → $totalPages PDF page(s)",
                    validationNote = "JS & network blocked · ${FileStorageManager.formatBytes(outFile.length())}",
                    inputTotalBytes = inputBytes.coerceAtLeast(htmlContent.toByteArray().size.toLong()),
                    durationMs = System.currentTimeMillis() - start,
                )
            } finally {
                doc.close()
            }
        } finally {
            webView.destroy()
        }
    }

    // --- OOXML helpers ---

    private fun xmlEscape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun writeMinimalDocx(outFile: File, paragraphs: List<String>) {
        val bodyXml = buildString {
            paragraphs.forEach { p ->
                append("<w:p><w:r><w:t xml:space=\"preserve\">${xmlEscape(p)}</w:t></w:r></w:p>")
            }
        }
        val documentXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
<w:body>$bodyXml<w:sectPr/></w:body></w:document>"""

        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Default Extension="xml" ContentType="application/xml"/>
<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
</Types>"""

        val rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"""

        ZipOutputStream(FileOutputStream(outFile)).use { zos ->
            putTextEntry(zos, "[Content_Types].xml", contentTypes)
            putTextEntry(zos, "_rels/.rels", rels)
            putTextEntry(zos, "word/document.xml", documentXml)
        }
    }

    private fun writeMinimalXlsx(outFile: File, rows: List<List<String>>) {
        val sheetData = buildString {
            rows.forEachIndexed { rIdx, row ->
                append("<row r=\"${rIdx + 1}\">")
                row.forEachIndexed { cIdx, cell ->
                    val colRef = colIndexToLetter(cIdx) + (rIdx + 1)
                    append("<c r=\"$colRef\" t=\"inlineStr\"><is><t>${xmlEscape(cell)}</t></is></c>")
                }
                append("</row>")
            }
        }
        val sheetXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
<sheetData>$sheetData</sheetData></worksheet>"""

        val workbookXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
<sheets><sheet name="Sheet1" sheetId="1" r:id="rId1"/></sheets></workbook>"""

        val wbRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
</Relationships>"""

        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Default Extension="xml" ContentType="application/xml"/>
<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
</Types>"""

        val rootRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

        ZipOutputStream(FileOutputStream(outFile)).use { zos ->
            putTextEntry(zos, "[Content_Types].xml", contentTypes)
            putTextEntry(zos, "_rels/.rels", rootRels)
            putTextEntry(zos, "xl/workbook.xml", workbookXml)
            putTextEntry(zos, "xl/_rels/workbook.xml.rels", wbRels)
            putTextEntry(zos, "xl/worksheets/sheet1.xml", sheetXml)
        }
    }

    private fun writeImageSlidesPptx(outFile: File, slideImages: List<ByteArray>) {
        val count = slideImages.size
        val slideOverrides = (1..count).joinToString("") {
            "<Override PartName=\"/ppt/slides/slide$it.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>"
        }
        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Default Extension="xml" ContentType="application/xml"/>
<Default Extension="jpg" ContentType="image/jpeg"/>
<Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/>
$slideOverrides
</Types>"""

        val rootRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/>
</Relationships>"""

        val sldIds = (1..count).joinToString("") { "<p:sldId id=\"${255 + it}\" r:id=\"rId$it\"/>" }
        val presXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:presentation xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
<p:sldIdLst>$sldIds</p:sldIdLst>
<p:sldSz cx="9144000" cy="6858000" type="screen4x3"/>
<p:notesSz cx="6858000" cy="9144000"/>
</p:presentation>"""

        val presRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
${(1..count).joinToString("") { "<Relationship Id=\"rId$it\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide\" Target=\"slides/slide$it.xml\"/>" }}
</Relationships>"""

        ZipOutputStream(FileOutputStream(outFile)).use { zos ->
            putTextEntry(zos, "[Content_Types].xml", contentTypes)
            putTextEntry(zos, "_rels/.rels", rootRels)
            putTextEntry(zos, "ppt/presentation.xml", presXml)
            putTextEntry(zos, "ppt/_rels/presentation.xml.rels", presRels)
            slideImages.forEachIndexed { idx, bytes ->
                val n = idx + 1
                zos.putNextEntry(ZipEntry("ppt/media/image$n.jpg"))
                zos.write(bytes)
                zos.closeEntry()

                val slideXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
<p:cSld><p:spTree>
<p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
<p:grpSpPr/>
<p:pic><p:nvPicPr><p:cNvPr id="2" name="Slide$n"/><p:cNvPicPr/><p:nvPr/></p:nvPicPr>
<p:blipFill><a:blip r:embed="rId1"/><a:stretch><a:fillRect/></a:stretch></p:blipFill>
<p:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="9144000" cy="6858000"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr></p:pic>
</p:spTree></p:cSld></p:sld>"""
                val slideRel = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/image$n.jpg"/>
</Relationships>"""
                putTextEntry(zos, "ppt/slides/slide$n.xml", slideXml)
                putTextEntry(zos, "ppt/slides/_rels/slide$n.xml.rels", slideRel)
            }
        }
    }

    private fun putTextEntry(zos: ZipOutputStream, path: String, content: String) {
        zos.putNextEntry(ZipEntry(path))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    private fun colIndexToLetter(index: Int): String {
        var n = index
        val sb = StringBuilder()
        while (n >= 0) {
            sb.insert(0, ('A' + (n % 26)))
            n = n / 26 - 1
        }
        return sb.toString()
    }

    private fun readZipEntryText(file: File, targetPath: String): String? {
        ZipInputStream(file.inputStream()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name.equals(targetPath, ignoreCase = true)) {
                    return zis.readBytes().toString(Charsets.UTF_8)
                }
                entry = zis.nextEntry
            }
        }
        return null
    }

    private fun parseDocxParagraphs(xml: String): List<String> {
        val result = mutableListOf<String>()
        val parser = XmlPullParserFactory.newInstance().newPullParser().apply {
            setInput(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)), "UTF-8")
        }
        val current = StringBuilder()
        var inText = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val name = parser.name.substringAfter(':')
                    if (name == "t") inText = true
                }
                XmlPullParser.TEXT -> if (inText) current.append(parser.text)
                XmlPullParser.END_TAG -> {
                    val name = parser.name.substringAfter(':')
                    if (name == "t") inText = false
                    if (name == "p") {
                        result.add(current.toString())
                        current.clear()
                    }
                }
            }
            event = parser.next()
        }
        return result.ifEmpty { listOf("(Empty document)") }
    }

    private fun parseSharedStrings(xml: String): List<String> {
        val result = mutableListOf<String>()
        val parser = XmlPullParserFactory.newInstance().newPullParser().apply {
            setInput(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)), "UTF-8")
        }
        val current = StringBuilder()
        var inT = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> if (parser.name.substringAfter(':') == "t") inT = true
                XmlPullParser.TEXT -> if (inT) current.append(parser.text)
                XmlPullParser.END_TAG -> {
                    val n = parser.name.substringAfter(':')
                    if (n == "t") inT = false
                    if (n == "si") {
                        result.add(current.toString())
                        current.clear()
                    }
                }
            }
            event = parser.next()
        }
        return result
    }

    private fun parseXlsxRows(xml: String, shared: List<String>): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val parser = XmlPullParserFactory.newInstance().newPullParser().apply {
            setInput(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)), "UTF-8")
        }
        var currentRow = mutableListOf<String>()
        var cellType = ""
        var inVal = false
        val buf = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name.substringAfter(':')) {
                        "row" -> currentRow = mutableListOf()
                        "c" -> cellType = parser.getAttributeValue(null, "t").orEmpty()
                        "v", "t" -> { inVal = true; buf.clear() }
                    }
                }
                XmlPullParser.TEXT -> if (inVal) buf.append(parser.text)
                XmlPullParser.END_TAG -> {
                    when (parser.name.substringAfter(':')) {
                        "v", "t" -> inVal = false
                        "c" -> {
                            val raw = buf.toString()
                            val v = if (cellType == "s") {
                                raw.toIntOrNull()?.let { shared.getOrNull(it) } ?: raw
                            } else raw
                            currentRow.add(v)
                            buf.clear()
                        }
                        "row" -> if (currentRow.isNotEmpty()) rows.add(currentRow)
                    }
                }
            }
            event = parser.next()
        }
        return rows
    }

    private fun readAllSlideTexts(file: File): List<List<String>> {
        val map = sortedMapOf<Int, String>()
        ZipInputStream(file.inputStream()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val m = Regex("ppt/slides/slide(\\d+)\\.xml").matchEntire(entry.name)
                if (m != null) {
                    val idx = m.groupValues[1].toIntOrNull() ?: 0
                    map[idx] = zis.readBytes().toString(Charsets.UTF_8)
                }
                entry = zis.nextEntry
            }
        }
        return map.values.map { parseXmlAllTextNodes(it) }
    }

    private fun parseXmlAllTextNodes(xml: String): List<String> {
        val lines = mutableListOf<String>()
        val parser = XmlPullParserFactory.newInstance().newPullParser().apply {
            setInput(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)), "UTF-8")
        }
        var inT = false
        val sb = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> if (parser.name.substringAfter(':') == "t") { inT = true; sb.clear() }
                XmlPullParser.TEXT -> if (inT) sb.append(parser.text)
                XmlPullParser.END_TAG -> if (parser.name.substringAfter(':') == "t") {
                    inT = false
                    val s = sb.toString().trim()
                    if (s.isNotEmpty()) lines.add(s)
                }
            }
            event = parser.next()
        }
        return lines.ifEmpty { listOf("(Slide has no extractable text)") }
    }

    private fun renderTextLinesToPdf(outFile: File, title: String, paragraphs: List<String>): Int {
        val pageW = 595
        val pageH = 842
        val margin = 42f
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(30, 35, 45); textSize = 11f }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(12, 18, 28); textSize = 16f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val wrapped = mutableListOf<String>()
        paragraphs.forEach { p ->
            if (p.isBlank()) wrapped.add("")
            else wrapped.addAll(wrapLine(p, bodyPaint, pageW - margin * 2))
        }
        val doc = PdfDocument()
        try {
            var y = margin + 20f
            var pageNum = 1
            var page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
            page.canvas.drawColor(Color.WHITE)
            page.canvas.drawText(title, margin, y, titlePaint)
            y += 28f
            wrapped.forEach { line ->
                if (y > pageH - margin) {
                    doc.finishPage(page)
                    pageNum++
                    page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
                    page.canvas.drawColor(Color.WHITE)
                    y = margin + 12f
                }
                page.canvas.drawText(line, margin, y, bodyPaint)
                y += 16f
            }
            doc.finishPage(page)
            FileOutputStream(outFile).use { doc.writeTo(it) }
            return pageNum
        } finally {
            doc.close()
        }
    }

    private fun renderGridToLandscapePdf(outFile: File, title: String, rows: List<List<String>>): Int {
        val pageW = 842
        val pageH = 595
        val margin = 28f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(25, 30, 40); textSize = 8.5f }
        val borderPaint = Paint().apply { color = Color.rgb(210, 218, 228); style = Paint.Style.STROKE; strokeWidth = 0.7f }
        val headerBg = Paint().apply { color = Color.rgb(235, 242, 250) }
        val maxCols = (rows.maxOfOrNull { it.size } ?: 1).coerceIn(1, 10)
        val colW = (pageW - margin * 2) / maxCols
        val rowH = 19f
        val doc = PdfDocument()
        try {
            val rowsPerPage = ((pageH - margin * 2 - 26f) / rowH).toInt().coerceAtLeast(1)
            val chunks = rows.ifEmpty { listOf(listOf("Empty sheet")) }.chunked(rowsPerPage)
            chunks.forEachIndexed { idx, chunk ->
                val page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, idx + 1).create())
                val c = page.canvas
                c.drawColor(Color.WHITE)
                c.drawText("$title — Page ${idx + 1}/${chunks.size}", margin, margin + 12f, paint)
                var y = margin + 24f
                chunk.forEachIndexed { rLocal, row ->
                    if (idx == 0 && rLocal == 0) {
                        c.drawRect(margin, y, pageW - margin, y + rowH, headerBg)
                    }
                    for (col in 0 until maxCols) {
                        val x = margin + col * colW
                        c.drawRect(x, y, x + colW, y + rowH, borderPaint)
                        val txt = row.getOrNull(col).orEmpty().take(24)
                        c.drawText(txt, x + 4f, y + 13f, paint)
                    }
                    y += rowH
                }
                doc.finishPage(page)
            }
            FileOutputStream(outFile).use { doc.writeTo(it) }
            return chunks.size
        } finally {
            doc.close()
        }
    }

    private fun renderSlidesToPdf(outFile: File, slides: List<List<String>>) {
        val w = 960
        val h = 540
        val bgPaint = Paint().apply { color = Color.rgb(18, 22, 30) }
        val accentPaint = Paint().apply { color = Color.rgb(56, 189, 248) }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = 26f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(210, 218, 230); textSize = 15f }
        val doc = PdfDocument()
        try {
            slides.forEachIndexed { idx, lines ->
                val page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, idx + 1).create())
                val c = page.canvas
                c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)
                c.drawRect(0f, 0f, 8f, h.toFloat(), accentPaint)
                val title = lines.firstOrNull().orEmpty().take(60)
                c.drawText(title, 48f, 86f, titlePaint)
                var y = 138f
                lines.drop(1).forEach { l ->
                    wrapLine(l, bodyPaint, w - 108f).forEach { wl ->
                        if (y < h - 48f) {
                            c.drawText("• $wl", 56f, y, bodyPaint)
                            y += 24f
                        }
                    }
                }
                c.drawText("Slide ${idx + 1} / ${slides.size}", w - 130f, h - 24f, bodyPaint)
                doc.finishPage(page)
            }
            FileOutputStream(outFile).use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    private fun wrapLine(text: String, paint: Paint, maxWidth: Float): List<String> {
        val out = mutableListOf<String>()
        val words = text.split(" ")
        var line = StringBuilder()
        words.forEach { word ->
            val candidate = if (line.isEmpty()) word else "$line $word"
            if (paint.measureText(candidate) <= maxWidth) {
                line.clear().append(candidate)
            } else {
                if (line.isNotEmpty()) out.add(line.toString())
                line = StringBuilder(word)
            }
        }
        if (line.isNotEmpty()) out.add(line.toString())
        return out.ifEmpty { listOf("") }
    }
}
