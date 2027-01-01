package com.oretan.app.ink

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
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
 * - Stages the chosen Uri once into a temporary file (immune to one-shot gallery providers).
 * - Uses native ImageDecoder on Android 9+ (EXIF-aware, supports HEIC/WebP/PNG/JPG) with
 *   BitmapFactory fallback on Android 8, safely capped to 1280px longest side.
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
        val tempFile = File(context.cacheDir, "tmp_img_${UUID.randomUUID()}")
        try {
            // 1. Copy stream once into local temp file so single-use gallery/cloud providers always succeed
            val inputStream = context.contentResolver.openInputStream(sourceUri)
                ?: context.contentResolver.openAssetFileDescriptor(sourceUri, "r")?.createInputStream()
                ?: throw IllegalArgumentException("Gambar tidak dapat dibuka")

            inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output)
                }
            }
            if (!tempFile.exists() || tempFile.length() == 0L) {
                throw IllegalArgumentException("File gambar kosong atau tidak terbaca")
            }

            // 2. Decode safely with EXIF orientation & max 1280px cap
            val finalBitmap = decodeScaledBitmapFromFile(tempFile)
                ?: throw IllegalArgumentException("Format gambar tidak didukung")

            val imageDir = File(context.filesDir, "images").apply { mkdirs() }
            val hasTransparency = hasMeaningfulTransparency(finalBitmap)
            val ext = if (hasTransparency) "png" else "webp"
            val destFile = File(imageDir, "img_${UUID.randomUUID()}.$ext")
            try {
                FileOutputStream(destFile).use { out ->
                    if (hasTransparency) {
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
        } finally {
            tempFile.delete()
        }
    }

    private fun decodeScaledBitmapFromFile(file: File): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val source = ImageDecoder.createSource(file)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width
                    val h = info.size.height
                    val longest = max(w, h)
                    if (longest > MAX_IMAGE_DIM && w > 0 && h > 0) {
                        val scale = MAX_IMAGE_DIM.toFloat() / longest
                        decoder.setTargetSize(
                            (w * scale).roundToInt().coerceAtLeast(1),
                            (h * scale).roundToInt().coerceAtLeast(1),
                        )
                    }
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }

        // Fallback for Android 8.x (API 26-27) or if ImageDecoder declines a file
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        val rotationDegrees = runCatching {
            when (
                ExifInterface(file.absolutePath).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            ) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)

        var sampleSize = 1
        while (max(rawW / sampleSize, rawH / sampleSize) > MAX_IMAGE_DIM * 2) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null

        val oriented = if (rotationDegrees != 0f) {
            val mat = Matrix().apply { postRotate(rotationDegrees) }
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, mat, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }

        val longest = max(oriented.width, oriented.height)
        return if (longest > MAX_IMAGE_DIM) {
            val scale = MAX_IMAGE_DIM.toFloat() / longest
            val dstW = (oriented.width * scale).roundToInt().coerceAtLeast(1)
            val dstH = (oriented.height * scale).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(oriented, dstW, dstH, true).also {
                if (it !== oriented) oriented.recycle()
            }
        } else {
            oriented
        }
    }

    /**
     * Quickly samples a sparse grid (<= 64 pixels) to distinguish truly transparent images
     * from opaque PNG screenshots so screenshots always benefit from compact WebP + RGB_565 RAM savings.
     */
    private fun hasMeaningfulTransparency(bitmap: Bitmap): Boolean {
        if (!bitmap.hasAlpha() || bitmap.width <= 0 || bitmap.height <= 0) return false
        val stepX = (bitmap.width / 8).coerceAtLeast(1)
        val stepY = (bitmap.height / 8).coerceAtLeast(1)
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                if (Color.alpha(bitmap.getPixel(x, y)) < 250) return true
                x += stepX
            }
            y += stepY
        }
        // Also check bottom-right corner
        return Color.alpha(bitmap.getPixel(bitmap.width - 1, bitmap.height - 1)) < 250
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

    private fun fillCropSrcRect(bitmap: Bitmap, item: NoteImageItem, outRect: Rect) {
        val bw = bitmap.width.coerceAtLeast(1)
        val bh = bitmap.height.coerceAtLeast(1)
        val l = (item.cropLeft.coerceIn(0f, 0.94f) * bw).roundToInt().coerceIn(0, bw - 1)
        val t = (item.cropTop.coerceIn(0f, 0.94f) * bh).roundToInt().coerceIn(0, bh - 1)
        val r = (item.cropRight.coerceIn(0.06f, 1f) * bw).roundToInt().coerceIn(l + 1, bw)
        val b = (item.cropBottom.coerceIn(0.06f, 1f) * bh).roundToInt().coerceIn(t + 1, bh)
        outRect.set(l, t, r, b)
    }

    fun drawImageItem(
        canvas: Canvas,
        item: NoteImageItem,
        bitmap: Bitmap?,
        srcRect: Rect,
        dstRect: RectF,
    ) {
        dstRect.set(item.x, item.y, item.x + item.width, item.y + item.height)
        if (bitmap != null && !bitmap.isRecycled) {
            fillCropSrcRect(bitmap, item, srcRect)
            canvas.drawBitmap(bitmap, srcRect, dstRect, bitmapPaint)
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
            val src = Rect()
            fillCropSrcRect(bmp, item, src)
            val dst = RectF(item.x, item.y, item.x + item.width, item.y + item.height)
            canvas.drawBitmap(bmp, src, dst, bitmapPaint)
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
