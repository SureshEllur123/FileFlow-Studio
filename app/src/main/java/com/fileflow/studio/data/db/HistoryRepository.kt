package com.fileflow.studio.data.db

import com.fileflow.studio.data.model.HistoryEntity
import kotlinx.coroutines.flow.Flow

class HistoryRepository(private val dao: HistoryDao) {
    val allHistory: Flow<List<HistoryEntity>> = dao.observeAll()
    val recentHistory: Flow<List<HistoryEntity>> = dao.observeRecent(5)

    suspend fun insert(entry: HistoryEntity): Long = dao.insert(entry)
    suspend fun update(entry: HistoryEntity) = dao.update(entry)
    suspend fun deleteById(id: Long) = dao.deleteById(id)
    suspend fun clearAll() = dao.clearAll()
}
