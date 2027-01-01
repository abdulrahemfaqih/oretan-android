package com.oretan.app.ink

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.LruCache
import com.oretan.app.data.NoteImageItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Collections
import java.util.UUID
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

data class ImportedImageInfo(
    val filePath: String,
    val pixelWidth: Int,
    val pixelHeight: Int,
)

/**
 * Lightweight image importer & renderer for question screenshots on blank/PDF pages:
 * - EXIF-normalized and safely capped to 1280px longest side (crisp on phones, low RAM).
 * - Saves opaque screenshots as compact WebP (6–10x smaller than PNG) and preserves PNG for alpha.
 * - Uses zero-allocation reusable RectF in draw calls for smooth 60/120fps scrolling.
 */
object PageImageManager {
    private const val MAX_IMAGE_DIM = 1280

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private val selectionBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(230, 43, 44, 47)
        style = Paint.Style.STROKE
        strokeWidth = 3.0f
        pathEffect = DashPathEffect(floatArrayOf(14f, 9f), 0f)
    }

    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 43, 44, 47)
        style = Paint.Style.STROKE
        strokeWidth = 3.0f
    }

    private val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(255, 238, 240, 244)
        style = Paint.Style.FILL
    }

    suspend fun importImageToInternalStorage(
        context: Context,
        sourceUri: Uri,
    ): ImportedImageInfo = withContext(Dispatchers.IO) {
        // 1. Read image bounds without loading full bitmap into RAM
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(sourceUri)?.use { input ->
            BitmapFactory.decodeStream(input, null, boundsOpts)
        } ?: throw IllegalArgumentException("Gambar tidak dapat dibuka")

        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) {
            throw IllegalArgumentException("Format gambar tidak didukung")
        }

        // 2. Read EXIF orientation (handles portrait camera photos cleanly)
        val rotationDegrees = runCatching {
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                when (
                    ExifInterface(input).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL,
                    )
                ) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }.getOrDefault(0f)

        // 3. Compute safe inSampleSize so decoding never spikes RAM on 12MP+ photos
        var sampleSize = 1
        while (max(rawW / sampleSize, rawH / sampleSize) > MAX_IMAGE_DIM * 2) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(sourceUri)?.use { input ->
            BitmapFactory.decodeStream(input, null, decodeOpts)
        } ?: throw IllegalArgumentException("Gagal membaca gambar")

        // 4. Apply EXIF rotation and cap longest side at MAX_IMAGE_DIM
        val oriented = if (rotationDegrees != 0f) {
            val mat = Matrix().apply { postRotate(rotationDegrees) }
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, mat, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }

        val longest = max(oriented.width, oriented.height)
        val finalBitmap = if (longest > MAX_IMAGE_DIM) {
            val scale = MAX_IMAGE_DIM.toFloat() / longest
            val dstW = (oriented.width * scale).roundToInt().coerceAtLeast(1)
            val dstH = (oriented.height * scale).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(oriented, dstW, dstH, true).also {
                if (it !== oriented) oriented.recycle()
            }
        } else {
            oriented
        }

        val imageDir = File(context.filesDir, "images").apply { mkdirs() }
        val keepAlpha = finalBitmap.hasAlpha()
        val ext = if (keepAlpha) "png" else "webp"
        val destFile = File(imageDir, "img_${UUID.randomUUID()}.$ext")
        try {
            FileOutputStream(destFile).use { out ->
                if (keepAlpha) {
                    finalBitmap.compress(Bitmap.CompressFormat.PNG, 90, out)
                } else {
                    @Suppress("DEPRECATION")
                    val webpFormat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        Bitmap.CompressFormat.WEBP_LOSSY
                    } else {
                        Bitmap.CompressFormat.WEBP
                    }
                    finalBitmap.compress(webpFormat, 86, out)
                }
            }
            ImportedImageInfo(
                filePath = destFile.absolutePath,
                pixelWidth = finalBitmap.width,
                pixelHeight = finalBitmap.height,
            )
        } catch (e: Exception) {
            destFile.delete()
            throw IllegalArgumentException("Gagal menyimpan gambar", e)
        } finally {
            finalBitmap.recycle()
        }
    }

    fun duplicateImageFile(context: Context, sourcePath: String): String? {
        val src = File(sourcePath)
        if (!src.exists()) return null
        val imageDir = File(context.filesDir, "images").apply { mkdirs() }
        val ext = src.extension.ifBlank { "webp" }
        val dest = File(imageDir, "img_${UUID.randomUUID()}.$ext")
        return runCatching {
            src.copyTo(dest, overwrite = true)
            dest.absolutePath
        }.getOrNull()
    }

    fun drawImageItem(
        canvas: Canvas,
        item: NoteImageItem,
        bitmap: Bitmap?,
        dstRect: RectF,
    ) {
        dstRect.set(item.x, item.y, item.x + item.width, item.y + item.height)
        if (bitmap != null && !bitmap.isRecycled) {
            canvas.drawBitmap(bitmap, null, dstRect, bitmapPaint)
        } else {
            canvas.drawRoundRect(dstRect, 8f, 8f, placeholderPaint)
        }
    }

    /**
     * Draws dashed selection frame & bottom-right circular resize handle ON TOP of ink strokes
     * so handles remain clearly visible and easy to grab at any zoom level.
     */
    fun drawSelectionOverlay(
        canvas: Canvas,
        item: NoteImageItem,
        dstRect: RectF,
        zoom: Float,
    ) {
        dstRect.set(item.x, item.y, item.x + item.width, item.y + item.height)
        val strokeScale = (1f / zoom.coerceAtLeast(1f)).coerceIn(0.25f, 1.0f)
        selectionBorderPaint.strokeWidth = 3.2f * strokeScale
        handleStrokePaint.strokeWidth = 3.2f * strokeScale
        val handleRadius = (22f / zoom.coerceAtLeast(1f)).coerceIn(7f, 24f)

        canvas.drawRect(dstRect, selectionBorderPaint)
        canvas.drawCircle(dstRect.right, dstRect.bottom, handleRadius, handleFillPaint)
        canvas.drawCircle(dstRect.right, dstRect.bottom, handleRadius, handleStrokePaint)
    }

    /**
     * Draws an image directly from disk onto an offscreen export [Canvas] (thumbnails/PNG/PDF).
     */
    fun drawImageForExport(canvas: Canvas, item: NoteImageItem) {
        val file = File(item.filePath)
        if (!file.exists()) return
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = if (file.extension.equals("png", ignoreCase = true)) {
                Bitmap.Config.ARGB_8888
            } else {
                Bitmap.Config.RGB_565
            }
        }
        val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return
        try {
            val dst = RectF(item.x, item.y, item.x + item.width, item.y + item.height)
            canvas.drawBitmap(bmp, null, dst, bitmapPaint)
        } finally {
            bmp.recycle()
        }
    }

    fun isOnResizeHandle(
        item: NoteImageItem,
        pageX: Float,
        pageY: Float,
        hitRadius: Float,
    ): Boolean {
        val cx = item.x + item.width
        val cy = item.y + item.height
        return hypot(pageX - cx, pageY - cy) <= hitRadius
    }

    fun hitTest(
        items: List<NoteImageItem>,
        pageX: Float,
        pageY: Float,
        touchPadding: Float = 12f,
    ): NoteImageItem? {
        for (i in items.indices.reversed()) {
            val item = items[i]
            if (
                pageX >= item.x - touchPadding &&
                pageX <= item.x + item.width + touchPadding &&
                pageY >= item.y - touchPadding &&
                pageY <= item.y + item.height + touchPadding
            ) {
                return item
            }
        }
        return null
    }
}

/**
 * Lightweight memory-bounded LRU cache (~16 MB) for imported screenshots on the live canvas.
 * Decodes opaque `.webp` screenshots as RGB_565 (50% less RAM) while preserving ARGB_8888 for `.png`.
 */
class PageImageBitmapCache {
    companion object {
        private const val MAX_CACHE_KB = 16 * 1024
    }

    private val cache = object : LruCache<String, Bitmap>(MAX_CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    private val inFlight = Collections.synchronizedSet(mutableSetOf<String>())

    fun get(filePath: String): Bitmap? {
        val bmp = cache.get(filePath)
        return if (bmp != null && !bmp.isRecycled) bmp else null
    }

    fun requestLoad(
        filePath: String,
        scope: CoroutineScope,
        onLoaded: () -> Unit,
    ) {
        if (get(filePath) != null) return
        if (!inFlight.add(filePath)) return

        scope.launch(Dispatchers.IO) {
            try {
                val file = File(filePath)
                if (file.exists()) {
                    val opts = BitmapFactory.Options().apply {
                        inPreferredConfig = if (file.extension.equals("png", ignoreCase = true)) {
                            Bitmap.Config.ARGB_8888
                        } else {
                            Bitmap.Config.RGB_565
                        }
                    }
                    val bmp = BitmapFactory.decodeFile(file.absolutePath, opts)
                    if (bmp != null) {
                        cache.put(filePath, bmp)
                        withContext(Dispatchers.Main) {
                            onLoaded()
                        }
                    }
                }
            } finally {
                inFlight.remove(filePath)
            }
        }
    }

    fun clear() {
        cache.evictAll()
        inFlight.clear()
    }
}
