package com.fileflow.studio.ui.screens.workspace

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.fileflow.studio.data.model.LocalInputFile
import com.fileflow.studio.data.model.ToolId
import com.fileflow.studio.processing.*
import com.fileflow.studio.ui.MainViewModel
import com.fileflow.studio.ui.components.SignaturePadCanvas
import com.fileflow.studio.ui.components.renderSignatureToBitmap
import com.fileflow.studio.ui.theme.NothingRed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.roundToInt

@Composable
fun PdfToolControls(
    toolId: ToolId,
    inputs: List<LocalInputFile>,
    viewModel: MainViewModel,
    isRunning: Boolean,
) {
    val first = inputs.firstOrNull() ?: return
    val pdf = viewModel.container.pdfProcessor
    val adv = pdf.advanced

    var pageCount by remember { mutableIntStateOf(0) }
    var metaInfo by remember { mutableStateOf<PdfMetadataInfo?>(null) }
    var formFields by remember { mutableStateOf<List<PdfFormFieldInfo>>(emptyList()) }
    var formEdits by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var compareReport by remember { mutableStateOf<PdfCompareReport?>(null) }
    var compareError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(first.uri, toolId) {
        if (toolId != ToolId.IMG_TO_PDF) {
            withContext(Dispatchers.IO) {
                pageCount = pdf.getPdfPageCount(first.uri)
            }
        }
        if (toolId == ToolId.PDF_METADATA) {
            runCatching { adv.readMetadata(first.uri, first.sizeBytes) }.onSuccess { metaInfo = it }
        }
        if (toolId == ToolId.PDF_FORM_FILL) {
            runCatching { adv.readFormFields(first.uri) }.onSuccess { fields ->
                formFields = fields
                formEdits = fields.associate { it.fullyQualifiedName to it.value }
            }
        }
    }

    // Common states
    var outName by remember { mutableStateOf("fileflow_output.pdf") }
    var rangeSpec by remember { mutableStateOf("1-2") }
    var everyN by remember { mutableStateOf("") }
    var organized by remember(pageCount) {
        mutableStateOf((0 until pageCount).map { OrganizedPageItem(UUID.randomUUID().toString(), it) })
    }
    var cropMargin by remember { mutableFloatStateOf(24f) }
    var compressDpi by remember { mutableFloatStateOf(120f) }
    var compressQuality by remember { mutableFloatStateOf(65f) }
    var exportFmt by remember { mutableStateOf(ImageOutFormat.JPG) }
    var exportDpi by remember { mutableFloatStateOf(150f) }
    var pagePreset by remember { mutableStateOf(PdfPageSizePreset.A4) }
    var imgMargin by remember { mutableFloatStateOf(16f) }
    var numPos by remember { mutableStateOf(PageNumberPosition.BOTTOM_CENTER) }
    var numStart by remember { mutableStateOf("1") }
    var wmText by remember { mutableStateOf("CONFIDENTIAL") }
    var wmOpacity by remember { mutableFloatStateOf(0.28f) }
    var wmDiagonal by remember { mutableStateOf(true) }
    var userPass by remember { mutableStateOf("") }
    var ownerPass by remember { mutableStateOf("") }
    var sigStrokes by remember { mutableStateOf<List<List<Offset>>>(emptyList()) }
    var sigSize by remember { mutableStateOf(IntSize.Zero) }
    var targetPage by remember { mutableStateOf("1") }
    var sigY by remember { mutableFloatStateOf(0.82f) }
    var noteText by remember { mutableStateOf("") }
    var addHighlight by remember { mutableStateOf(true) }
    var redactTop by remember { mutableFloatStateOf(0.30f) }
    var redactBottom by remember { mutableFloatStateOf(0.42f) }
    var metaTitle by remember(metaInfo) { mutableStateOf(metaInfo?.title.orEmpty()) }
    var metaAuthor by remember(metaInfo) { mutableStateOf(metaInfo?.author.orEmpty()) }
    var metaSubject by remember(metaInfo) { mutableStateOf(metaInfo?.subject.orEmpty()) }

    if (toolId != ToolId.IMG_TO_PDF && pageCount > 0) {
        Text(
            "${first.displayName} · $pageCount page(s) · ${FileStorageManager.formatBytes(first.sizeBytes)}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    when (toolId) {
        ToolId.PDF_MERGE -> {
            Text("Files to merge (${inputs.size}):", style = MaterialTheme.typography.titleSmall)
            inputs.forEachIndexed { i, f ->
                Text("${i + 1}. ${f.displayName} (${FileStorageManager.formatBytes(f.sizeBytes)})", style = MaterialTheme.typography.bodySmall)
            }
            OutlinedTextField(
                value = outName, onValueChange = { outName = it },
                label = { Text("Output PDF name") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
            )
            RunButton("Merge ${inputs.size} PDFs", !isRunning && inputs.size >= 2) {
                viewModel.runToolJob(toolId, "${inputs.size} PDFs") { onP ->
                    pdf.mergePdfs(inputs.map { it.uri to (it.displayName to it.sizeBytes) }, outName, onP)
                }
            }
        }

        ToolId.PDF_SPLIT -> {
            OutlinedTextField(
                value = rangeSpec, onValueChange = { rangeSpec = it },
                label = { Text("Page ranges (e.g. 1-2, 4)") },
                supportingText = { Text("Leave blank to split every page individually") },
                singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
            )
            OutlinedTextField(
                value = everyN, onValueChange = { everyN = it.filter { ch -> ch.isDigit() } },
                label = { Text("Or split every N pages (optional)") },
                singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
            )
            RunButton("Split PDF", !isRunning) {
                viewModel.runToolJob(toolId, first.displayName) { onP ->
                    pdf.splitPdf(first.uri, first.displayName, first.sizeBytes, rangeSpec, everyN.toIntOrNull() ?: 0, onP)
                }
            }
        }

        ToolId.PDF_ORGANIZE -> {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Pages (${organized.size})", style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = { organized = organized + OrganizedPageItem(UUID.randomUUID().toString(), -1, 0, isBlank = true) }) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("Insert Blank")
                }
            }
            organized.forEachIndexed { idx, item ->
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (item.isBlank) "Blank Page" else "Orig p.${item.originalIndex + 1} (${item.rotationDelta}°)",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(enabled = idx > 0, onClick = {
                            val m = organized.toMutableList()
                            m[idx] = m[idx - 1].also { m[idx - 1] = m[idx] }
                            organized = m
                        }) { Icon(Icons.Outlined.ArrowUpward, contentDescription = "Move up", modifier = Modifier.size(18.dp)) }
                        IconButton(enabled = idx < organized.lastIndex, onClick = {
                            val m = organized.toMutableList()
                            m[idx] = m[idx + 1].also { m[idx + 1] = m[idx] }
                            organized = m
                        }) { Icon(Icons.Outlined.ArrowDownward, contentDescription = "Move down", modifier = Modifier.size(18.dp)) }
                        IconButton(onClick = {
                            organized = organized.mapIndexed { i, p -> if (i == idx) p.copy(rotationDelta = (p.rotationDelta + 90) % 360) else p }
                        }) { Icon(Icons.Outlined.RotateRight, contentDescription = "Rotate 90°", modifier = Modifier.size(18.dp)) }
                        IconButton(enabled = organized.size > 1, onClick = {
                            organized = organized.toMutableList().apply { removeAt(idx) }
                        }) { Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove page", tint = NothingRed, modifier = Modifier.size(18.dp)) }
                    }
                }
            }
            RunButton("Save Organized PDF", !isRunning && organized.isNotEmpty()) {
                viewModel.runToolJob(toolId, first.displayName) { onP ->
                    pdf.organizePages(first.uri, first.displayName, first.sizeBytes, organized, onProgress = onP)
                }
            }
        }

        ToolId.PDF_CROP -> {
            LabeledSlider("Trim margin (all sides)", "${cropMargin.roundToInt()} pt", cropMargin, 4f..96f) { cropMargin = it }
            RunButton("Crop PDF Pages", !isRunning) {
                viewModel.runToolJob(toolId, first.displayName) { onP ->
                    pdf.cropPdf(first.uri, first.displayName, first.sizeBytes, cropMargin, cropMargin, cropMargin, cropMargin, onP)
                }
            }
        }

        ToolId.PDF_COMPRESS -> {
            LabeledSlider("Render DPI", "${compressDpi.roundToInt()} DPI", compressDpi, 72f..180f) { compressDpi = it }
            LabeledSlider("JPEG Quality", "${compressQuality.roundToInt()}%", compressQuality, 30f..88f) { compressQuality = it }
            RunButton("Compress PDF", !isRunning) {
                viewModel.runToolJob(toolId, first.displayName) { onP ->
                    pdf.compressPdf(first.uri, first.displayName, first.sizeBytes, compressDpi.roundToInt(), compressQuality.roundToInt(), onP)
                }
            }
        }

        ToolId.PDF_TO_IMAGES -> {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ImageOutFormat.JPG, ImageOutFormat.PNG).forEach { f ->
                    FilterChip(selected = exportFmt == f, onClick = { exportFmt = f }, label = { Text(f.label) })
                }
            }
            LabeledSlider("Resolution", "${exportDpi.roundToInt()} DPI", exportDpi, 72f..250f) { exportDpi = it }
            OutlinedTextField(
                value = rangeSpec, onValueChange = { rangeSpec = it },
                label = { Text("Pages (blank = all pages)") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
            )
            RunButton("Convert PDF to ${exportFmt.label}", !isRunning) {
                viewModel.runToolJob(toolId, first.displayName) { onP ->
                    pdf.pdfToImages(first.uri, first.displayName, first.sizeBytes, exportFmt, exportDpi.roundToInt(), rangeSpec, onP)
                }
            }
        }

        ToolId.IMG_TO_PDF -> {
            Text("${inputs.size} image(s) selected", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PdfPageSizePreset.entries.forEach { p ->
                    FilterChip(selected = pagePreset == p, onClick = { pagePreset = p }, label = { Text(p.label) })
                }
            }
            if (pagePreset != PdfPageSizePreset.FIT_IMAGE) {
                LabeledSlider("Page margin", "${imgMargin.roundToInt()} pt", imgMargin, 0f..48f) { imgMargin = it }
            }
            OutlinedTextField(
                value = outName, onValueChange = { outName = it },
                label = { Text("Output PDF name") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
            )
            RunButton("Create PDF from ${inputs.size} Image(s)", !isRunning) {
                viewModel.runToolJob(toolId, "${inputs.size} image(s)") { onP ->
                    pdf.imagesToPdf(inputs.map { it.uri to (it.displayName to it.sizeBytes) }, viewModel.container.imageProcessor, pagePreset, imgMargin, outName, onP)
                }
            }
        }

        ToolId.PDF_PAGE_NUMBERS -> {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Position", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PageNumberPosition.entries.take(2).forEach { p ->
                        FilterChip(selected = numPos == p, onClick = { numPos = p }, label = { Text(p.label) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PageNumberPosition.entries.drop(2).forEach { p ->
                        FilterChip(selected = numPos == p, onClick = { numPos = p }, label = { Text(p.label) })
                    }
                }
            }
            OutlinedTextField(
                value = numStart, onValueChange = { numStart = it.filter { ch -> ch.isDigit() } },
                label = { Text("Starting number") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
            )
            RunButton("Stamp Page Numbers", !isRunning) {
                viewModel.runToolJob(toolId, first.displayName) { onP ->
                    pdf.addPageNumbers(first.uri, first.displayName, first.sizeBytes, numPos, 10f, numStart.toIntOrNull() ?: 1, onP)
                }
            }
        }

        ToolId.PDF_WATERMARK -> {
            OutlinedTextField(
                value = wmText, onValueChange = { wmText = it },
                label = { Text("Watermark text") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
            )
            LabeledSlider("Opacity", "${(wmOpacity * 100).roundToInt()}%", wmOpacity, 0.1f..0.8f) { wmOpacity = it }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text("Diagonal layout", style = MaterialTheme.typography.titleSmall)
                Switch(checked = wmDiagonal, onCheckedChange = { wmDiagonal = it })
            }
            RunButton("Add Watermark", !isRunning && wmText.isNotBlank()) {
                viewModel.runToolJob(toolId, first.displayName) { onP ->
                    pdf.addTextWatermark(first.uri, first.displayName, first.sizeBytes, wmText, wmOpacity, 44f, wmDiagonal, onP)
                }
            }
        }

        ToolId.PDF_PROTECT -> {
            OutlinedTextField(
                value = userPass, onValueChange = { userPass = it },
                label = { Text("Password to open PDF") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
            )
            OutlinedTextField(
                value = ownerPass, onValueChange = { ownerPass = it },
                label = { Text("Owner password (optional)") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
            )
            RunButton("Encrypt PDF Locally", !isRunning && userPass.isNotEmpty()) {
                viewModel.runToolJob(toolId, first.displayName) { onP ->
                    adv.protectPdf(first.uri, first.displayName, first.sizeBytes, userPass, ownerPass, onP)
                }
            }
        }

        ToolId.PDF_UNLOCK -> {
            OutlinedTextField(
                value = userPass, onValueChange = { userPass = it },
                label = { Text("Current PDF password") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
            )
            RunButton("Remove Password", !isRunning && userPass.isNotEmpty()) {
                viewModel.runToolJob(toolId, first.displayName) { onP ->
                    adv.unlockPdf(first.uri, first.displayName, first.sizeBytes, userPass, onP)
                }
            }
        }

        ToolId.PDF_SIGN -> {
            SignaturePadCanvas(onSignatureChanged = { strokes, size -> sigStrokes = strokes; sigSize = size })
            OutlinedTextField(
                value = targetPage, onValueChange = { targetPage = it.filter { ch -> ch.isDigit() } },
                label = { Text("Page to sign (1–${pageCount.coerceAtLeast(1)})") },
                singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
            )
            LabeledSlider("Vertical position", "${(sigY * 100).roundToInt()}% down", sigY, 0.15f..0.9f) { sigY = it }
            RunButton("Stamp Signature onto PDF", !isRunning && sigStrokes.isNotEmpty()) {
                val bmp = renderSignatureToBitmap(sigStrokes, sigSize)
                if (bmp != null) {
                    viewModel.runToolJob(toolId, first.displayName) { onP ->
                        val res = adv.signPdf(first.uri, first.displayName, first.sizeBytes, bmp, targetPage.toIntOrNull() ?: 1, 0.68f, sigY, 0.34f, onP)
                        bmp.recycle()
                        res
                    }
                }
            }
        }

        ToolId.PDF_ANNOTATE -> {
            OutlinedTextField(
                value = targetPage, onValueChange = { targetPage = it.filter { ch -> ch.isDigit() } },
                label = { Text("Page number") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
            )
            OutlinedTextField(
                value = noteText, onValueChange = { noteText = it },
                label = { Text("Annotation text") }, modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text("Add yellow highlight bar", style = MaterialTheme.typography.titleSmall)
                Switch(checked = addHighlight, onCheckedChange = { addHighlight = it })
            }
            LabeledSlider("Vertical placement", "${(sigY * 100).roundToInt()}%", sigY, 0.1f..0.9f) { sigY = it }
            RunButton("Save Annotated PDF", !isRunning) {
                viewModel.runToolJob(toolId, first.displayName) { onP ->
                    adv.annotatePdf(first.uri, first.displayName, first.sizeBytes, targetPage.toIntOrNull() ?: 1, noteText, addHighlight, sigY, onP)
                }
            }
        }

        ToolId.PDF_REDACT -> {
            OutlinedTextField(
                value = targetPage, onValueChange = { targetPage = it.filter { ch -> ch.isDigit() } },
                label = { Text("Page to redact") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
            )
            LabeledSlider("Band top", "${(redactTop * 100).roundToInt()}%", redactTop, 0.05f..0.85f) {
                redactTop = it; if (redactBottom < it + 0.05f) redactBottom = (it + 0.08f).coerceAtMost(0.98f)
            }
            LabeledSlider("Band bottom", "${(redactBottom * 100).roundToInt()}%", redactBottom, 0.1f..0.98f) {
                redactBottom = it.coerceAtLeast(redactTop + 0.05f)
            }
            RunButton("Permanently Redact Page", !isRunning) {
                viewModel.runToolJob(toolId, first.displayName) { onP ->
                    adv.redactPdf(first.uri, first.displayName, first.sizeBytes, targetPage.toIntOrNull() ?: 1, 0.06f, redactTop, 0.94f, redactBottom, onP)
                }
            }
        }

        ToolId.PDF_METADATA -> {
            metaInfo?.let { info ->
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("PDF v${info.pdfVersion} · ${info.pageCount} page(s) · Encrypted: ${info.isEncrypted}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        if (info.creator.isNotBlank()) Text("Creator: ${info.creator}", style = MaterialTheme.typography.bodySmall)
                        if (info.producer.isNotBlank()) Text("Producer: ${info.producer}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            OutlinedTextField(value = metaTitle, onValueChange = { metaTitle = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
            OutlinedTextField(value = metaAuthor, onValueChange = { metaAuthor = it }, label = { Text("Author") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
            OutlinedTextField(value = metaSubject, onValueChange = { metaSubject = it }, label = { Text("Subject") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        viewModel.runToolJob(toolId, first.displayName) { onP ->
                            adv.updateOrStripMetadata(first.uri, first.displayName, first.sizeBytes, metaTitle, metaAuthor, metaSubject, stripAll = false, onP)
                        }
                    },
                    enabled = !isRunning, modifier = Modifier.weight(1f),
                ) { Text("Save Metadata") }
                OutlinedButton(
                    onClick = {
                        viewModel.runToolJob(toolId, first.displayName) { onP ->
                            adv.updateOrStripMetadata(first.uri, first.displayName, first.sizeBytes, "", "", "", stripAll = true, onP)
                        }
                    },
                    enabled = !isRunning, modifier = Modifier.weight(1f),
                ) { Text("Scrub All") }
            }
        }

        ToolId.PDF_FORM_FILL -> {
            if (formFields.isEmpty()) {
                Text(
                    "No interactive AcroForm fields were detected in this PDF. Try a fillable PDF form.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = NothingRed,
                )
            } else {
                formFields.forEach { field ->
                    OutlinedTextField(
                        value = formEdits[field.fullyQualifiedName] ?: "",
                        onValueChange = { v -> formEdits = formEdits + (field.fullyQualifiedName to v) },
                        label = { Text(field.fullyQualifiedName) },
                        enabled = !field.isReadOnly,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )
                }
                RunButton("Save Filled Form", !isRunning) {
                    viewModel.runToolJob(toolId, first.displayName) { onP ->
                        adv.fillFormFields(first.uri, first.displayName, first.sizeBytes, formEdits, onP)
                    }
                }
            }
        }

        ToolId.PDF_COMPARE -> {
            if (inputs.size < 2) {
                Text("Select exactly 2 PDFs to compare page count and extracted text locally.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val left = inputs[0]
                val right = inputs[1]
                LaunchedEffect(left.uri, right.uri) {
                    compareError = null
                    runCatching {
                        adv.comparePdfs(left.uri, left.displayName, left.sizeBytes, right.uri, right.displayName, right.sizeBytes)
                    }.onSuccess { compareReport = it }.onFailure { compareError = it.message }
                }
                compareError?.let { Text(it, color = NothingRed, style = MaterialTheme.typography.bodySmall) }
                compareReport?.let { rep ->
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = if (rep.identicalText) "TEXT MATCHES" else "DIFFERENCES DETECTED",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (rep.identicalText) MaterialTheme.colorScheme.onSurface else NothingRed,
                            )
                            Text("Left: ${rep.leftPages} p · ${FileStorageManager.formatBytes(rep.leftSizeBytes)}", style = MaterialTheme.typography.labelMedium)
                            Text("Right: ${rep.rightPages} p · ${FileStorageManager.formatBytes(rep.rightSizeBytes)}", style = MaterialTheme.typography.labelMedium)
                            Text(rep.diffPreview, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        else -> {}
    }
}
