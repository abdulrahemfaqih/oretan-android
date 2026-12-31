package com.oretan.app.data

import android.content.Context
import com.oretan.app.ink.InkExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File

class NoteRepository(
    private val context: Context,
    private val dao: NoteDao,
) {
    fun observeSummaries(): Flow<List<NoteSummary>> =
        dao.observeSummaries().map { rows ->
            rows.map { row ->
                NoteSummary(
                    id = row.id,
                    title = row.title,
                    pageCount = row.page_count,
                    createdAt = row.created_at,
                    updatedAt = row.updated_at,
                    thumbnailPath = row.thumbnail_path,
                )
            }
        }

    suspend fun createNewNote(
        title: String = "Kertas Kosong",
        paperStyle: PaperStyle = PaperStyle.BLANK,
    ): NoteDocument = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val initialPages = listOf(NotePage(paperStyle = paperStyle))
        val entity = NoteEntity(
            title = title,
            pagesJson = StrokeSerializer.serializePages(initialPages),
            pageCount = initialPages.size,
            createdAt = now,
            updatedAt = now,
            thumbnailPath = null,
        )
        val newId = dao.insert(entity)
        val thumbPath = InkExporter.generateThumbnail(context, newId, initialPages.first())
        val finalEntity = entity.copy(id = newId, thumbnailPath = thumbPath)
        dao.update(finalEntity)
        NoteDocument(
            id = newId,
            title = title,
            pages = initialPages,
            createdAt = now,
            updatedAt = now,
            thumbnailPath = thumbPath,
        )
    }

    suspend fun loadNote(id: Long): NoteDocument? = withContext(Dispatchers.IO) {
        val entity = dao.getById(id) ?: return@withContext null
        val pages = StrokeSerializer.deserializePages(entity.pagesJson)
        NoteDocument(
            id = entity.id,
            title = entity.title,
            pages = pages,
            createdAt = entity.createdAt,
            updatedAt = entity.updatedAt,
            thumbnailPath = entity.thumbnailPath,
        )
    }

    suspend fun saveNote(document: NoteDocument): NoteDocument = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val pagesJson = StrokeSerializer.serializePages(document.pages)
        val safePages = document.pages.ifEmpty { listOf(NotePage()) }
        val thumbPath = InkExporter.generateThumbnail(context, document.id, safePages.first())
        val entity = NoteEntity(
            id = document.id,
            title = document.title.trim().ifBlank { "Kertas Kosong" },
            pagesJson = pagesJson,
            pageCount = safePages.size,
            createdAt = document.createdAt,
            updatedAt = now,
            thumbnailPath = thumbPath,
        )
        if (document.id == 0L) {
            val insertedId = dao.insert(entity)
            val realThumb = InkExporter.generateThumbnail(context, insertedId, safePages.first())
            dao.update(entity.copy(id = insertedId, thumbnailPath = realThumb))
            document.copy(id = insertedId, updatedAt = now, thumbnailPath = realThumb)
        } else {
            dao.update(entity)
            document.copy(updatedAt = now, thumbnailPath = thumbPath)
        }
    }

    suspend fun saveCopy(document: NoteDocument): NoteDocument = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val copyTitle = "${document.title.trim().ifBlank { "Kertas Kosong" }} (Salinan)"
        val safePages = document.pages.ifEmpty { listOf(NotePage()) }
        val entity = NoteEntity(
            id = 0L,
            title = copyTitle,
            pagesJson = StrokeSerializer.serializePages(safePages),
            pageCount = safePages.size,
            createdAt = now,
            updatedAt = now,
            thumbnailPath = null,
        )
        val newId = dao.insert(entity)
        val thumbPath = InkExporter.generateThumbnail(context, newId, safePages.first())
        dao.update(entity.copy(id = newId, thumbnailPath = thumbPath))
        document.copy(
            id = newId,
            title = copyTitle,
            createdAt = now,
            updatedAt = now,
            thumbnailPath = thumbPath,
        )
    }

    suspend fun renameNote(id: Long, newTitle: String) = withContext(Dispatchers.IO) {
        val cleaned = newTitle.trim().ifBlank { "Kertas Kosong" }
        dao.rename(id, cleaned, System.currentTimeMillis())
    }

    suspend fun deleteNote(id: Long) = withContext(Dispatchers.IO) {
        val existing = dao.getById(id)
        dao.deleteById(id)
        existing?.thumbnailPath?.let { path ->
            runCatching { File(path).delete() }
        }
    }
}
