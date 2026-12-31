package com.oretan.app.ink

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.graphics.withTranslation
import com.oretan.app.data.NoteTextItem
import kotlin.math.ceil
import kotlin.math.max

/**
 * Renders [NoteTextItem] entries in canonical A4 page coordinates ([0..PAGE_WIDTH] x [0..PAGE_HEIGHT])
 * using Android's vector [StaticLayout], ensuring crisp typography at any zoom level (up to 10x)
 * as well as identical rendering in thumbnails, PNG exports, and PDF exports.
 */
object PageTextRenderer {

    private val selectionBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 60, 64, 67)
        style = Paint.Style.STROKE
        strokeWidth = 2.4f
        pathEffect = DashPathEffect(floatArrayOf(10f, 7f), 0f)
    }

    private val selectionFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(26, 60, 64, 67)
        style = Paint.Style.FILL
    }

    private fun buildTextPaint(item: NoteTextItem): TextPaint = TextPaint(
        Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG,
    ).apply {
        color = item.colorArgb
        textSize = item.fontSize.coerceIn(10f, 120f)
        typeface = if (item.isBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    private fun buildLayout(item: NoteTextItem): StaticLayout {
        val paint = buildTextPaint(item)
        val availableWidth = (PageMetrics.PAGE_WIDTH - item.x - 24f)
            .coerceIn(120f, item.maxWidth.coerceIn(120f, PageMetrics.PAGE_WIDTH - 48f))
        val widthInt = ceil(availableWidth).toInt().coerceAtLeast(120)
        return StaticLayout.Builder
            .obtain(item.text, 0, item.text.length, paint, widthInt)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.15f)
            .setIncludePad(false)
            .build()
    }

    fun measureTextBounds(item: NoteTextItem, padding: Float = 0f): RectF {
        val layout = buildLayout(item)
        var maxLineWidth = 0f
        for (i in 0 until layout.lineCount) {
            maxLineWidth = max(maxLineWidth, layout.getLineWidth(i))
        }
        val boxW = maxLineWidth.coerceAtLeast(44f)
        val boxH = layout.height.toFloat().coerceAtLeast(item.fontSize)
        return RectF(
            item.x - padding,
            item.y - padding,
            item.x + boxW + padding,
            item.y + boxH + padding,
        )
    }

    fun drawTextItem(
        canvas: Canvas,
        item: NoteTextItem,
        showSelectionFrame: Boolean = false,
    ) {
        if (item.text.isBlank()) return
        val layout = buildLayout(item)

        if (showSelectionFrame) {
            val bounds = measureTextBounds(item, padding = 10f)
            canvas.drawRoundRect(bounds, 10f, 10f, selectionFillPaint)
            canvas.drawRoundRect(bounds, 10f, 10f, selectionBorderPaint)
        }

        canvas.withTranslation(item.x, item.y) {
            layout.draw(this)
        }
    }

    /**
     * Finds the topmost [NoteTextItem] under canonical page point ([pageX], [pageY]),
     * using generous touch padding for comfortable finger interaction on phone screens.
     */
    fun hitTest(
        items: List<NoteTextItem>,
        pageX: Float,
        pageY: Float,
        touchPadding: Float = 26f,
    ): NoteTextItem? {
        for (i in items.indices.reversed()) {
            val item = items[i]
            val bounds = measureTextBounds(item, padding = touchPadding)
            if (bounds.contains(pageX, pageY)) {
                return item
            }
        }
        return null
    }
}
