package com.fileflow.studio.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

object HistoryStatus {
    const val QUEUED = "QUEUED"
    const val RUNNING = "RUNNING"
    const val COMPLETED = "COMPLETED"
    const val FAILED = "FAILED"
    const val CANCELLED = "CANCELLED"
}

@Entity(tableName = "processing_history")
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val toolId: String,
    val toolTitle: String,
    val category: String,
    val inputNames: String,
    val inputTotalBytes: Long,
    val outputPath: String? = null,
    val outputDisplayName: String? = null,
    val outputMimeType: String? = null,
    val outputBytes: Long = 0L,
    val status: String = HistoryStatus.COMPLETED,
    val summary: String = "",
    val errorMessage: String? = null,
    val durationMs: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
)
