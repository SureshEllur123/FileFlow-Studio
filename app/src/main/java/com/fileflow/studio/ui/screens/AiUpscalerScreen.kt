package com.fileflow.studio.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fileflow.studio.R
import com.fileflow.studio.ai.ModelInstallStatus
import com.fileflow.studio.ai.ModelState
import com.fileflow.studio.ai.NcnnUpscalerBridge
import com.fileflow.studio.ai.formatDecimalMb
import com.fileflow.studio.data.model.HistoryStatus
import com.fileflow.studio.data.model.LocalInputFile
import com.fileflow.studio.data.model.OutputFile
import com.fileflow.studio.data.model.ProcessedOutput
import com.fileflow.studio.data.model.QueueTask
import com.fileflow.studio.data.model.ToolId
import com.fileflow.studio.processing.FileStorageManager
import com.fileflow.studio.ui.MainViewModel
import com.fileflow.studio.ui.components.BitmapThumbnail
import com.fileflow.studio.ui.components.DottedDivider
import com.fileflow.studio.ui.components.FidelityNoticeBanner
import com.fileflow.studio.ui.components.OutputResultCard
import com.fileflow.studio.ui.theme.NothingRed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiUpscalerScreen(
    viewModel: MainViewModel,
    activeResult: ProcessedOutput?,
    activeError: String?,
    queueTasks: List<QueueTask>,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenBicubicFallback: () -> Unit,
) {
    BackHandler(onBack = onBack)

    val aiModels by viewModel.aiModels.collectAsStateWithLifecycle()
    val selectedId by viewModel.selectedUpscalerId.collectAsStateWithLifecycle()
    val lastInstalledId by viewModel.lastCompletedAiInstallId.collectAsStateWithLifecycle()

    val upscalerModels = remember(aiModels) { aiModels.filter { it.spec.isUpscaler } }
    val modelState = upscalerModels.firstOrNull { it.spec.id == selectedId } ?: upscalerModels.firstOrNull()
    val showSuccessMoment = modelState != null && lastInstalledId == modelState.spec.id

    var showMobileDataDialog by remember { mutableStateOf(false) }

    val onRequestDownload: () -> Unit = {
        val spec = modelState?.spec
        if (spec != null && viewModel.isMeteredNetwork()) {
            showMobileDataDialog = true
        } else if (spec != null) {
            viewModel.startAiModelDownload(spec.id)
        }
    }

    if (showMobileDataDialog && modelState != null) {
        AlertDialog(
            onDismissRequest = { showMobileDataDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("USE MOBILE DATA?", style = MaterialTheme.typography.headlineSmall) },
            text = {
                Text(
                    "You appear to be on a metered connection. Download ${modelState.spec.name} " +
                        "(${formatDecimalMb(modelState.spec.totalDownloadBytes)}) now, or wait for Wi-Fi?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showMobileDataDialog = false
                        viewModel.startAiModelDownload(modelState.spec.id)
                    },
                    shape = RoundedCornerShape(999.dp),
                ) { Text("DOWNLOAD", style = MaterialTheme.typography.labelLarge) }
            },
            dismissButton = {
                TextButton(onClick = { showMobileDataDialog = false }) {
                    Text("WAIT FOR WI-FI", style = MaterialTheme.typography.labelLarge)
                }
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "FILEFLOW STUDIO",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "AI IMAGE UPSCALER",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("upscaler_back_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    Surface(
                        color = Color.Transparent,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.padding(end = 12.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(NothingRed))
                            Text(
                                text = "OFFLINE-FIRST",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                        }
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (upscalerModels.size > 1) {
                ModelSelectorStrip(
                    models = upscalerModels,
                    selectedId = modelState?.spec?.id.orEmpty(),
                    onSelect = { viewModel.selectUpscalerModel(it) },
                )
            }

            when {
                modelState == null -> {
                    FidelityNoticeBanner(
                        text = "Model manifest could not be loaded from app assets.",
                        isWarning = true,
                    )
                }

                showSuccessMoment -> {
                    InstallSuccessSection(
                        modelState = modelState,
                        onStartUpscaling = { viewModel.consumeLastCompletedAiInstall() },
                    )
                }

                modelState.status == ModelInstallStatus.DOWNLOADING ||
                    modelState.status == ModelInstallStatus.VERIFYING ||
                    modelState.status == ModelInstallStatus.INSTALLING -> {
                    HeroComparisonCard()
                    DownloadProgressSection(
                        modelState = modelState,
                        onCancel = { viewModel.cancelAiModelDownload(modelState.spec.id) },
                    )
                }

                modelState.status == ModelInstallStatus.INSTALLED ||
                    modelState.status == ModelInstallStatus.UPDATE_AVAILABLE -> {
                    InstalledUpscalerWorkspace(
                        modelState = modelState,
                        viewModel = viewModel,
                        activeResult = activeResult,
                        activeError = activeError,
                        runningTask = queueTasks.firstOrNull {
                            it.toolId == ToolId.AI_SUPER_RES && it.status == HistoryStatus.RUNNING
                        },
                        onUpdateClick = onRequestDownload,
                        onOpenSettings = onOpenSettings,
                        onOpenBicubicFallback = onOpenBicubicFallback,
                    )
                }

                else -> {
                    val compat = remember(modelState.spec.id) { viewModel.aiCompatibility(modelState.spec) }
                    FirstTimeIntroSection(
                        modelState = modelState,
                        compatIssues = compat.issues,
                        accelerationLabel = compat.accelerationSummary,
                        freeStorageMb = viewModel.deviceCapabilities.freeStorageMb,
                        totalRamMb = viewModel.deviceCapabilities.totalRamMb,
                        onDownloadClick = onRequestDownload,
                        onMaybeLater = onBack,
                        onOpenSettings = onOpenSettings,
                        onOpenBicubicFallback = onOpenBicubicFallback,
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun ModelSelectorStrip(
    models: List<ModelState>,
    selectedId: String,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "// SELECT MODEL",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        models.chunked(2).forEach { pair ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { state ->
                    val selected = state.spec.id == selectedId
                    val isInstalled = state.status == ModelInstallStatus.INSTALLED || state.status == ModelInstallStatus.UPDATE_AVAILABLE
                    Surface(
                        color = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 56.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onSelect(state.spec.id) }
                            .testTag("select_model_${state.spec.id}"),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = state.spec.displayTitle,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                            )
                            Text(
                                text = buildString {
                                    append(formatDecimalMb(state.spec.totalDownloadBytes))
                                    if (state.spec.isRecommended) append(" · REC")
                                    if (isInstalled) append(" · READY")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.background.copy(alpha = 0.72f)
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                            )
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun HeroComparisonCard() {
    val context = LocalContext.current
    var sharpBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var softBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var splitFraction by remember { mutableFloatStateOf(0.5f) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val decoded = BitmapFactory.decodeResource(context.resources, R.drawable.upscaler_hero_mountain)
            if (decoded != null) {
                val lowW = (decoded.width / 10).coerceAtLeast(32)
                val lowH = (decoded.height / 10).coerceAtLeast(18)
                val downscaled = Bitmap.createScaledBitmap(decoded, lowW, lowH, true)
                val blurred = Bitmap.createScaledBitmap(downscaled, decoded.width, decoded.height, true)
                downscaled.recycle()
                sharpBitmap = decoded.asImageBitmap()
                softBitmap = blurred.asImageBitmap()
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(18.dp))
            .testTag("upscaler_before_after_slider")
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (size.width > 0) splitFraction = (offset.x / size.width).coerceIn(0.08f, 0.92f)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    if (size.width > 0) splitFraction = (change.position.x / size.width).coerceIn(0.08f, 0.92f)
                }
            },
    ) {
        val sharp = sharpBitmap
        val soft = softBitmap
        if (sharp != null && soft != null) {
            Image(
                bitmap = sharp,
                contentDescription = "After sharpening reference photo",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Image(
                bitmap = soft,
                contentDescription = "Before sharpening low-resolution preview",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        clipRect(right = size.width * splitFraction) {
                            this@drawWithContent.drawContent()
                        }
                    },
            )
        } else {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
            }
        }

        Canvas(modifier = Modifier.fillMaxSize()) {
            val x = size.width * splitFraction
            drawLine(
                color = Color.White.copy(alpha = 0.92f),
                start = Offset(x, 0f),
                end = Offset(x, size.height),
                strokeWidth = 3f,
            )
            drawCircle(
                color = Color.Black.copy(alpha = 0.72f),
                radius = 22f,
                center = Offset(x, size.height / 2f),
            )
            drawCircle(
                color = Color.White,
                radius = 4f,
                center = Offset(x, size.height / 2f),
            )
        }

        Surface(
            color = Color.Black.copy(alpha = 0.82f),
            shape = RoundedCornerShape(6.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
            modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
        ) {
            Text(
                text = "BEFORE",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        Surface(
            color = Color.White.copy(alpha = 0.94f),
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
        ) {
            Text(
                text = "AFTER",
                style = MaterialTheme.typography.labelSmall,
                color = Color.Black,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun FirstTimeIntroSection(
    modelState: ModelState,
    compatIssues: List<String>,
    accelerationLabel: String,
    freeStorageMb: Long,
    totalRamMb: Long,
    onDownloadClick: () -> Unit,
    onMaybeLater: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenBicubicFallback: () -> Unit,
) {
    val spec = modelState.spec
    val sizeLabel = formatDecimalMb(spec.totalDownloadBytes)

    HeroComparisonCard()

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "Make your photos sharper with AI",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = spec.description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    imageVector = Icons.Outlined.CloudDownload,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(19.dp),
                )
                Text(
                    text = "ONE-TIME MODEL DOWNLOAD",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                text = "Download only the selected model files once. Verified by exact byte size & SHA-256 against the official Real-ESRGAN ${spec.version} release.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            DottedDivider()
            MetricLine("MODEL", spec.name)
            MetricLine("MODEL DOWNLOAD SIZE", sizeLabel)
            MetricLine("FILES", "${spec.files.size} (.param + .bin)")
            MetricLine("SCALE", if (spec.nativeScale == 4) "4X NATIVE (OPT. SAVE 2X)" else "2X NATIVE")
            MetricLine("LICENCE", spec.license)
            MetricLine("ACCELERATION", accelerationLabel.uppercase())
            MetricLine(
                "DEVICE HEADROOM",
                "${if (totalRamMb > 0) "%.1f GB RAM".format(totalRamMb / 1024.0) else "N/A"} · ${freeStorageMb} MB FREE",
            )
        }
    }

    if (compatIssues.isNotEmpty()) {
        FidelityNoticeBanner(
            text = compatIssues.joinToString("\n"),
            isWarning = true,
        )
    }

    if (!NcnnUpscalerBridge.isNativeLibraryLoaded) {
        FidelityNoticeBanner(
            text = "Model download & SHA-256 verification are ready. Note: this APK was built without NDK/CMake so libfileflow_ncnn.so is absent; builds from GitHub Actions CI include real native NCNN Vulkan inference.",
            isWarning = true,
        )
    }

    modelState.errorMessage?.let { err ->
        FidelityNoticeBanner(text = err, isWarning = true)
    }

    Button(
        onClick = onDownloadClick,
        shape = RoundedCornerShape(999.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .testTag("download_ai_model_button"),
    ) {
        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("DOWNLOAD ${sizeLabel.uppercase()}", style = MaterialTheme.typography.labelLarge)
    }

    Text(
        text = "Internet required only for the initial download.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    )

    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = onMaybeLater,
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("maybe_later_button"),
        ) {
            Text("MAYBE LATER", style = MaterialTheme.typography.labelMedium)
        }
        OutlinedButton(
            onClick = onOpenBicubicFallback,
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        ) {
            Text("BICUBIC TOOL", style = MaterialTheme.typography.labelMedium)
        }
    }

    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        TextButton(
            onClick = onOpenSettings,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text("MANAGE OFFLINE AI MODELS IN SETTINGS", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun DownloadProgressSection(
    modelState: ModelState,
    onCancel: () -> Unit,
) {
    val pct = (modelState.progress * 100f).toInt().coerceIn(0, 100)
    val etaLabel = modelState.etaSeconds?.takeIf { it > 0L }?.let { "${it}S LEFT" } ?: "CALCULATING…"

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = when (modelState.status) {
                        ModelInstallStatus.VERIFYING -> "VERIFYING SHA-256"
                        ModelInstallStatus.INSTALLING -> "INSTALLING MODEL"
                        else -> "DOWNLOADING MODEL"
                    },
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(text = "$pct%", style = MaterialTheme.typography.labelLarge)
            }
            LinearProgressIndicator(
                progress = { modelState.progress },
                modifier = Modifier.fillMaxWidth().height(4.dp),
                color = MaterialTheme.colorScheme.onBackground,
                trackColor = MaterialTheme.colorScheme.outline,
            )
            MetricLine(
                "TRANSFERRED",
                "${formatDecimalMb(modelState.downloadedBytes)} / ${formatDecimalMb(modelState.totalBytes)}".uppercase(),
            )
            if (modelState.status == ModelInstallStatus.DOWNLOADING) {
                MetricLine("EST. TIME", etaLabel)
            }
            Text(
                text = modelState.statusMessage ?: "Keep app open until SHA-256 verification finishes.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = onCancel,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("cancel_model_download_button"),
            ) {
                Text("CANCEL DOWNLOAD", color = NothingRed, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun InstallSuccessSection(
    modelState: ModelState,
    onStartUpscaling: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.CheckCircle,
                contentDescription = "Installed",
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(44.dp),
            )
            Text("Your AI Upscaler is ready!", style = MaterialTheme.typography.headlineSmall)
            Text(
                text = "${modelState.spec.name} (${formatDecimalMb(modelState.spec.totalDownloadBytes)}) passed SHA-256 verification and works in airplane mode.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onStartUpscaling,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("start_upscaling_button"),
            ) {
                Text("START UPSCALING", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun InstalledUpscalerWorkspace(
    modelState: ModelState,
    viewModel: MainViewModel,
    activeResult: ProcessedOutput?,
    activeError: String?,
    runningTask: QueueTask?,
    onUpdateClick: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenBicubicFallback: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val spec = modelState.spec

    var selectedFile by remember { mutableStateOf<LocalInputFile?>(null) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var imgWidth by remember { mutableIntStateOf(0) }
    var imgHeight by remember { mutableIntStateOf(0) }
    var outputScale by remember(spec.id) { mutableIntStateOf(spec.nativeScale) }
    var preferVulkan by remember { mutableStateOf(viewModel.deviceCapabilities.hasVulkanSupport) }
    var pendingSave by remember { mutableStateOf<OutputFile?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val info = viewModel.inspectInputs(listOf(uri)).firstOrNull()
                    selectedFile = info
                    if (info != null) {
                        val decoded = withContext(Dispatchers.IO) {
                            val dims = viewModel.container.imageProcessor.getImageDimensions(info.uri)
                            imgWidth = dims?.first ?: 0
                            imgHeight = dims?.second ?: 0
                            viewModel.container.imageProcessor.decodeSampledBitmap(info.uri, 640)
                        }
                        previewBitmap = decoded
                    }
                }.onFailure {
                    selectedFile = null
                    previewBitmap = null
                    viewModel.showMessage(it.message ?: "Could not read the selected image. Please pick it again.")
                }
            }
        }
    }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val file = pendingSave
        if (uri != null && file != null) viewModel.saveOutputToSaf(file, uri)
        pendingSave = null
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(NothingRed))
            Column(modifier = Modifier.weight(1f)) {
                Text("AI model installed – Available offline.", style = MaterialTheme.typography.labelMedium)
                Text(
                    "${spec.name} · ${spec.usageNote}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (modelState.status == ModelInstallStatus.UPDATE_AVAILABLE) {
                TextButton(onClick = onUpdateClick) {
                    Text("UPDATE", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }

    if (!NcnnUpscalerBridge.isNativeLibraryLoaded) {
        FidelityNoticeBanner(
            text = "This APK build does not include libfileflow_ncnn.so because Android NDK/CMake were unavailable in the build environment. Build via GitHub Actions CI (which fetches ncnn-20240820-android-vulkan.zip) to run real on-device neural inference.",
            isWarning = true,
        )
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                if (selectedFile == null) Icons.Outlined.PhotoLibrary else Icons.Outlined.TaskAlt,
                contentDescription = null,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    selectedFile?.displayName ?: "Select an image to upscale",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    if (selectedFile != null && imgWidth > 0) {
                        "${imgWidth}x${imgHeight} -> ${imgWidth * outputScale}x${imgHeight * outputScale} (${FileStorageManager.formatBytes(selectedFile!!.sizeBytes)})"
                    } else "Zero-permission Photo Picker · stays on device",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(
                onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.heightIn(min = 48.dp).testTag("upscaler_pick_image_button"),
            ) {
                Text(if (selectedFile == null) "PICK" else "CHANGE", style = MaterialTheme.typography.labelMedium)
            }
        }
    }

    previewBitmap?.let { bmp ->
        BitmapThumbnail(
            bitmap = bmp,
            contentDescription = "Selected source image preview",
            modifier = Modifier.fillMaxWidth().height(200.dp),
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            if (spec.nativeScale == 4) {
                FilterChip(
                    selected = outputScale == 4,
                    onClick = { outputScale = 4 },
                    label = { Text("4X NATIVE", style = MaterialTheme.typography.labelMedium) },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("upscaler_scale_4x"),
                )
                FilterChip(
                    selected = outputScale == 2,
                    onClick = { outputScale = 2 },
                    label = { Text("4X -> SAVE 2X", style = MaterialTheme.typography.labelMedium) },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("upscaler_scale_2x"),
                )
            } else {
                FilterChip(
                    selected = true,
                    onClick = { outputScale = 2 },
                    label = { Text("2X NATIVE (ANIME/VIDEO)", style = MaterialTheme.typography.labelMedium) },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("upscaler_scale_2x"),
                )
            }
        }
        if (spec.nativeScale == 4 && outputScale == 2) {
            Text(
                text = "Runs 4x model, save at 2x size (cleanly downscaled from full 4x neural output).",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (viewModel.deviceCapabilities.hasVulkanSupport) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Prefer Vulkan GPU acceleration", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Falls back to CPU automatically if unavailable.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = preferVulkan, onCheckedChange = { preferVulkan = it })
        }
    }

    Button(
        onClick = {
            val f = selectedFile ?: return@Button
            viewModel.runToolJob(ToolId.AI_SUPER_RES, f.displayName) { onP ->
                viewModel.container.upscalerEngine.upscaleImage(
                    inputUri = f.uri,
                    inputDisplayName = f.displayName,
                    inputSizeBytes = f.sizeBytes,
                    spec = spec,
                    outputScale = outputScale,
                    preferVulkan = preferVulkan,
                    onProgress = onP,
                )
            }
        },
        enabled = selectedFile != null && runningTask == null,
        shape = RoundedCornerShape(999.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("run_ai_upscale_button"),
    ) {
        Text(
            if (spec.nativeScale == 4 && outputScale == 2) "RUN 4X MODEL · SAVE 2X" else "UPSCALE ${outputScale}X OFFLINE",
            style = MaterialTheme.typography.labelLarge,
        )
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
                )
            }
        }
    }

    activeError?.let { err ->
        FidelityNoticeBanner(text = err, isWarning = true)
    }

    activeResult?.let { res ->
        OutputResultCard(
            result = res,
            onSaveFile = { f -> pendingSave = f; saveLauncher.launch(f.displayName) },
            onShareFile = { viewModel.shareOutput(it) },
            onOpenFile = { viewModel.storage.openFileExternally(it.file, it.mimeType) },
        )
    }

    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = onOpenSettings, shape = RoundedCornerShape(999.dp), modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
            Text("MODEL SETTINGS", style = MaterialTheme.typography.labelSmall)
        }
        OutlinedButton(onClick = onOpenBicubicFallback, shape = RoundedCornerShape(999.dp), modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
            Text("BICUBIC TOOL", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun MetricLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}
