package com.fileflow.studio.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.fileflow.studio.data.model.OutputFile
import com.fileflow.studio.data.model.ProcessedOutput
import com.fileflow.studio.data.model.ToolId
import com.fileflow.studio.processing.NormalizedCorner
import com.fileflow.studio.processing.ScanFilter
import com.fileflow.studio.processing.ScannedPage
import com.fileflow.studio.ui.MainViewModel
import com.fileflow.studio.ui.components.OutputResultCard
import com.fileflow.studio.ui.theme.NothingRed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.hypot

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScannerScreen(
    viewModel: MainViewModel,
    activeResult: ProcessedOutput?,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasCameraPermission = granted }

    var showCamera by remember { mutableStateOf(true) }
    var pages by remember { mutableStateOf<List<ScannedPage>>(emptyList()) }
    var selectedIdx by remember { mutableIntStateOf(0) }
    var docName by remember { mutableStateOf("scanned_doc.pdf") }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isProcessing by remember { mutableStateOf(false) }
    var ocrText by remember { mutableStateOf<String?>(null) }
    var pendingSave by remember { mutableStateOf<OutputFile?>(null) }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val file = pendingSave
        if (uri != null && file != null) viewModel.saveOutputToSaf(file, uri)
        pendingSave = null
    }

    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val added = withContext(Dispatchers.IO) {
                    uris.map { uri ->
                        val f = viewModel.storage.createTempFile("scan_imp", "jpg")
                        val bmp = viewModel.container.imageProcessor.decodeSampledBitmap(uri, 2000)
                        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                        val corners = viewModel.container.scannerProcessor.detectDocumentCorners(bmp)
                        bmp.recycle()
                        ScannedPage(id = UUID.randomUUID().toString(), rawFile = f, corners = corners)
                    }
                }
                pages = pages + added
                selectedIdx = pages.lastIndex
                showCamera = false
            }
        }
    }

    val currentPage = pages.getOrNull(selectedIdx)
    LaunchedEffect(currentPage?.id, currentPage?.rawFile) {
        ocrText = null
        if (currentPage != null) {
            previewBitmap = withContext(Dispatchers.IO) {
                viewModel.container.imageProcessor.decodeFileSampled(currentPage.rawFile, 1200)
            }
        } else {
            previewBitmap = null
        }
    }

    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .build()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("SCANNER", style = MaterialTheme.typography.headlineSmall) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(
                        onClick = { importPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        modifier = Modifier.testTag("scanner_import_button"),
                    ) { Text("IMPORT", style = MaterialTheme.typography.labelLarge) }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (activeResult != null) {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutputResultCard(
                        result = activeResult,
                        onSaveFile = { f -> pendingSave = f; saveLauncher.launch(f.displayName) },
                        onShareFile = { viewModel.shareOutput(it) },
                        onOpenFile = { viewModel.storage.openFileExternally(it.file, it.mimeType) },
                    )
                    Button(
                        onClick = {
                            viewModel.clearActiveResult()
                            ocrText = null
                            pages = emptyList()
                            showCamera = true
                        },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                    ) { Text("NEW SCAN", style = MaterialTheme.typography.labelLarge) }
                }
            } else if (showCamera) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f).background(Color.Black)) {
                    if (hasCameraPermission) {
                        AndroidView(
                            factory = { ctx ->
                                val previewView = PreviewView(ctx)
                                val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                                cameraProviderFuture.addListener({
                                    val cameraProvider = cameraProviderFuture.get()
                                    val preview = Preview.Builder().build().also {
                                        it.surfaceProvider = previewView.surfaceProvider
                                    }
                                    runCatching {
                                        cameraProvider.unbindAll()
                                        cameraProvider.bindToLifecycle(
                                            lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture,
                                        )
                                    }
                                }, ContextCompat.getMainExecutor(ctx))
                                previewView
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(28.dp)
                                .border(1.dp, Color.White.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                        )
                    } else {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(Icons.Outlined.CameraAlt, contentDescription = null, tint = Color.White, modifier = Modifier.size(40.dp))
                            Spacer(Modifier.height(14.dp))
                            Text("CAMERA ACCESS", style = MaterialTheme.typography.headlineSmall, color = Color.White)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Used only on-device for scanning. Import photos anytime without camera permission.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.7f),
                            )
                            Spacer(Modifier.height(18.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }, shape = RoundedCornerShape(999.dp)) {
                                    Text("ALLOW CAMERA", style = MaterialTheme.typography.labelLarge)
                                }
                                OutlinedButton(
                                    onClick = { importPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                    shape = RoundedCornerShape(999.dp),
                                ) { Text("IMPORT", style = MaterialTheme.typography.labelLarge) }
                            }
                        }
                    }
                }

                // Minimal Nothing shutter bar with signature red dot button
                Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.width(86.dp)) {
                            Text("${pages.size.toString().padStart(2, '0')} PAGES", style = MaterialTheme.typography.labelMedium)
                            if (pages.isNotEmpty()) {
                                TextButton(onClick = { showCamera = false }, contentPadding = PaddingValues(0.dp)) {
                                    Text("REVIEW →", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                        Surface(
                            modifier = Modifier
                                .size(66.dp)
                                .testTag("scanner_shutter_button")
                                .clip(CircleShape)
                                .clickable(enabled = hasCameraPermission) {
                                    val dest = viewModel.storage.createTempFile("cam_scan", "jpg")
                                    val outOpts = ImageCapture.OutputFileOptions.Builder(dest).build()
                                    imageCapture.takePicture(
                                        outOpts,
                                        ContextCompat.getMainExecutor(context),
                                        object : ImageCapture.OnImageSavedCallback {
                                            override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                                                scope.launch {
                                                    val corners = withContext(Dispatchers.IO) {
                                                        val b = viewModel.container.imageProcessor.decodeFileSampled(dest, 1000)
                                                        val c = viewModel.container.scannerProcessor.detectDocumentCorners(b)
                                                        b.recycle()
                                                        c
                                                    }
                                                    pages = pages + ScannedPage(UUID.randomUUID().toString(), dest, corners)
                                                    selectedIdx = pages.lastIndex
                                                    showCamera = false
                                                }
                                            }

                                            override fun onError(exception: ImageCaptureException) {
                                                viewModel.showMessage("Capture failed: ${exception.message}")
                                            }
                                        },
                                    )
                                },
                            color = NothingRed,
                            shape = CircleShape,
                            border = BorderStroke(3.dp, Color.White),
                        ) {}
                        Box(modifier = Modifier.width(86.dp), contentAlignment = Alignment.CenterEnd) {
                            IconButton(onClick = { importPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                                Icon(Icons.Outlined.PhotoLibrary, contentDescription = "Import from gallery")
                            }
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (currentPage != null && previewBitmap != null) {
                        Text(
                            "DRAG CORNER DOTS TO ADJUST PERSPECTIVE",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        CornerCropEditor(
                            bitmap = previewBitmap!!,
                            corners = currentPage.corners,
                            onCornersChange = { newCorners ->
                                pages = pages.mapIndexed { i, p -> if (i == selectedIdx) p.copy(corners = newCorners) else p }
                            },
                        )

                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(ScanFilter.entries.size) { fi ->
                                val filter = ScanFilter.entries[fi]
                                FilterChip(
                                    selected = currentPage.filter == filter,
                                    onClick = { pages = pages.mapIndexed { i, p -> if (i == selectedIdx) p.copy(filter = filter) else p } },
                                    label = { Text(filter.label.uppercase(), style = MaterialTheme.typography.labelSmall) },
                                    shape = RoundedCornerShape(999.dp),
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = {
                                    pages = pages.mapIndexed { i, p ->
                                        if (i == selectedIdx) p.copy(rotationDegrees = (p.rotationDegrees + 90f) % 360f) else p
                                    }
                                },
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Outlined.RotateRight, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("ROTATE", style = MaterialTheme.typography.labelSmall)
                            }
                            OutlinedButton(
                                onClick = {
                                    val bmp = previewBitmap ?: return@OutlinedButton
                                    val auto = viewModel.container.scannerProcessor.detectDocumentCorners(bmp)
                                    pages = pages.mapIndexed { i, p -> if (i == selectedIdx) p.copy(corners = auto) else p }
                                },
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Outlined.CropFree, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("AUTO EDGE", style = MaterialTheme.typography.labelSmall)
                            }
                            IconButton(
                                onClick = {
                                    val next = pages.toMutableList().apply { removeAt(selectedIdx) }
                                    pages = next
                                    selectedIdx = (selectedIdx - 1).coerceAtLeast(0)
                                    if (next.isEmpty()) showCamera = true
                                },
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete page", tint = NothingRed)
                            }
                        }

                        // Real offline Tesseract OCR button on current scanned page!
                        OutlinedButton(
                            onClick = {
                                val pageSnapshot = currentPage
                                isProcessing = true
                                scope.launch {
                                    try {
                                        val warped = withContext(Dispatchers.Default) {
                                            viewModel.container.scannerProcessor.processPage(pageSnapshot, 1800)
                                        }
                                        val extracted = try {
                                            viewModel.container.ocrProcessor.recognizeBitmap(warped, "eng")
                                        } finally {
                                            if (!warped.isRecycled) warped.recycle()
                                        }
                                        ocrText = extracted.ifBlank { "(No text detected on this page.)" }
                                    } catch (e: Exception) {
                                        viewModel.showMessage("OCR error: ${e.message}")
                                    } finally {
                                        isProcessing = false
                                    }
                                }
                            },
                            enabled = !isProcessing,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.fillMaxWidth().testTag("scanner_run_ocr_button"),
                        ) {
                            Icon(Icons.Outlined.TextSnippet, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (isProcessing) "RUNNING OCR…" else "RUN OFFLINE OCR (ENG)", style = MaterialTheme.typography.labelLarge)
                        }

                        ocrText?.let { txt ->
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("// OCR OUTPUT", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(txt.take(2000), style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(pages, key = { _, p -> p.id }) { idx, _ ->
                            FilterChip(
                                selected = idx == selectedIdx,
                                onClick = { selectedIdx = idx },
                                label = { Text("P${idx + 1}", style = MaterialTheme.typography.labelSmall) },
                                shape = RoundedCornerShape(999.dp),
                            )
                        }
                        item {
                            AssistChip(
                                onClick = { showCamera = true },
                                label = { Text("+ PAGE", style = MaterialTheme.typography.labelSmall) },
                                shape = RoundedCornerShape(999.dp),
                            )
                        }
                    }

                    OutlinedTextField(
                        value = docName,
                        onValueChange = { docName = it },
                        label = { Text("Output PDF name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )

                    Button(
                        onClick = {
                            isProcessing = true
                            val snapshot = pages.toList()
                            viewModel.runToolJob(ToolId.DOC_SCANNER, "${snapshot.size} scanned page(s)") { onProgress ->
                                val out = viewModel.container.scannerProcessor.exportPagesToPdf(snapshot, docName, onProgress)
                                isProcessing = false
                                out
                            }
                        },
                        enabled = pages.isNotEmpty() && !isProcessing,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.fillMaxWidth().height(52.dp).testTag("scanner_export_pdf_button"),
                    ) {
                        Icon(Icons.Outlined.PictureAsPdf, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("CREATE ${pages.size}-PAGE PDF", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun CornerCropEditor(
    bitmap: Bitmap,
    corners: List<NormalizedCorner>,
    onCornersChange: (List<NormalizedCorner>) -> Unit,
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var activeCorner by remember { mutableIntStateOf(-1) }
    val latestCorners by rememberUpdatedState(corners)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio((bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)).coerceIn(0.6f, 1.5f))
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black)
            .onSizeChanged { boxSize = it }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { start ->
                        if (boxSize.width > 0 && boxSize.height > 0) {
                            var closest = -1
                            var minDist = Float.MAX_VALUE
                            latestCorners.forEachIndexed { idx, c ->
                                val d = hypot(c.x * boxSize.width - start.x, c.y * boxSize.height - start.y)
                                if (d < minDist && d < 120f) { minDist = d; closest = idx }
                            }
                            activeCorner = closest
                        }
                    },
                    onDrag = { change, _ ->
                        val idx = activeCorner
                        if (idx in 0..3 && boxSize.width > 0 && boxSize.height > 0) {
                            change.consume()
                            val nx = (change.position.x / boxSize.width).coerceIn(0.01f, 0.99f)
                            val ny = (change.position.y / boxSize.height).coerceIn(0.01f, 0.99f)
                            val updated = latestCorners.toMutableList()
                            updated[idx] = NormalizedCorner(nx, ny)
                            onCornersChange(updated)
                        }
                    },
                    onDragEnd = { activeCorner = -1 },
                    onDragCancel = { activeCorner = -1 },
                )
            },
    ) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "Scanned page preview",
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(),
        )
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (corners.size == 4) {
                val pts = corners.map { Offset(it.x * size.width, it.y * size.height) }
                val path = Path().apply {
                    moveTo(pts[0].x, pts[0].y)
                    lineTo(pts[1].x, pts[1].y)
                    lineTo(pts[2].x, pts[2].y)
                    lineTo(pts[3].x, pts[3].y)
                    close()
                }
                drawPath(path, Color.White, style = Stroke(width = 4f))
                pts.forEach { p ->
                    drawCircle(Color.Black, radius = 18f, center = p)
                    drawCircle(NothingRed, radius = 12f, center = p)
                    drawCircle(Color.White, radius = 5f, center = p)
                }
            }
        }
    }
}
