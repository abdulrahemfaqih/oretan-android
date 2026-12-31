package com.oretan.app.data

import androidx.ink.strokes.Stroke
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class PaperStyle(val label: String) {
    BLANK("Polos"),
    RULED("Bergaris"),
    GRID("Kotak-kotak"),
}

data class NotePage(
    val id: String = UUID.randomUUID().toString(),
    val paperStyle: PaperStyle = PaperStyle.BLANK,
    val strokes: List<Stroke> = emptyList(),
)

data class NoteDocument(
    val id: Long = 0L,
    val title: String = "Oretan Baru",
    val pages: List<NotePage> = listOf(NotePage()),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val thumbnailPath: String? = null,
)

data class NoteSummary(
    val id: Long,
    val title: String,
    val pageCount: Int,
    val createdAt: Long,
    val updatedAt: Long,
    val thumbnailPath: String?,
)
