package com.oretan.app.ink

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.oretan.app.data.PaperStyle

/**
 * Draws the white paper background and optional subtle math-friendly guides (Ruled / Grid)
 * in canonical page coordinates [0, PAGE_WIDTH] x [0, PAGE_HEIGHT].
 *
 * Shared across live editor canvas, Home thumbnails, PNG export, and PDF export.
 */
object PaperBackgroundDrawer {

    private val paperFillPaint = Paint().apply {
        color = Color.WHITE
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    private val guideLinePaint = Paint().apply {
        color = Color.argb(255, 224, 227, 232) // Subtle cool gray (#E0E3E8)
        style = Paint.Style.STROKE
        strokeWidth = 1.4f
        isAntiAlias = true
    }

    private val marginLinePaint = Paint().apply {
        color = Color.argb(255, 235, 212, 212) // Very subtle soft vertical margin
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        isAntiAlias = true
    }

    private const val RULED_STEP = 56f
    private const val RULED_TOP_PADDING = 96f
    private const val GRID_STEP = 40f

    fun drawPageBackground(canvas: Canvas, style: PaperStyle) {
        canvas.drawRect(0f, 0f, PageMetrics.PAGE_WIDTH, PageMetrics.PAGE_HEIGHT, paperFillPaint)

        when (style) {
            PaperStyle.BLANK -> Unit
            PaperStyle.RULED -> {
                var y = RULED_TOP_PADDING
                while (y < PageMetrics.PAGE_HEIGHT - 32f) {
                    canvas.drawLine(36f, y, PageMetrics.PAGE_WIDTH - 36f, y, guideLinePaint)
                    y += RULED_STEP
                }
                canvas.drawLine(112f, 0f, 112f, PageMetrics.PAGE_HEIGHT, marginLinePaint)
            }
            PaperStyle.GRID -> {
                var x = GRID_STEP
                while (x < PageMetrics.PAGE_WIDTH) {
                    canvas.drawLine(x, 0f, x, PageMetrics.PAGE_HEIGHT, guideLinePaint)
                    x += GRID_STEP
                }
                var y = GRID_STEP
                while (y < PageMetrics.PAGE_HEIGHT) {
                    canvas.drawLine(0f, y, PageMetrics.PAGE_WIDTH, y, guideLinePaint)
                    y += GRID_STEP
                }
            }
        }
    }
}
