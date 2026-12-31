package com.oretan.app.ink

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Collections
import java.util.UUID

data class ImportedPdfInfo(
    val title: String,
    val filePath: String,
    val pageCount: Int,
)

data class HighResPdfTile(
    val pageIndex: Int,
    val pdfFilePath: String,
    val pdfPageIndex: Int,
    val canonicalRect: RectF,
    val bitmap: Bitmap,
)

/**
 * Handles importing external PDF files into app-private storage and rendering individual pages
 * crisply via Android's built-in [PdfRenderer] without third-party dependencies.
 */
object PdfPageManager {
    private val renderLock = Any()

    suspend fun importPdfToInternalStorage(
        context: Context,
        sourceUri: Uri,
    ): ImportedPdfInfo = withContext(Dispatchers.IO) {
        val pdfDir = File(context.filesDir, "pdfs").apply { mkdirs() }
        val destFile = File(pdfDir, "pdf_${UUID.randomUUID()}.pdf")

        try {
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            } ?: throw IllegalArgumentException("File PDF tidak dapat dibuka")

            val pageCount = synchronized(renderLock) {
                ParcelFileDescriptor.open(destFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        renderer.pageCount
                    }
                }
            }

            if (pageCount <= 0) {
                destFile.delete()
                throw IllegalArgumentException("File PDF kosong (0 halaman)")
            }

            val displayTitle = resolveDisplayTitle(context, sourceUri)
            ImportedPdfInfo(
                title = displayTitle,
                filePath = destFile.absolutePath,
                pageCount = pageCount,
            )
        } catch (se: SecurityException) {
            destFile.delete()
            throw IllegalArgumentException("PDF terkunci password atau tidak diizinkan dibaca", se)
        } catch (e: Exception) {
            destFile.delete()
            if (e is IllegalArgumentException) throw e
            throw IllegalArgumentException("File PDF rusak atau tidak didukung", e)
        }
    }

    fun duplicatePdfFile(context: Context, sourcePath: String): String? {
        val src = File(sourcePath)
        if (!src.exists()) return null
        val pdfDir = File(context.filesDir, "pdfs").apply { mkdirs() }
        val dest = File(pdfDir, "pdf_${UUID.randomUUID()}.pdf")
        return runCatching {
            src.copyTo(dest, overwrite = true)
            dest.absolutePath
        }.getOrNull()
    }

    /**
     * Renders [pageIndex] of [pdfFilePath] onto a white [targetWidth] x [targetHeight] bitmap,
     * preserving the original PDF aspect ratio centered inside the sheet.
     */
    fun renderPageBitmap(
        pdfFilePath: String,
        pageIndex: Int,
        targetWidth: Int,
        targetHeight: Int,
        renderMode: Int = PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY,
    ): Bitmap? {
        val file = File(pdfFilePath)
        if (!file.exists()) return null

        return synchronized(renderLock) {
            runCatching {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        if (pageIndex !in 0 until renderer.pageCount) return@runCatching null
                        renderer.openPage(pageIndex).use { page ->
                            val bitmap = createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                            bitmap.eraseColor(Color.WHITE)

                            val srcW = page.width.coerceAtLeast(1).toFloat()
                            val srcH = page.height.coerceAtLeast(1).toFloat()
                            val scale = minOf(targetWidth / srcW, targetHeight / srcH)
                            val dx = (targetWidth - srcW * scale) * 0.5f
                            val dy = (targetHeight - srcH * scale) * 0.5f

                            val matrix = Matrix().apply {
                                setScale(scale, scale)
                                postTranslate(dx, dy)
                            }
                            page.render(bitmap, null, matrix, renderMode)
                            bitmap
                        }
                    }
                }
            }.getOrNull()
        }
    }

    /**
     * Renders only a cropped canonical sub-region [pageRectCanonical] of a PDF page
     * into a crisp [tileWidth] x [tileHeight] bitmap for razor-sharp text at high zoom (up to 10x)
     * without allocating massive full-page bitmaps.
     */
    fun renderPageRegionBitmap(
        pdfFilePath: String,
        pageIndex: Int,
        pageRectCanonical: RectF,
        tileWidth: Int,
        tileHeight: Int,
    ): Bitmap? {
        val file = File(pdfFilePath)
        if (!file.exists()) return null
        if (tileWidth < 16 || tileHeight < 16) return null
        val regionW = pageRectCanonical.width()
        val regionH = pageRectCanonical.height()
        if (regionW <= 1f || regionH <= 1f) return null

        return synchronized(renderLock) {
            runCatching {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        if (pageIndex !in 0 until renderer.pageCount) return@runCatching null
                        renderer.openPage(pageIndex).use { page ->
                            val bitmap = createBitmap(tileWidth, tileHeight, Bitmap.Config.ARGB_8888)
                            bitmap.eraseColor(Color.WHITE)

                            val srcW = page.width.coerceAtLeast(1).toFloat()
                            val srcH = page.height.coerceAtLeast(1).toFloat()
                            val baseScale = minOf(
                                PageMetrics.PAGE_WIDTH / srcW,
                                PageMetrics.PAGE_HEIGHT / srcH,
                            )
                            val dxCanonical = (PageMetrics.PAGE_WIDTH - srcW * baseScale) * 0.5f
                            val dyCanonical = (PageMetrics.PAGE_HEIGHT - srcH * baseScale) * 0.5f

                            val tileScaleX = tileWidth / regionW
                            val tileScaleY = tileHeight / regionH

                            val matrix = Matrix().apply {
                                setScale(baseScale, baseScale)
                                postTranslate(
                                    dxCanonical - pageRectCanonical.left,
                                    dyCanonical - pageRectCanonical.top,
                                )
                                postScale(tileScaleX, tileScaleY)
                            }
                            page.render(
                                bitmap,
                                null,
                                matrix,
                                PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY,
                            )
                            bitmap
                        }
                    }
                }
            }.getOrNull()
        }
    }

    /**
     * Draws a PDF page directly onto an offscreen [Canvas] scaled to [targetWidth] x [targetHeight].
     */
    fun drawPdfPageToCanvas(
        canvas: Canvas,
        pdfFilePath: String,
        pageIndex: Int,
        targetWidth: Int,
        targetHeight: Int,
        forPrint: Boolean = false,
    ): Boolean {
        val mode = if (forPrint) {
            PdfRenderer.Page.RENDER_MODE_FOR_PRINT
        } else {
            PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
        }
        val bmp = renderPageBitmap(pdfFilePath, pageIndex, targetWidth, targetHeight, mode)
            ?: return false
        canvas.drawBitmap(bmp, 0f, 0f, null)
        bmp.recycle()
        return true
    }

    private fun resolveDisplayTitle(context: Context, uri: Uri): String {
        val rawName = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        }.getOrNull()

        val cleaned = rawName
            ?.removeSuffix(".pdf")
            ?.removeSuffix(".PDF")
            ?.trim()
            .orEmpty()
        return cleaned.ifBlank { "PDF Oretan" }
    }
}

/**
 * Memory-bounded LRU cache for rendered PDF page bitmaps during interactive canvas editing.
 * Renders crisp 1240x1753 bitmaps (~8.6 MB each) with up to ~36 MB budget (~4 pages live).
 */
class PdfPageBitmapCache {
    companion object {
        const val RENDER_WIDTH = 1240
        val RENDER_HEIGHT = (RENDER_WIDTH * (PageMetrics.PAGE_HEIGHT / PageMetrics.PAGE_WIDTH)).toInt()
        private const val MAX_CACHE_KB = 36 * 1024
    }

    private val cache = object : LruCache<String, Bitmap>(MAX_CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    private val inFlight = Collections.synchronizedSet(mutableSetOf<String>())

    private fun key(pdfFilePath: String, pageIndex: Int): String = "$pdfFilePath#$pageIndex"

    fun get(pdfFilePath: String, pageIndex: Int): Bitmap? {
        val bmp = cache.get(key(pdfFilePath, pageIndex))
        return if (bmp != null && !bmp.isRecycled) bmp else null
    }

    fun requestRender(
        pdfFilePath: String,
        pageIndex: Int,
        scope: CoroutineScope,
        onRendered: () -> Unit,
    ) {
        val k = key(pdfFilePath, pageIndex)
        if (get(pdfFilePath, pageIndex) != null) return
        if (!inFlight.add(k)) return

        scope.launch(Dispatchers.IO) {
            try {
                val rendered = PdfPageManager.renderPageBitmap(
                    pdfFilePath = pdfFilePath,
                    pageIndex = pageIndex,
                    targetWidth = RENDER_WIDTH,
                    targetHeight = RENDER_HEIGHT,
                )
                if (rendered != null) {
                    cache.put(k, rendered)
                    withContext(Dispatchers.Main) {
                        onRendered()
                    }
                }
            } finally {
                inFlight.remove(k)
            }
        }
    }

    fun clear() {
        cache.evictAll()
        inFlight.clear()
    }
}
