package com.fileflow.studio.data.model

import android.net.Uri
import java.io.File

data class LocalInputFile(
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long,
    val mimeType: String,
)

data class ProcessedOutput(
    val files: List<OutputFile>,
    val summary: String,
    val validationNote: String,
    val inputTotalBytes: Long,
    val durationMs: Long,
    val textContent: String? = null,
) {
    val totalOutputBytes: Long get() = files.sumOf { it.file.length() }
    val primaryFile: OutputFile? get() = files.firstOrNull()
}

data class OutputFile(
    val file: File,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long = file.length(),
)

data class QueueTask(
    val id: String,
    val toolId: ToolId,
    val toolTitle: String,
    val status: String,
    val progress: Float = 0f,
    val statusMessage: String = "Preparing…",
    val errorMessage: String? = null,
    val inputSummary: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)
