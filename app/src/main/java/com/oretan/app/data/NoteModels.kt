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

@Serializable
data class NoteTextItem(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val x: Float,
    val y: Float,
    val fontSize: Float = 30f,
    val colorArgb: Int = 0xFF1F1F1F.toInt(),
    val isBold: Boolean = false,
    val maxWidth: Float = 760f,
)

@Serializable
data class NoteImageItem(
    val id: String = UUID.randomUUID().toString(),
    val filePath: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val cropLeft: Float = 0f,
    val cropTop: Float = 0f,
    val cropRight: Float = 1f,
    val cropBottom: Float = 1f,
)

data class NotePage(
    val id: String = UUID.randomUUID().toString(),
    val paperStyle: PaperStyle = PaperStyle.BLANK,
    val strokes: List<Stroke> = emptyList(),
    val texts: List<NoteTextItem> = emptyList(),
    val images: List<NoteImageItem> = emptyList(),
    val pdfFilePath: String? = null,
    val pdfPageIndex: Int? = null,
) {
    val isPdfPage: Boolean
        get() = !pdfFilePath.isNullOrBlank() && pdfPageIndex != null
}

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
