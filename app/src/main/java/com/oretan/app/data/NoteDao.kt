package com.oretan.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class NoteSummaryRow(
    val id: Long,
    val title: String,
    val page_count: Int,
    val created_at: Long,
    val updated_at: Long,
    val thumbnail_path: String?,
)

@Dao
interface NoteDao {
    @Query(
        """
        SELECT id, title, page_count, created_at, updated_at, thumbnail_path
        FROM notes
        ORDER BY updated_at DESC
        """
    )
    fun observeSummaries(): Flow<List<NoteSummaryRow>>

    @Query("SELECT * FROM notes WHERE id = :id")
    suspend fun getById(id: Long): NoteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: NoteEntity): Long

    @Update
    suspend fun update(entity: NoteEntity)

    @Query("UPDATE notes SET title = :newTitle, updated_at = :updatedAt WHERE id = :id")
    suspend fun rename(id: Long, newTitle: String, updatedAt: Long)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteById(id: Long)
}
