package com.oretan.app.ink

import android.graphics.Matrix as AndroidMatrix
import androidx.compose.ui.graphics.Matrix as ComposeMatrix
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput

/**
 * Canonical multi-page A4 coordinate system.
 *
 * Every page occupies [0, PAGE_WIDTH] x [0, PAGE_HEIGHT] in page-local coordinates.
 * In vertical world space, page `i` sits at `y = i * PAGE_STRIDE`.
 */
object PageMetrics {
    const val PAGE_WIDTH = 1000f
    const val PAGE_HEIGHT = 1414f // Exact A4 ratio (1 : sqrt(2))
    const val PAGE_GAP = 36f
    const val PAGE_STRIDE = PAGE_HEIGHT + PAGE_GAP
    const val SIDE_MARGIN_WORLD = 24f
    const val TOP_MARGIN_WORLD = 20f
    const val BOTTOM_FOOTER_WORLD = 220f

    const val MIN_ZOOM = 1.0f
    const val MAX_ZOOM = 10.0f

    fun pageTopWorld(pageIndex: Int): Float = pageIndex * PAGE_STRIDE

    fun totalContentHeightWorld(pageCount: Int): Float {
        if (pageCount <= 0) return PAGE_HEIGHT
        return pageCount * PAGE_HEIGHT + (pageCount - 1) * PAGE_GAP + BOTTOM_FOOTER_WORLD
    }

    fun pageIndexForWorldY(worldY: Float, pageCount: Int): Int {
        if (pageCount <= 1) return 0
        val raw = ((worldY + PAGE_GAP * 0.5f) / PAGE_STRIDE).toInt()
        return raw.coerceIn(0, pageCount - 1)
    }
}

/**
 * Immutable viewport camera state mapping canonical world units <-> screen pixels.
 */
data class CanvasViewport(
    val viewportWidthPx: Float = 1080f,
    val viewportHeightPx: Float = 1920f,
    val zoom: Float = 1f,
    val panXPx: Float = 0f,
    val scrollYPx: Float = 0f,
) {
    val baseScale: Float
        get() = if (viewportWidthPx > 0f) {
            viewportWidthPx / (PageMetrics.PAGE_WIDTH + PageMetrics.SIDE_MARGIN_WORLD * 2f)
        } else {
            1f
        }

    val effectiveScale: Float
        get() = baseScale * zoom

    val offsetXPx: Float
        get() = (viewportWidthPx - PageMetrics.PAGE_WIDTH * effectiveScale) * 0.5f + panXPx

    val offsetYPx: Float
        get() = PageMetrics.TOP_MARGIN_WORLD * baseScale - scrollYPx

    fun maxPanXPx(): Float {
        val scaledPageWidth = PageMetrics.PAGE_WIDTH * effectiveScale +
            PageMetrics.SIDE_MARGIN_WORLD * 2f * baseScale
        return ((scaledPageWidth - viewportWidthPx) * 0.5f).coerceAtLeast(0f)
    }

    fun maxScrollYPx(pageCount: Int): Float {
        val totalHeightPx = PageMetrics.totalContentHeightWorld(pageCount) * effectiveScale +
            PageMetrics.TOP_MARGIN_WORLD * baseScale
        return (totalHeightPx - viewportHeightPx).coerceAtLeast(0f)
    }

    fun clamped(pageCount: Int): CanvasViewport {
        val clampedZoom = zoom.coerceIn(PageMetrics.MIN_ZOOM, PageMetrics.MAX_ZOOM)
        val temp = copy(zoom = clampedZoom)
        val maxPan = temp.maxPanXPx()
        val maxScroll = temp.maxScrollYPx(pageCount)
        return temp.copy(
            panXPx = panXPx.coerceIn(-maxPan, maxPan),
            scrollYPx = scrollYPx.coerceIn(0f, maxScroll),
        )
    }

    fun currentVisiblePageIndex(pageCount: Int): Int {
        if (pageCount <= 1) return 0
        val centerScreenY = viewportHeightPx * 0.38f
        val worldY = (centerScreenY - offsetYPx) / effectiveScale
        return PageMetrics.pageIndexForWorldY(worldY, pageCount)
    }

    fun screenToWorldX(screenX: Float): Float = (screenX - offsetXPx) / effectiveScale
    fun screenToWorldY(screenY: Float): Float = (screenY - offsetYPx) / effectiveScale

    fun worldToScreenX(worldX: Float): Float = worldX * effectiveScale + offsetXPx
    fun worldToScreenY(worldY: Float): Float = worldY * effectiveScale + offsetYPx

    /**
     * Compose 4x4 matrix converting pointer screen pixels -> canonical world coordinates.
     * Passed to `InProgressStrokes(pointerEventToWorldTransform = ...)`.
     */
    fun buildPointerEventToWorldMatrix(): ComposeMatrix {
        val invScale = 1f / effectiveScale
        return ComposeMatrix().apply {
            scale(x = invScale, y = invScale, z = 1f)
            translate(x = -offsetXPx, y = -offsetYPx)
        }
    }

    /**
     * Android 3x3 matrix converting page-local coordinates of `pageIndex` -> screen pixels.
     * Passed to `CanvasStrokeRenderer.draw(canvas, stroke, matrix)`.
     */
    fun buildPageToScreenMatrix(pageIndex: Int, out: AndroidMatrix = AndroidMatrix()): AndroidMatrix {
        out.reset()
        out.postTranslate(0f, PageMetrics.pageTopWorld(pageIndex))
        out.postScale(effectiveScale, effectiveScale)
        out.postTranslate(offsetXPx, offsetYPx)
        return out
    }
}

/**
 * Translates a finished world-space [Stroke] into page-local coordinates for its target page.
 * Returns Pair(pageIndex, localizedStroke).
 */
fun localizeWorldStrokeToPage(stroke: Stroke, pageCount: Int): Pair<Int, Stroke> {
    val bounds = stroke.shape.computeBoundingBox()
    val centerY = if (bounds != null) {
        (bounds.yMin + bounds.yMax) * 0.5f
    } else if (stroke.inputs.size > 0) {
        val first = StrokeInput()
        stroke.inputs.populate(0, first)
        first.y
    } else {
        0f
    }

    val pageIndex = PageMetrics.pageIndexForWorldY(centerY, pageCount)
    val pageTop = PageMetrics.pageTopWorld(pageIndex)
    if (pageTop == 0f) {
        return pageIndex to stroke
    }

    val shiftedInputs = MutableStrokeInputBatch()
    val reusable = StrokeInput()
    for (i in 0 until stroke.inputs.size) {
        stroke.inputs.populate(i, reusable)
        shiftedInputs.add(
            type = reusable.toolType,
            x = reusable.x,
            y = reusable.y - pageTop,
            elapsedTimeMillis = reusable.elapsedTimeMillis,
            strokeUnitLengthCm = reusable.strokeUnitLengthCm,
            pressure = reusable.pressure,
            tiltRadians = reusable.tiltRadians,
            orientationRadians = reusable.orientationRadians,
        )
    }

    return pageIndex to Stroke(brush = stroke.brush, inputs = shiftedInputs)
}
