package com.fileflow.studio.ui.screens.workspace

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.fileflow.studio.data.model.*
import com.fileflow.studio.data.prefs.UserSettings
import com.fileflow.studio.processing.ImageOutFormat
import com.fileflow.studio.ui.MainViewModel
import com.fileflow.studio.ui.components.FidelityNoticeBanner
import com.fileflow.studio.ui.components.OutputResultCard
import com.fileflow.studio.ui.theme.NothingRed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolWorkspaceScreen(
    toolId: ToolId,
    settings: UserSettings,
    viewModel: MainViewModel,
    activeResult: ProcessedOutput?,
    activeError: String?,
    queueTasks: List<QueueTask>,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val spec = remember(toolId) { ToolCatalog.find(toolId) }
    val isFav = settings.favoriteToolIds.contains(toolId.name)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var inputs by remember(toolId) { mutableStateOf<List<LocalInputFile>>(emptyList()) }
    var htmlText by remember { mutableStateOf("<h1>FileFlow Offline Report</h1>\n<p>Rendered locally with JavaScript and network blocked.</p>") }
    var pendingSave by remember { mutableStateOf<OutputFile?>(null) }
    var ocrPageInput by remember { mutableStateOf("1") }
    var ocrLanguages by remember { mutableStateOf(listOf("eng")) }
    var selectedOcrLang by remember { mutableStateOf("eng") }

    LaunchedEffect(toolId) {
        if (toolId == ToolId.OFFLINE_OCR) {
            val langs = withContext(Dispatchers.IO) { viewModel.container.ocrProcessor.availableLanguages() }
            if (langs.isNotEmpty()) {
                ocrLanguages = langs
                selectedOcrLang = langs.first()
            }
        }
    }

    val runningTask = queueTasks.firstOrNull { it.toolId == toolId && it.status == HistoryStatus.RUNNING }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val file = pendingSave
        if (uri != null && file != null) viewModel.saveOutputToSaf(file, uri)
        pendingSave = null
    }

    val isImageTool = spec.category == ToolCategory.IMAGE || toolId == ToolId.IMG_TO_PDF
    val multiSelect = toolId in setOf(ToolId.IMG_BATCH, ToolId.PDF_MERGE, ToolId.IMG_TO_PDF, ToolId.PDF_COMPARE)

    val singleImgPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { inputs = viewModel.inspectInputs(listOf(uri)) }
    }
    val multiImgPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(30)) { uris ->
        if (uris.isNotEmpty()) scope.launch { inputs = viewModel.inspectInputs(uris) }
    }
    val singleDocPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val loaded = viewModel.inspectInputs(listOf(uri))
                inputs = loaded
                if (toolId == ToolId.HTML_TO_PDF) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    }.getOrNull()?.let { htmlText = it }
                }
            }
        }
    }
    val multiDocPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch { inputs = viewModel.inspectInputs(uris) }
    }

    fun launchPicker() {
        viewModel.clearActiveResult()
        when {
            isImageTool && multiSelect -> multiImgPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            isImageTool -> singleImgPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            multiSelect -> multiDocPicker.launch(arrayOf("application/pdf"))
            toolId in setOf(ToolId.DOCX_TO_PDF, ToolId.XLSX_TO_PDF, ToolId.PPTX_TO_PDF, ToolId.HTML_TO_PDF) ->
                singleDocPicker.launch(arrayOf("*/*"))
            toolId == ToolId.OFFLINE_OCR -> singleDocPicker.launch(arrayOf("application/pdf", "image/*"))
            else -> singleDocPicker.launch(arrayOf("application/pdf"))
        }
    }

    val defaultImgFmt = remember(settings.defaultImageFormat) {
        runCatching { ImageOutFormat.valueOf(settings.defaultImageFormat) }.getOrDefault(ImageOutFormat.JPG)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(spec.title.uppercase(), style = MaterialTheme.typography.headlineSmall) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("workspace_back_button")) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.toggleFavorite(toolId) }) {
                        Icon(
                            imageVector = if (isFav) Icons.Rounded.Star else Icons.Outlined.StarOutline,
                            contentDescription = "Favorite",
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(spec.subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

            spec.fidelityNote?.let { note ->
                FidelityNoticeBanner(text = note, isWarning = toolId != ToolId.OFFLINE_OCR)
            }

            // Optional AI tools: strictly honest, never faked
            if (spec.category == ToolCategory.OPTIONAL_AI) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Outlined.ExtensionOff, contentDescription = null, tint = NothingRed)
                            Text("DISABLED · PACK REQUIRED", style = MaterialTheme.typography.labelLarge)
                        }
                        Text(
                            "No AI model weights are bundled and no cloud API is called. This tool requires a manually imported local pack in Settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onOpenSettings, shape = RoundedCornerShape(999.dp), modifier = Modifier.weight(1f)) {
                                Text("PACKS", style = MaterialTheme.typography.labelLarge)
                            }
                            if (toolId == ToolId.AI_SUPER_RES) {
                                OutlinedButton(onClick = { viewModel.openTool(ToolId.IMG_ADJUST_ENHANCE) }, shape = RoundedCornerShape(999.dp), modifier = Modifier.weight(1f)) {
                                    Text("BICUBIC", style = MaterialTheme.typography.labelLarge)
                                }
                            } else if (toolId == ToolId.AI_SUMMARIZE) {
                                OutlinedButton(onClick = { viewModel.openTool(ToolId.PDF_EXTRACT_TEXT) }, shape = RoundedCornerShape(999.dp), modifier = Modifier.weight(1f)) {
                                    Text("EXTRACT TXT", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }
                return@Column
            }

            if (toolId == ToolId.HTML_TO_PDF) {
                OutlinedButton(
                    onClick = { launchPicker() },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth().testTag("pick_file_button"),
                ) {
                    Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (inputs.isEmpty()) "LOAD .HTML FILE" else inputs.first().displayName, style = MaterialTheme.typography.labelLarge)
                }
                OutlinedTextField(
                    value = htmlText,
                    onValueChange = { htmlText = it },
                    label = { Text("HTML source (network & JS blocked)") },
                    minLines = 6, maxLines = 12,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                )
                RunButton("RENDER HTML TO PDF", runningTask == null && htmlText.isNotBlank()) {
                    viewModel.runToolJob(toolId, inputs.firstOrNull()?.displayName ?: "inline_html") { onP ->
                        viewModel.container.documentConverter.htmlToPdf(
                            htmlText,
                            inputs.firstOrNull()?.displayName ?: "html_document.pdf",
                            inputs.firstOrNull()?.sizeBytes ?: htmlText.toByteArray().size.toLong(),
                            onP,
                        )
                    }
                }
            } else {
                Surface(
                    modifier = Modifier.fillMaxWidth().testTag("pick_file_button"),
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            if (inputs.isEmpty()) Icons.Outlined.FolderOpen else Icons.Outlined.TaskAlt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    inputs.isEmpty() -> if (multiSelect) "Select local files" else "Select a local file"
                                    inputs.size == 1 -> inputs.first().displayName
                                    else -> "${inputs.size} files selected"
                                },
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = "Read-only SAF · originals untouched.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Button(onClick = { launchPicker() }, shape = RoundedCornerShape(999.dp)) {
                            Text(if (inputs.isEmpty()) "PICK" else "CHANGE", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                if (inputs.isNotEmpty()) {
                    when {
                        spec.category == ToolCategory.IMAGE -> ImageToolControls(
                            toolId = toolId,
                            inputs = inputs,
                            defaultFormat = defaultImgFmt,
                            defaultQuality = settings.defaultQuality,
                            defaultStripExif = settings.autoStripExif,
                            viewModel = viewModel,
                            isRunning = runningTask != null,
                        )
                        spec.category == ToolCategory.PDF -> PdfToolControls(
                            toolId = toolId,
                            inputs = inputs,
                            viewModel = viewModel,
                            isRunning = runningTask != null,
                        )
                        toolId == ToolId.PDF_EXTRACT_TEXT -> RunButton("EXTRACT TEXT", runningTask == null) {
                            val f = inputs.first()
                            viewModel.runToolJob(toolId, f.displayName) { onP ->
                                viewModel.container.documentConverter.extractPdfText(f.uri, f.displayName, f.sizeBytes, onP)
                            }
                        }
                        toolId == ToolId.PDF_TO_DOCX -> RunButton("CONVERT TO DOCX", runningTask == null) {
                            val f = inputs.first()
                            viewModel.runToolJob(toolId, f.displayName) { onP ->
                                viewModel.container.documentConverter.pdfToDocx(f.uri, f.displayName, f.sizeBytes, onP)
                            }
                        }
                        toolId == ToolId.PDF_TO_XLSX -> RunButton("EXTRACT TO XLSX", runningTask == null) {
                            val f = inputs.first()
                            viewModel.runToolJob(toolId, f.displayName) { onP ->
                                viewModel.container.documentConverter.pdfToXlsx(f.uri, f.displayName, f.sizeBytes, onP)
                            }
                        }
                        toolId == ToolId.PDF_TO_PPTX -> RunButton("CONVERT TO PPTX", runningTask == null) {
                            val f = inputs.first()
                            viewModel.runToolJob(toolId, f.displayName) { onP ->
                                viewModel.container.documentConverter.pdfToPptx(f.uri, f.displayName, f.sizeBytes, onP)
                            }
                        }
                        toolId == ToolId.DOCX_TO_PDF -> RunButton("CONVERT DOCX TO PDF", runningTask == null) {
                            val f = inputs.first()
                            viewModel.runToolJob(toolId, f.displayName) { onP ->
                                viewModel.container.documentConverter.docxToPdf(f.uri, f.displayName, f.sizeBytes, onP)
                            }
                        }
                        toolId == ToolId.XLSX_TO_PDF -> RunButton("CONVERT XLSX TO PDF", runningTask == null) {
                            val f = inputs.first()
                            viewModel.runToolJob(toolId, f.displayName) { onP ->
                                viewModel.container.documentConverter.xlsxToPdf(f.uri, f.displayName, f.sizeBytes, onP)
                            }
                        }
                        toolId == ToolId.PPTX_TO_PDF -> RunButton("CONVERT PPTX TO PDF", runningTask == null) {
                            val f = inputs.first()
                            viewModel.runToolJob(toolId, f.displayName) { onP ->
                                viewModel.container.documentConverter.pptxToPdf(f.uri, f.displayName, f.sizeBytes, onP)
                            }
                        }
                        toolId == ToolId.OFFLINE_OCR -> {
                            val f = inputs.first()
                            val isPdf = f.mimeType.contains("pdf", true) || f.displayName.endsWith(".pdf", true)
                            Text("// LANGUAGE PACK", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(ocrLanguages) { lang ->
                                    FilterChip(
                                        selected = selectedOcrLang == lang,
                                        onClick = { selectedOcrLang = lang },
                                        label = { Text(lang.uppercase(), style = MaterialTheme.typography.labelSmall) },
                                        shape = RoundedCornerShape(999.dp),
                                    )
                                }
                            }
                            if (isPdf) {
                                OutlinedTextField(
                                    value = ocrPageInput,
                                    onValueChange = { ocrPageInput = it.filter { ch -> ch.isDigit() } },
                                    label = { Text("PDF page to OCR") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                )
                                RunButton("RUN TESSERACT OCR (PAGE ${ocrPageInput.ifBlank { "1" }})", runningTask == null) {
                                    val pageIdx = ((ocrPageInput.toIntOrNull() ?: 1) - 1).coerceAtLeast(0)
                                    viewModel.runToolJob(toolId, f.displayName) { onP ->
                                        viewModel.container.ocrProcessor.recognizePdfPage(f.uri, f.displayName, f.sizeBytes, pageIdx, selectedOcrLang, onP)
                                    }
                                }
                            } else {
                                RunButton("RUN TESSERACT OCR ($selectedOcrLang)", runningTask == null) {
                                    viewModel.runToolJob(toolId, f.displayName) { onP ->
                                        viewModel.container.ocrProcessor.recognizeImageUri(f.uri, f.displayName, f.sizeBytes, viewModel.container.imageProcessor, selectedOcrLang, onP)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (runningTask != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(runningTask.statusMessage, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            TextButton(onClick = { viewModel.cancelTask(runningTask.id) }) {
                                Text("CANCEL", color = NothingRed, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        LinearProgressIndicator(
                            progress = { runningTask.progress },
                            modifier = Modifier.fillMaxWidth().height(3.dp),
                            color = MaterialTheme.colorScheme.onBackground,
                            trackColor = MaterialTheme.colorScheme.outline,
                        )
                    }
                }
            }

            activeError?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, NothingRed),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(modifier = Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = NothingRed)
                        Text(err, style = MaterialTheme.typography.bodySmall, color = NothingRed)
                    }
                }
            }

            activeResult?.let { result ->
                OutputResultCard(
                    result = result,
                    onSaveFile = { f -> pendingSave = f; saveLauncher.launch(f.displayName) },
                    onShareFile = { viewModel.shareOutput(it) },
                    onOpenFile = { viewModel.storage.openFileExternally(it.file, it.mimeType) },
                )
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}
