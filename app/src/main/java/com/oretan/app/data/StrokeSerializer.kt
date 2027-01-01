package com.oretan.app.data

import androidx.ink.brush.Brush
import androidx.ink.brush.BrushFamily
import androidx.ink.brush.StockBrushes
import androidx.ink.storage.decode
import androidx.ink.storage.encode
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInputBatch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

@Serializable
data class SerializedDocumentPayload(
    val version: Int = 1,
    val pages: List<SerializedPage> = emptyList(),
)

@Serializable
data class SerializedPage(
    val id: String,
    val paperStyle: PaperStyle = PaperStyle.BLANK,
    val strokes: List<SerializedStroke> = emptyList(),
    val texts: List<NoteTextItem> = emptyList(),
    val images: List<NoteImageItem> = emptyList(),
    val pdfFilePath: String? = null,
    val pdfPageIndex: Int? = null,
)

@Serializable
data class SerializedStroke(
    val inputs: ByteArray,
    val brush: SerializedBrush,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SerializedStroke) return false
        return inputs.contentEquals(other.inputs) && brush == other.brush
    }

    override fun hashCode(): Int {
        var result = inputs.contentHashCode()
        result = 31 * result + brush.hashCode()
        return result
    }
}

@Serializable
data class SerializedBrush(
    val size: Float,
    val colorLong: Long,
    val epsilon: Float,
    val stockBrush: SerializedStockBrush,
)

@Serializable
enum class SerializedStockBrush {
    PRESSURE_PEN,
    MARKER,
    HIGHLIGHTER,
    DASHED_LINE,
}

object StrokeSerializer {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun familyToEnum(family: BrushFamily): SerializedStockBrush = when (family) {
        StockBrushes.pressurePen() -> SerializedStockBrush.PRESSURE_PEN
        StockBrushes.highlighter() -> SerializedStockBrush.HIGHLIGHTER
        StockBrushes.dashedLine() -> SerializedStockBrush.DASHED_LINE
        else -> SerializedStockBrush.MARKER
    }

    private fun enumToFamily(stockBrush: SerializedStockBrush): BrushFamily = when (stockBrush) {
        SerializedStockBrush.PRESSURE_PEN -> StockBrushes.pressurePen()
        SerializedStockBrush.HIGHLIGHTER -> StockBrushes.highlighter()
        SerializedStockBrush.DASHED_LINE -> StockBrushes.dashedLine()
        SerializedStockBrush.MARKER -> StockBrushes.marker()
    }

    fun serializeStroke(stroke: Stroke): SerializedStroke {
        val encodedInputs = ByteArrayOutputStream().use { out ->
            stroke.inputs.encode(out)
            out.toByteArray()
        }
        return SerializedStroke(
            inputs = encodedInputs,
            brush = SerializedBrush(
                size = stroke.brush.size,
                colorLong = stroke.brush.colorLong,
                epsilon = stroke.brush.epsilon,
                stockBrush = familyToEnum(stroke.brush.family),
            ),
        )
    }

    fun deserializeStroke(serialized: SerializedStroke): Stroke? {
        return runCatching {
            val inputs = ByteArrayInputStream(serialized.inputs).use { inputStream ->
                StrokeInputBatch.decode(inputStream)
            }
            val safeSize = serialized.brush.size.coerceAtLeast(0.5f)
            val safeEpsilon = serialized.brush.epsilon.coerceIn(0.01f, safeSize)
            val brush = Brush.createWithColorLong(
                family = enumToFamily(serialized.brush.stockBrush),
                colorLong = serialized.brush.colorLong,
                size = safeSize,
                epsilon = safeEpsilon,
            )
            Stroke(brush = brush, inputs = inputs)
        }.getOrNull()
    }

    fun serializePages(pages: List<NotePage>): String {
        val payload = SerializedDocumentPayload(
            version = 1,
            pages = pages.map { page ->
                SerializedPage(
                    id = page.id,
                    paperStyle = page.paperStyle,
                    strokes = page.strokes.map(::serializeStroke),
                    texts = page.texts,
                    images = page.images,
                    pdfFilePath = page.pdfFilePath,
                    pdfPageIndex = page.pdfPageIndex,
                )
            },
        )
        return json.encodeToString(payload)
    }

    fun deserializePages(rawJson: String): List<NotePage> {
        if (rawJson.isBlank()) return listOf(NotePage())
        return runCatching {
            val payload = json.decodeFromString<SerializedDocumentPayload>(rawJson)
            if (payload.pages.isEmpty()) {
                listOf(NotePage())
            } else {
                payload.pages.map { serializedPage ->
                    NotePage(
                        id = serializedPage.id,
                        paperStyle = serializedPage.paperStyle,
                        strokes = serializedPage.strokes.mapNotNull(::deserializeStroke),
                        texts = serializedPage.texts,
                        images = serializedPage.images,
                        pdfFilePath = serializedPage.pdfFilePath,
                        pdfPageIndex = serializedPage.pdfPageIndex,
                    )
                }
            }
        }.getOrDefault(listOf(NotePage()))
    }
}
