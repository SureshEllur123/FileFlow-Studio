package com.fileflow.studio.ui.screens.workspace

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.fileflow.studio.data.model.LocalInputFile
import com.fileflow.studio.data.model.ToolId
import com.fileflow.studio.processing.*
import com.fileflow.studio.ui.MainViewModel
import com.fileflow.studio.ui.components.BitmapThumbnail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun ImageToolControls(
    toolId: ToolId,
    inputs: List<LocalInputFile>,
    defaultFormat: ImageOutFormat,
    defaultQuality: Int,
    defaultStripExif: Boolean,
    viewModel: MainViewModel,
    isRunning: Boolean,
) {
    val first = inputs.firstOrNull() ?: return
    val imageProcessor = viewModel.container.imageProcessor

    var previewBmp by remember { mutableStateOf<Bitmap?>(null) }
    var dims by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var exifList by remember { mutableStateOf<List<ExifEntry>>(emptyList()) }

    LaunchedEffect(first.uri, toolId) {
        withContext(Dispatchers.IO) {
            previewBmp = imageProcessor.decodeThumbnail(first.uri, 420)
            dims = imageProcessor.getImageDimensions(first.uri)
            if (toolId == ToolId.IMG_METADATA_EXIF) {
                exifList = imageProcessor.inspectExif(first.uri)
            }
        }
    }

    var format by remember { mutableStateOf(defaultFormat) }
    var quality by remember { mutableFloatStateOf(defaultQuality.toFloat()) }
    var stripExif by remember { mutableStateOf(defaultStripExif) }

    // Compress target
    var targetKbText by remember { mutableStateOf("200") }
    var targetUnitIsMb by remember { mutableStateOf(false) }

    // Resize
    var widthText by remember(dims) { mutableStateOf((dims?.first ?: 1080).toString()) }
    var heightText by remember(dims) { mutableStateOf((dims?.second ?: 1080).toString()) }
    var lockAspect by remember { mutableStateOf(true) }

    // Crop
    var aspect by remember { mutableStateOf(CropAspect.SQUARE) }
    var cropPercent by remember { mutableFloatStateOf(0.85f) }

    // Rotate / Flip
    var rotationDeg by remember { mutableFloatStateOf(90f) }
    var flipH by remember { mutableStateOf(false) }
    var flipV by remember { mutableStateOf(false) }

    // Watermark
    var watermarkText by remember { mutableStateOf("FileFlow Local") }
    var wmOpacity by remember { mutableFloatStateOf(0.55f) }
    var wmScale by remember { mutableFloatStateOf(1f) }
    var wmPosition by remember { mutableStateOf(WatermarkPosition.BOTTOM_RIGHT) }

    // Adjust & Enhance
    var brightness by remember { mutableFloatStateOf(0f) }
    var contrast by remember { mutableFloatStateOf(1f) }
    var saturation by remember { mutableFloatStateOf(1f) }
    var grayscale by remember { mutableStateOf(false) }
    var sharpen by remember { mutableFloatStateOf(0f) }
    var denoise by remember { mutableStateOf(false) }
    var upscale by remember { mutableFloatStateOf(1f) }

    // Batch
    var batchMaxDim by remember { mutableFloatStateOf(1920f) }

    // Compact preview header
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BitmapThumbnail(
            bitmap = previewBmp,
            contentDescription = first.displayName,
            modifier = Modifier.size(68.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(first.displayName, style = MaterialTheme.typography.titleSmall, maxLines = 1)
            Text(
                text = buildString {
                    append(FileStorageManager.formatBytes(first.sizeBytes))
                    dims?.let { append(" · ${it.first}×${it.second} px") }
                    if (inputs.size > 1) append(" · +${inputs.size - 1} more")
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    when (toolId) {
        ToolId.IMG_COMPRESS -> {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = targetKbText,
                    onValueChange = { targetKbText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                    label = { Text(if (targetUnitIsMb) "Target size (MB)" else "Target size (KB)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1f).testTag("target_size_input"),
                    shape = RoundedCornerShape(12.dp),
                )
                FilterChip(
                    selected = !targetUnitIsMb,
                    onClick = { targetUnitIsMb = false },
                    label = { Text("KB") },
                )
                FilterChip(
                    selected = targetUnitIsMb,
                    onClick = { targetUnitIsMb = true },
                    label = { Text("MB") },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("50", "100", "200", "500").forEach { preset ->
                    AssistChip(onClick = { targetUnitIsMb = false; targetKbText = preset }, label = { Text("${preset}KB") })
                }
            }
            FormatPickerRow(format = format, onSelect = { format = it })
            ExifToggleRow(stripExif) { stripExif = it }
            RunButton(
                label = "Compress to Target Size",
                enabled = !isRunning && (targetKbText.toDoubleOrNull() ?: 0.0) > 0,
            ) {
                val num = targetKbText.toDoubleOrNull() ?: 200.0
                val bytes = if (targetUnitIsMb) (num * 1024 * 1024).toLong() else (num * 1024).toLong()
                viewModel.runToolJob(toolId, first.displayName) { onP ->
                    imageProcessor.compressToTargetSize(first.uri, first.displayName, first.sizeBytes, bytes, format, stripExif, onP)
                }
            }
        }

        ToolId.IMG_RESIZE -> {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = widthText,
                    onValueChange = { v ->
                        val digits = v.filter { it.isDigit() }
                        widthText = digits
                        if (lockAspect && dims != null) {
                            digits.toIntOrNull()?.let { nw ->
                                heightText = ((nw * dims!!.second.toFloat()) / dims!!.first.coerceAtLeast(1)).roundToInt().toString()
                            }
                        }
                    },
                    label = { Text("Width (px)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                )
                OutlinedTextField(
                    value = heightText,
                    onValueChange = { v ->
                        val digits = v.filter { it.isDigit() }
                        heightText = digits
                        if (lockAspect && dims != null) {
                            digits.toIntOrNull()?.let { nh ->
                                widthText = ((nh * dims!!.first.toFloat()) / dims!!.second.coerceAtLeast(1)).roundToInt().toString()
                            }
                        }
                    },
                    label = { Text("Height (px)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text("Lock aspect ratio", style = MaterialTheme.typography.titleSmall)
                Switch(checked = lockAspect, onCheckedChange = { lockAspect = it })
            }
            FormatPickerRow(format) { format = it }
            QualitySliderRow(quality) { quality = it }
            ExifToggleRow(stripExif) { stripExif = it }
            RunButton("Resize Image", !isRunning) {
                val tw = widthText.toIntOrNull() ?: dims?.first ?: 1080
                val th = heightText.toIntOrNull() ?: dims?.second ?: 1080
                viewModel.runToolJob(toolId, first.displayName) { onP ->
                    imageProcessor.resizeImage(first.uri, first.displayName, first.sizeBytes, tw, th, format, quality.toInt(), stripExif, onP)
                }
            }
        }

        ToolId.IMG_CONVERT -> {
            FormatPickerRow(format) { format = it }
            QualitySliderRow(quality) { quality = it }
            ExifToggleRow(stripExif) { stripExif = it }
            RunButton("Convert to ${format.label}", !isRunning) {
                viewModel.runToolJob(toolId, first.displayName) { onP ->
                    imageProcessor.convertFormat(first.uri, first.displayName, first.sizeBytes, format, quality.toInt(), stripExif, onP)
                }
            }
        }

        ToolId.IMG_CROP -> {
            Text("Aspect ratio", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                CropAspect.entries.forEach { a ->
                    FilterChip(
                        selected = aspect == a,
                        onClick = { aspect = a },
                        label = { Text(a.label) },
                    )
                }
            }
            LabeledSlider("Centered crop scale", "${(cropPercent * 100).roundToInt()}%", cropPercent, 0.35f..1f) { cropPercent = it }
            FormatPickerRow(format) { format = it }
            RunButton("Crop Image", !isRunning) {
                viewModel.runToolJob(toolId, first.displayName) { onP ->
                    imageProcessor.cropImage(first.uri, first.displayName, first.sizeBytes, aspect, cropPercent, format, quality.toInt(), onP)
                }
            }
        }

        ToolId.IMG_ROTATE_FLIP -> {
            Text("Rotation", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0f to "0°", 90f to "90°", 180f to "180°", 270f to "270°").forEach { (deg, lbl) ->
                    FilterChip(selected = rotationDeg == deg, onClick = { rotationDeg = deg }, label = { Text(lbl) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = flipH, onClick = { flipH = !flipH }, label = { Text("Flip Horizontal") })
                FilterChip(selected = flipV, onClick = { flipV = !flipV }, label = { Text("Flip Vertical") })
            }
            FormatPickerRow(format) { format = it }
            RunButton("Apply Transform", !isRunning) {
                viewModel.runToolJob(toolId, first.displayName) { onP ->
                    imageProcessor.rotateFlipImage(first.uri, first.displayName, first.sizeBytes, rotationDeg, flipH, flipV, format, quality.toInt(), onP)
                }
            }
        }

        ToolId.IMG_WATERMARK -> {
            OutlinedTextField(
                value = watermarkText,
                onValueChange = { watermarkText = it },
                label = { Text("Watermark text") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            )
            Text("Position", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                WatermarkPosition.entries.take(2).forEach { pos ->
                    FilterChip(selected = wmPosition == pos, onClick = { wmPosition = pos }, label = { Text(pos.label) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                WatermarkPosition.entries.drop(2).forEach { pos ->
                    FilterChip(selected = wmPosition == pos, onClick = { wmPosition = pos }, label = { Text(pos.label) })
                }
            }
            LabeledSlider("Opacity", "${(wmOpacity * 100).roundToInt()}%", wmOpacity, 0.15f..1f) { wmOpacity = it }
            LabeledSlider("Text scale", "${"%.1f".format(wmScale)}×", wmScale, 0.6f..2.2f) { wmScale = it }
            RunButton("Apply Watermark", !isRunning && watermarkText.isNotBlank()) {
                viewModel.runToolJob(toolId, first.displayName) { onP ->
                    imageProcessor.applyWatermark(first.uri, first.displayName, first.sizeBytes, watermarkText, wmOpacity, wmScale, wmPosition, format, quality.toInt(), onP)
                }
            }
        }

        ToolId.IMG_ADJUST_ENHANCE -> {
            LabeledSlider("Brightness", "${brightness.roundToInt()}", brightness, -60f..60f) { brightness = it }
            LabeledSlider("Contrast", "${"%.2f".format(contrast)}×", contrast, 0.5f..1.8f) { contrast = it }
            LabeledSlider("Saturation", "${"%.2f".format(saturation)}×", saturation, 0f..2f) { saturation = it }
            LabeledSlider("Sharpen (3×3 kernel)", "${(sharpen * 100).roundToInt()}%", sharpen, 0f..1f) { sharpen = it }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = grayscale, onClick = { grayscale = !grayscale }, label = { Text("Grayscale") })
                FilterChip(selected = denoise, onClick = { denoise = !denoise }, label = { Text("Denoise (3×3)") })
            }
            Text("Conventional bicubic upscale", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1f to "1×", 1.5f to "1.5×", 2f to "2×").forEach { (f, lbl) ->
                    FilterChip(selected = upscale == f, onClick = { upscale = f }, label = { Text(lbl) })
                }
            }
            FormatPickerRow(format) { format = it }
            RunButton("Apply Local Enhancements", !isRunning) {
                val p = ImageAdjustParams(brightness, contrast, saturation, grayscale, sharpen, denoise, upscale)
                viewModel.runToolJob(toolId, first.displayName) { onP ->
                    imageProcessor.adjustAndEnhance(first.uri, first.displayName, first.sizeBytes, p, format, quality.toInt(), onP)
                }
            }
        }

        ToolId.IMG_METADATA_EXIF -> {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Detected EXIF Tags (${exifList.size})", style = MaterialTheme.typography.titleSmall)
                    if (exifList.isEmpty()) {
                        Text("No EXIF metadata tags found in this image.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        exifList.forEach { entry ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(entry.tag, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(entry.value.take(28), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
            RunButton("Save EXIF-Stripped Clean Copy", !isRunning) {
                viewModel.runToolJob(toolId, first.displayName) { onP ->
                    imageProcessor.stripExifMetadata(first.uri, first.displayName, first.sizeBytes, onP)
                }
            }
        }

        ToolId.IMG_BATCH -> {
            Text("Batch settings for ${inputs.size} image(s)", style = MaterialTheme.typography.titleSmall)
            LabeledSlider("Max longest edge", "${batchMaxDim.roundToInt()} px", batchMaxDim, 720f..3000f) { batchMaxDim = it }
            FormatPickerRow(format) { format = it }
            QualitySliderRow(quality) { quality = it }
            ExifToggleRow(stripExif) { stripExif = it }
            RunButton("Process ${inputs.size} Image(s)", !isRunning) {
                val list = inputs.map { it.uri to (it.displayName to it.sizeBytes) }
                viewModel.runToolJob(toolId, "${inputs.size} images") { onP ->
                    imageProcessor.batchProcess(list, batchMaxDim.roundToInt(), format, quality.toInt(), stripExif, onP)
                }
            }
        }

        else -> {}
    }
}

@Composable
internal fun FormatPickerRow(format: ImageOutFormat, onSelect: (ImageOutFormat) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Output format", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ImageOutFormat.entries.forEach { fmt ->
                FilterChip(selected = format == fmt, onClick = { onSelect(fmt) }, label = { Text(fmt.label) })
            }
        }
    }
}

@Composable
internal fun QualitySliderRow(quality: Float, onChange: (Float) -> Unit) {
    LabeledSlider("Quality", "${quality.roundToInt()}%", quality, 20f..100f, onChange)
}

@Composable
internal fun ExifToggleRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("Strip EXIF metadata (JPEG)", style = MaterialTheme.typography.titleSmall)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
internal fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(valueText, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}

@Composable
internal fun RunButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().height(52.dp).testTag("run_tool_button"),
        shape = RoundedCornerShape(999.dp),
    ) {
        Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label.uppercase(), style = MaterialTheme.typography.labelLarge)
    }
}
