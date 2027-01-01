package com.oretan.app.ink

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withMatrix
import androidx.core.graphics.withSave
import androidx.ink.brush.StockBrushes
import androidx.ink.brush.TextureBitmapStore
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import com.oretan.app.data.NoteDocument
import com.oretan.app.data.NotePage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

object InkExporter {
    private val emptyTextureStore = TextureBitmapStore { null }
    private val multiplyPaint = Paint().apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
    }

    /**
     * Renders a single [NotePage] onto any [Canvas] scaled to [targetWidth] x [targetHeight].
     * Uses Jetpack Ink's official [CanvasStrokeRenderer] with Multiply blending for highlighters.
     */
    fun renderPageToCanvas(
        canvas: Canvas,
        page: NotePage,
        targetWidth: Float,
        targetHeight: Float,
        renderer: CanvasStrokeRenderer = CanvasStrokeRenderer.create(emptyTextureStore),
        includeInk: Boolean = true,
    ) {
        val scaleX = targetWidth / PageMetrics.PAGE_WIDTH
        val scaleY = targetHeight / PageMetrics.PAGE_HEIGHT
        val scale = minOf(scaleX, scaleY)
        val matrix = Matrix().apply { setScale(scale, scale) }

        if (page.isPdfPage) {
            val rendered = PdfPageManager.drawPdfPageToCanvas(
                canvas = canvas,
                pdfFilePath = page.pdfFilePath!!,
                pageIndex = page.pdfPageIndex!!,
                targetWidth = targetWidth.toInt().coerceAtLeast(1),
                targetHeight = targetHeight.toInt().coerceAtLeast(1),
                forPrint = true,
            )
            if (!rendered) {
                canvas.withMatrix(matrix) {
                    PaperBackgroundDrawer.drawPageBackground(this, page.paperStyle)
                }
            }
        } else {
            canvas.withMatrix(matrix) {
                PaperBackgroundDrawer.drawPageBackground(this, page.paperStyle)
            }
        }

        if (page.images.isNotEmpty()) {
            canvas.withMatrix(matrix) {
                page.images.forEach { imageItem ->
                    PageImageManager.drawImageForExport(this, imageItem)
                }
            }
        }

        if (!includeInk) return

        if (page.strokes.isNotEmpty()) {
            page.strokes.forEach { stroke ->
                drawStrokeWithProperBlend(canvas, stroke, matrix, renderer, targetWidth, targetHeight)
            }
        }

        if (page.texts.isNotEmpty()) {
            canvas.withMatrix(matrix) {
                page.texts.forEach { textItem ->
                    PageTextRenderer.drawTextItem(this, textItem, showSelectionFrame = false)
                }
            }
        }
    }

    private fun drawStrokeWithProperBlend(
        canvas: Canvas,
        stroke: Stroke,
        matrix: Matrix,
        renderer: CanvasStrokeRenderer,
        width: Float,
        height: Float,
    ) {
        val isHighlighter = stroke.brush.family == StockBrushes.highlighter()
        if (isHighlighter) {
            val saveCount = canvas.saveLayer(0f, 0f, width, height, multiplyPaint)
            canvas.withMatrix(matrix) {
                renderer.draw(canvas = this, stroke = stroke, strokeToScreenTransform = matrix)
            }
            canvas.restoreToCount(saveCount)
        } else {
            canvas.withMatrix(matrix) {
                renderer.draw(canvas = this, stroke = stroke, strokeToScreenTransform = matrix)
            }
        }
    }

    /**
     * Generates a crisp A4 preview thumbnail for the Home screen grid.
     */
    suspend fun generateThumbnail(
        context: Context,
        noteId: Long,
        firstPage: NotePage,
    ): String = withContext(Dispatchers.IO) {
        val thumbDir = File(context.filesDir, "thumbnails").apply { mkdirs() }
        val file = File(thumbDir, "note_$noteId.png")
        val width = 420
        val height = (width * (PageMetrics.PAGE_HEIGHT / PageMetrics.PAGE_WIDTH)).toInt()
        val bitmap = createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        renderPageToCanvas(
            canvas = canvas,
            page = firstPage,
            targetWidth = width.toFloat(),
            targetHeight = height.toFloat(),
        )
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 90, out)
        }
        bitmap.recycle()
        file.absolutePath
    }

    /**
     * Exports all pages of [document] into a multi-page A4 PDF file ready to share.
     */
    suspend fun exportToPdf(
        context: Context,
        document: NoteDocument,
        includeInk: Boolean = true,
    ): Uri = withContext(Dispatchers.IO) {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val safeName = sanitizeFilename(document.title)
        val pdfFile = File(exportDir, "$safeName.pdf")

        // Standard A4 at 144 DPI (crisp vectors & smooth rasterization)
        val pdfWidth = 1190
        val pdfHeight = 1684

        val pdfDocument = PdfDocument()
        val renderer = CanvasStrokeRenderer.create(emptyTextureStore)
        try {
            document.pages.forEachIndexed { index, page ->
                val pageInfo = PdfDocument.PageInfo.Builder(pdfWidth, pdfHeight, index + 1).create()
                val pdfPage = pdfDocument.startPage(pageInfo)
                renderPageToCanvas(
                    canvas = pdfPage.canvas,
                    page = page,
                    targetWidth = pdfWidth.toFloat(),
                    targetHeight = pdfHeight.toFloat(),
                    renderer = renderer,
                    includeInk = includeInk,
                )
                pdfDocument.finishPage(pdfPage)
            }
            FileOutputStream(pdfFile).use { out ->
                pdfDocument.writeTo(out)
            }
        } finally {
            pdfDocument.close()
        }

        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", pdfFile)
    }

    /**
     * Exports a single page (or stitched multi-page vertical PNG) for easy WhatsApp sharing.
     */
    suspend fun exportToPng(
        context: Context,
        document: NoteDocument,
        pageIndex: Int? = null,
        includeInk: Boolean = true,
    ): Uri = withContext(Dispatchers.IO) {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val safeName = sanitizeFilename(document.title)
        val suffix = if (pageIndex != null) "_hal${pageIndex + 1}" else ""
        val pngFile = File(exportDir, "${safeName}${suffix}.png")

        val pagesToExport = if (pageIndex != null && pageIndex in document.pages.indices) {
            listOf(document.pages[pageIndex])
        } else {
            document.pages
        }

        val pageWidthPx = 1400
        val pageHeightPx = (pageWidthPx * (PageMetrics.PAGE_HEIGHT / PageMetrics.PAGE_WIDTH)).toInt()
        val dividerPx = 20
        val totalHeightPx = pagesToExport.size * pageHeightPx +
            (pagesToExport.size - 1).coerceAtLeast(0) * dividerPx

        val bitmap = createBitmap(pageWidthPx, totalHeightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(24, 25, 27))
        val renderer = CanvasStrokeRenderer.create(emptyTextureStore)

        pagesToExport.forEachIndexed { idx, page ->
            val topY = idx * (pageHeightPx + dividerPx).toFloat()
            canvas.withSave {
                translate(0f, topY)
                clipRect(0f, 0f, pageWidthPx.toFloat(), pageHeightPx.toFloat())
                renderPageToCanvas(
                    canvas = this,
                    page = page,
                    targetWidth = pageWidthPx.toFloat(),
                    targetHeight = pageHeightPx.toFloat(),
                    renderer = renderer,
                    includeInk = includeInk,
                )
            }
        }

        FileOutputStream(pngFile).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bitmap.recycle()

        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", pngFile)
    }

    fun launchShareSheet(
        context: Context,
        uri: Uri,
        mimeType: String,
        title: String,
    ) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "Bagikan $title")
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }

    private fun sanitizeFilename(raw: String): String {
        val cleaned = raw.trim().replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")
        return cleaned.ifBlank { "Oretan" }.take(48)
    }
}
