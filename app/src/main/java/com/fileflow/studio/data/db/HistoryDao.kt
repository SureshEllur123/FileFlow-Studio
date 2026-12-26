package com.fileflow.studio.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.fileflow.studio.data.model.HistoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface HistoryDao {
    @Query("SELECT * FROM processing_history ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM processing_history WHERE status = :status ORDER BY createdAt DESC")
    fun observeByStatus(status: String): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM processing_history ORDER BY createdAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<HistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: HistoryEntity): Long

    @Update
    suspend fun update(entry: HistoryEntity)

    @Query("DELETE FROM processing_history WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM processing_history")
    suspend fun clearAll()
}
