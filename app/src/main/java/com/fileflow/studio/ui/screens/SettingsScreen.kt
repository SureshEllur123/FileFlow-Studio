package com.fileflow.studio.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.fileflow.studio.BuildConfig
import com.fileflow.studio.ai.AiModelSpec
import com.fileflow.studio.ai.CompatibilityCheckResult
import com.fileflow.studio.ai.ModelInstallStatus
import com.fileflow.studio.ai.ModelState
import com.fileflow.studio.data.prefs.UserSettings
import com.fileflow.studio.processing.FileStorageManager
import com.fileflow.studio.ui.components.DottedDivider
import com.fileflow.studio.ui.components.SectionHeader
import com.fileflow.studio.ui.theme.NothingRed
import com.fileflow.studio.ui.theme.ThemeMode
import java.io.File

@Composable
fun SettingsScreen(
    settings: UserSettings,
    cacheBytes: Long,
    outputsBytes: Long,
    tessPacks: List<File>,
    optionalModels: List<File>,
    aiModels: List<ModelState>,
    onThemeChange: (ThemeMode) -> Unit,
    onFormatChange: (String) -> Unit,
    onQualityChange: (Int) -> Unit,
    onAutoStripExifChange: (Boolean) -> Unit,
    onClearCache: () -> Unit,
    onImportTessPack: (android.net.Uri) -> Unit,
    onImportOptionalModel: (android.net.Uri) -> Unit,
    onDeletePackFile: (File) -> Unit,
    onCompatibilityFor: (AiModelSpec) -> CompatibilityCheckResult,
    onDownloadAiModel: (String) -> Unit,
    onCancelAiModel: (String) -> Unit,
    onDeleteAiModel: (String) -> Unit,
    onCheckAiUpdates: () -> Unit,
    onUseUpscaler: (String) -> Unit,
    isMeteredNetwork: () -> Boolean,
) {
    val tessPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(onImportTessPack)
    }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(onImportOptionalModel)
    }
    var confirmDeleteModel by remember { mutableStateOf<ModelState?>(null) }
    var confirmMobileDataModel by remember { mutableStateOf<ModelState?>(null) }

    confirmDeleteModel?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDeleteModel = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("DELETE MODEL?", style = MaterialTheme.typography.headlineSmall) },
            text = {
                Text(
                    "Remove ${target.spec.name} from device storage? Your saved photos, PDFs, and history will not be affected.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDeleteModel = null
                        onDeleteAiModel(target.spec.id)
                    },
                    shape = RoundedCornerShape(999.dp),
                ) { Text("DELETE", style = MaterialTheme.typography.labelLarge) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteModel = null }) {
                    Text("CANCEL", style = MaterialTheme.typography.labelLarge)
                }
            },
        )
    }

    confirmMobileDataModel?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmMobileDataModel = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("USE MOBILE DATA?", style = MaterialTheme.typography.headlineSmall) },
            text = {
                Text(
                    "You are on a metered connection. Download ${target.spec.name} " +
                        "(${com.fileflow.studio.ai.formatDecimalMb(target.spec.totalDownloadBytes)}) now?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmMobileDataModel = null
                        onDownloadAiModel(target.spec.id)
                    },
                    shape = RoundedCornerShape(999.dp),
                ) { Text("DOWNLOAD", style = MaterialTheme.typography.labelLarge) }
            },
            dismissButton = {
                TextButton(onClick = { confirmMobileDataModel = null }) {
                    Text("WAIT FOR WI-FI", style = MaterialTheme.typography.labelLarge)
                }
            },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { Text("SETTINGS", style = MaterialTheme.typography.headlineMedium) }

        // Privacy Audit
        item {
            SettingsCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(NothingRed))
                    Text("PRIVACY AUDIT", style = MaterialTheme.typography.labelLarge)
                }
                Spacer(Modifier.height(10.dp))
                DottedDivider()
                Spacer(Modifier.height(10.dp))
                AuditRow("INTERNET PERMISSION", "MODEL DL ONLY")
                AuditRow("CORE TOOLS & INFERENCE", "100% OFFLINE")
                AuditRow("AUTO BACKUP", "DISABLED")
                AuditRow("CLOUD / ANALYTICS SDKS", "0")
                AuditRow("PACKAGE ID", BuildConfig.APPLICATION_ID)
                AuditRow("VERSION", BuildConfig.VERSION_NAME)
                Spacer(Modifier.height(6.dp))
                Text(
                    "INTERNET and ACCESS_NETWORK_STATE are declared solely for optional user-initiated AI model downloads/updates. Core tools, OCR, and installed model inference never transmit data.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Appearance
        item { SectionHeader("Appearance") }
        item {
            SettingsCard {
                Text("Theme", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { onThemeChange(mode) },
                            label = { Text(mode.name, style = MaterialTheme.typography.labelSmall) },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f).testTag("theme_${mode.name.lowercase()}"),
                        )
                    }
                }
            }
        }

        // Defaults
        item { SectionHeader("Defaults") }
        item {
            SettingsCard {
                Text("Default image format", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("JPG", "PNG", "WEBP").forEach { fmt ->
                        FilterChip(
                            selected = settings.defaultImageFormat == fmt,
                            onClick = { onFormatChange(fmt) },
                            label = { Text(fmt, style = MaterialTheme.typography.labelSmall) },
                            shape = RoundedCornerShape(999.dp),
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Default quality", style = MaterialTheme.typography.titleSmall)
                    Text("${settings.defaultQuality}%", style = MaterialTheme.typography.labelMedium)
                }
                Slider(
                    value = settings.defaultQuality.toFloat(),
                    onValueChange = { onQualityChange(it.toInt()) },
                    valueRange = 30f..100f,
                )
                DottedDivider()
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Strip EXIF by default", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Removes camera/GPS tags from exported JPEGs",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.autoStripExif,
                        onCheckedChange = onAutoStripExifChange,
                        modifier = Modifier.testTag("switch_auto_strip_exif"),
                    )
                }
            }
        }

        // Offline OCR Packs
        item { SectionHeader("Offline OCR Packs") }
        item {
            SettingsCard {
                Text(
                    "Built-in: eng.traineddata (fast LSTM, ~4 MB) is bundled inside this APK for instant offline OCR. Import extra .traineddata files below for additional languages.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                AuditRow("BUNDLED ENGINE", "TESSERACT 4.9.0")
                AuditRow("BUNDLED LANG", "ENG (FAST)")
                if (tessPacks.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    DottedDivider()
                    tessPacks.forEach { file ->
                        PackRow(file = file, onDelete = { onDeletePackFile(file) })
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { tessPicker.launch(arrayOf("*/*")) },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth().testTag("import_tess_pack_button"),
                ) {
                    Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("IMPORT .TRAINEDDATA", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        // Offline AI Models Manager
        item {
            SectionHeader(
                title = "Offline AI Models",
                actionLabel = "Check Updates",
                onAction = onCheckAiUpdates,
            )
        }
        item {
            SettingsCard {
                Text(
                    "No AI weights are bundled inside the APK. Optional models download once, verify SHA-256, and run strictly offline. Clearing temp cache or history never deletes installed models.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                DottedDivider()
                aiModels.forEachIndexed { idx, state ->
                    val compat = remember(state.spec.id) { onCompatibilityFor(state.spec) }
                    if (idx > 0) DottedDivider()
                    AiModelRow(
                        state = state,
                        compat = compat,
                        onDownload = {
                            if (state.spec.hasVerifiedSource && isMeteredNetwork()) {
                                confirmMobileDataModel = state
                            } else {
                                onDownloadAiModel(state.spec.id)
                            }
                        },
                        onCancel = { onCancelAiModel(state.spec.id) },
                        onDelete = { confirmDeleteModel = state },
                        onUse = if (state.spec.isUpscaler) ({ onUseUpscaler(state.spec.id) }) else null,
                    )
                }
                if (optionalModels.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    DottedDivider()
                    Text("LEGACY MANUAL PACKS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    optionalModels.forEach { file ->
                        PackRow(file = file, onDelete = { onDeletePackFile(file) })
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { modelPicker.launch(arrayOf("*/*")) },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("import_model_pack_button"),
                ) {
                    Icon(Icons.Outlined.Memory, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("IMPORT LOCAL MODEL FILE", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        // Storage Cleanup
        item { SectionHeader("Local Storage") }
        item {
            SettingsCard {
                AuditRow("TEMP CACHE", FileStorageManager.formatBytes(cacheBytes).uppercase())
                AuditRow("STAGED OUTPUTS", FileStorageManager.formatBytes(outputsBytes).uppercase())
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onClearCache,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth().testTag("clear_cache_button"),
                ) {
                    Icon(Icons.Outlined.CleaningServices, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("CLEAR TEMP CACHE", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        // Scope & Limitations
        item { SectionHeader("Limitations") }
        item {
            SettingsCard {
                Text(
                    "• DOCX/XLSX/PPTX conversions use lightweight local XML/ZIP parsers; complex formatting simplifies.\n" +
                    "• HTML-to-PDF uses a locked-down sandboxed WebView solely for conversion (JavaScript off, network/file access blocked) — this app is fully native.\n" +
                    "• PDF compression & redaction rasterize pages so hidden layers are permanently flattened.\n" +
                    "• Optional Real-ESRGAN NCNN models (BSD-3-Clause, v0.2.5.0) are verified per file via SHA-256 against official release hashes. Real native NCNN compilation requires Android NDK + CMake (configured automatically in GitHub Actions CI).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(modifier = Modifier.padding(16.dp), content = content)
    }
}

@Composable
private fun AuditRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun PackRow(file: File, onDelete: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(file.name, style = MaterialTheme.typography.titleSmall)
            Text(FileStorageManager.formatBytes(file.length()).uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove pack", tint = NothingRed, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun AiModelRow(
    state: ModelState,
    compat: CompatibilityCheckResult,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onUse: (() -> Unit)?,
) {
    val spec = state.spec
    val statusLabel = when (state.status) {
        ModelInstallStatus.INSTALLED -> "INSTALLED"
        ModelInstallStatus.UPDATE_AVAILABLE -> "UPDATE"
        ModelInstallStatus.DOWNLOADING -> "DL ${(state.progress * 100).toInt()}%"
        ModelInstallStatus.VERIFYING -> "VERIFYING"
        ModelInstallStatus.INSTALLING -> "INSTALLING"
        ModelInstallStatus.ERROR -> "ERROR"
        ModelInstallStatus.NOT_CONFIGURED -> "UNCONFIGURED"
        ModelInstallStatus.NOT_INSTALLED -> "AVAILABLE"
    }
    val sizeText = when {
        state.installedRecord != null -> com.fileflow.studio.ai.formatDecimalMb(state.installedRecord.installedSizeBytes)
        spec.hasVerifiedSource -> com.fileflow.studio.ai.formatDecimalMb(spec.totalDownloadBytes)
        else -> "Source unset"
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(spec.displayTitle, style = MaterialTheme.typography.titleSmall)
                Text(
                    "${spec.version} · $sizeText · ${spec.license} · ${if (compat.isCompatible) "Compatible" else "Check device"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Surface(
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, if (state.status == ModelInstallStatus.ERROR) NothingRed else MaterialTheme.colorScheme.outline),
            ) {
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (state.status == ModelInstallStatus.ERROR) NothingRed else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                )
            }
        }
        Text(
            spec.description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.status == ModelInstallStatus.DOWNLOADING ||
            state.status == ModelInstallStatus.VERIFYING ||
            state.status == ModelInstallStatus.INSTALLING
        ) {
            LinearProgressIndicator(
                progress = { state.progress },
                modifier = Modifier.fillMaxWidth().height(3.dp),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (state.status) {
                ModelInstallStatus.DOWNLOADING,
                ModelInstallStatus.VERIFYING,
                ModelInstallStatus.INSTALLING -> {
                    OutlinedButton(onClick = onCancel, shape = RoundedCornerShape(999.dp), modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("CANCEL", color = NothingRed, style = MaterialTheme.typography.labelSmall)
                    }
                }
                ModelInstallStatus.INSTALLED -> {
                    if (onUse != null) {
                        Button(onClick = onUse, shape = RoundedCornerShape(999.dp), modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("USE", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    OutlinedButton(onClick = onDelete, shape = RoundedCornerShape(999.dp), modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("DELETE", color = NothingRed, style = MaterialTheme.typography.labelSmall)
                    }
                }
                ModelInstallStatus.UPDATE_AVAILABLE -> {
                    Button(onClick = onDownload, shape = RoundedCornerShape(999.dp), modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("UPDATE", style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(onClick = onDelete, shape = RoundedCornerShape(999.dp), modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("DELETE", color = NothingRed, style = MaterialTheme.typography.labelSmall)
                    }
                }
                ModelInstallStatus.ERROR -> {
                    Button(onClick = onDownload, shape = RoundedCornerShape(999.dp), modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("RETRY", style = MaterialTheme.typography.labelSmall)
                    }
                }
                ModelInstallStatus.NOT_INSTALLED,
                ModelInstallStatus.NOT_CONFIGURED -> {
                    OutlinedButton(
                        onClick = onDownload,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("settings_dl_${spec.id}"),
                    ) {
                        Text(if (spec.hasVerifiedSource) "DOWNLOAD" else "SOURCE INFO", style = MaterialTheme.typography.labelSmall)
                    }
                    if (onUse != null) {
                        TextButton(onClick = onUse, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("OPEN", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

