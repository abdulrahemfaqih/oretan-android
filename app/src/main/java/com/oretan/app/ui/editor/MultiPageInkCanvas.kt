package com.oretan.app.ui.editor

import android.graphics.Matrix as AndroidMatrix
import android.graphics.RectF
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.Stroke as ComposeStroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.util.fastForEach
import androidx.core.graphics.withMatrix
import androidx.core.graphics.withSave
import androidx.ink.authoring.compose.InProgressStrokes
import androidx.ink.brush.Brush
import androidx.ink.brush.StockBrushes
import androidx.ink.brush.TextureBitmapStore
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import com.oretan.app.data.NotePage
import com.oretan.app.data.PaperStyle
import com.oretan.app.ink.CanvasViewport
import com.oretan.app.ink.PageMetrics
import com.oretan.app.ink.PaperBackgroundDrawer
import com.oretan.app.ink.PdfPageBitmapCache
import com.oretan.app.ink.localizeWorldStrokeToPage
import com.oretan.app.ink.pointerInputWithSiblingFallthrough

/**
 * Multi-page smooth ink canvas powered by Jetpack Ink 1.0.0:
 * - Low-latency hardware wet ink (`InProgressStrokes`) with zero wet-to-dry flicker handoff.
 * - High-precision dry ink (`CanvasStrokeRenderer`) with `BlendMode.Multiply` for highlighters.
 * - Coexisting 2-finger pinch-to-zoom & pan via `pointerInputWithSiblingFallthrough`.
 * - Accurate geometry-based stroke erasing with visual radius indicator.
 */
@Composable
fun MultiPageInkCanvas(
    pages: List<NotePage>,
    viewport: CanvasViewport,
    onViewportChange: (CanvasViewport) -> Unit,
    currentBrush: Brush,
    onGetNextBrush: () -> Brush,
    isEraserMode: Boolean,
    eraserRadiusWorld: Float,
    isInkHidden: Boolean,
    onStrokesAdded: (List<Pair<Int, Stroke>>) -> Unit,
    onEraseStart: (Float, Float) -> Unit,
    onEraseMove: (Float, Float) -> Unit,
    onEraseEnd: () -> Unit,
    onCanvasInteraction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val textureStore = remember { TextureBitmapStore { null } }
    val strokeRenderer = remember(textureStore) { CanvasStrokeRenderer.create(textureStore) }
    val pdfCache = remember { PdfPageBitmapCache() }
    val pdfRenderScope = rememberCoroutineScope()
    var pdfRenderVersion by remember { mutableIntStateOf(0) }

    DisposableEffect(Unit) {
        onDispose { pdfCache.clear() }
    }

    val multiplyPaint = remember { Paint().apply { blendMode = BlendMode.Multiply } }
    val pageMatrix = remember { AndroidMatrix() }
    val pdfDestRect = remember { RectF() }
    val pdfBitmapPaint = remember {
        android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG)
    }
    val pageShadowPaint = remember {
        android.graphics.Paint().apply {
            color = android.graphics.Color.argb(90, 0, 0, 0)
            style = android.graphics.Paint.Style.FILL
            isAntiAlias = true
        }
    }

    // Same-frame synchronous handoff buffer preventing 1-frame wet-to-dry flicker
    var pendingStrokes by remember { mutableStateOf<List<Pair<Int, Stroke>>>(emptyList()) }

    SideEffect {
        if (pendingStrokes.isNotEmpty()) {
            val allCommittedStrokes = pages.flatMap { it.strokes }
            pendingStrokes = if (allCommittedStrokes.isEmpty()) {
                emptyList()
            } else {
                pendingStrokes.filter { (_, pending) ->
                    allCommittedStrokes.none { it === pending }
                }
            }
        }
    }

    // Track multi-touch window to discard stray 1-2 point taps when starting a 2-finger pinch
    var lastMultiTouchTimeMs by remember { mutableLongStateOf(0L) }
    var isMultiTouchActive by remember { mutableStateOf(false) }

    // Visual eraser indicator position (screen px)
    var eraserCursorPos by remember { mutableStateOf<Offset?>(null) }

    val latestPages by rememberUpdatedState(pages)
    val latestViewport by rememberUpdatedState(viewport)
    val latestOnViewportChange by rememberUpdatedState(onViewportChange)
    val latestOnStrokesAdded by rememberUpdatedState(onStrokesAdded)
    val latestOnEraseStart by rememberUpdatedState(onEraseStart)
    val latestOnEraseMove by rememberUpdatedState(onEraseMove)
    val latestOnEraseEnd by rememberUpdatedState(onEraseEnd)
    val latestOnInteraction by rememberUpdatedState(onCanvasInteraction)

    val pointerToWorldMatrix = remember(
        viewport.viewportWidthPx,
        viewport.viewportHeightPx,
        viewport.zoom,
        viewport.panXPx,
        viewport.scrollYPx,
    ) {
        viewport.buildPointerEventToWorldMatrix()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { size ->
                if (size.width > 0 && size.height > 0) {
                    val updated = latestViewport.copy(
                        viewportWidthPx = size.width.toFloat(),
                        viewportHeightPx = size.height.toFloat(),
                    ).clamped(latestPages.size)
                    if (updated != latestViewport) {
                        latestOnViewportChange(updated)
                    }
                }
            },
    ) {
        // Layer 1: Multi-page white paper / PDF sheets + Dry ink strokes
        Canvas(modifier = Modifier.fillMaxSize()) {
            // Observe async PDF render completions
            @Suppress("UNUSED_VARIABLE")
            val currentPdfVersion = pdfRenderVersion

            val nativeCanvas = drawContext.canvas.nativeCanvas
            val canvasBounds = drawContext.size.toRect()
            val vp = viewport

            pages.forEachIndexed { pageIndex, page ->
                val topScreenY = vp.worldToScreenY(PageMetrics.pageTopWorld(pageIndex))
                val bottomScreenY = vp.worldToScreenY(
                    PageMetrics.pageTopWorld(pageIndex) + PageMetrics.PAGE_HEIGHT,
                )

                // Cull off-screen pages for smooth 60/120fps scrolling
                if (bottomScreenY < -80f || topScreenY > size.height + 80f) {
                    return@forEachIndexed
                }

                val leftScreenX = vp.worldToScreenX(0f)
                val rightScreenX = vp.worldToScreenX(PageMetrics.PAGE_WIDTH)
                val matrix = vp.buildPageToScreenMatrix(pageIndex, pageMatrix)

                // Subtle paper drop shadow
                nativeCanvas.drawRect(
                    leftScreenX + 4f,
                    topScreenY + 6f,
                    rightScreenX + 4f,
                    bottomScreenY + 6f,
                    pageShadowPaint,
                )

                // Paper sheet or imported PDF page background
                if (page.isPdfPage) {
                    val pdfPath = page.pdfFilePath!!
                    val pdfIdx = page.pdfPageIndex!!
                    val pdfBitmap = pdfCache.get(pdfPath, pdfIdx)
                    nativeCanvas.withSave {
                        clipRect(leftScreenX, topScreenY, rightScreenX, bottomScreenY)
                        if (pdfBitmap != null) {
                            pdfDestRect.set(leftScreenX, topScreenY, rightScreenX, bottomScreenY)
                            drawBitmap(pdfBitmap, null, pdfDestRect, pdfBitmapPaint)
                        } else {
                            // Draw white placeholder while page renders asynchronously
                            concat(matrix)
                            PaperBackgroundDrawer.drawPageBackground(this, PaperStyle.BLANK)
                            pdfCache.requestRender(pdfPath, pdfIdx, pdfRenderScope) {
                                pdfRenderVersion++
                            }
                        }
                    }
                    // Prefetch next PDF page smoothly if adjacent
                    pages.getOrNull(pageIndex + 1)?.let { nextPage ->
                        if (nextPage.isPdfPage) {
                            pdfCache.requestRender(
                                nextPage.pdfFilePath!!,
                                nextPage.pdfPageIndex!!,
                                pdfRenderScope,
                            ) {
                                pdfRenderVersion++
                            }
                        }
                    }
                } else {
                    nativeCanvas.withSave {
                        clipRect(leftScreenX, topScreenY, rightScreenX, bottomScreenY)
                        concat(matrix)
                        PaperBackgroundDrawer.drawPageBackground(this, page.paperStyle)
                    }
                }

                // Dry strokes + synchronous same-frame pending strokes
                if (!isInkHidden) {
                    val extraPending = pendingStrokes
                        .asSequence()
                        .filter { (idx, s) -> idx == pageIndex && page.strokes.none { it === s } }
                        .map { it.second }
                        .toList()

                    val strokesToRender = if (extraPending.isEmpty()) {
                        page.strokes
                    } else {
                        page.strokes + extraPending
                    }

                    if (strokesToRender.isNotEmpty()) {
                        nativeCanvas.withSave {
                            clipRect(leftScreenX, topScreenY, rightScreenX, bottomScreenY)
                            strokesToRender.fastForEach { stroke ->
                                val isHighlighter =
                                    stroke.brush.family == StockBrushes.highlighter()
                                if (isHighlighter) {
                                    drawContext.canvas.withSaveLayer(canvasBounds, multiplyPaint) {
                                        nativeCanvas.withMatrix(matrix) {
                                            strokeRenderer.draw(
                                                canvas = this,
                                                stroke = stroke,
                                                strokeToScreenTransform = matrix,
                                            )
                                        }
                                    }
                                } else {
                                    nativeCanvas.withMatrix(matrix) {
                                        strokeRenderer.draw(
                                            canvas = this,
                                            stroke = stroke,
                                            strokeToScreenTransform = matrix,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Visual eraser ring while dragging eraser
            val cursor = eraserCursorPos
            if (isEraserMode && cursor != null) {
                val radiusPx = (eraserRadiusWorld * vp.effectiveScale).coerceIn(18f, 120f)
                drawCircle(
                    color = Color(0x3360646B),
                    radius = radiusPx,
                    center = cursor,
                )
                drawCircle(
                    color = Color(0xAA3C4043),
                    radius = radiusPx,
                    center = cursor,
                    style = ComposeStroke(width = 2.5f),
                )
            }
        }

        // Layer 2: Wet ink (`InProgressStrokes`) OR 1-finger geometry Eraser
        if (isEraserMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            var isDraggingErase = false
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) {
                                    if (isDraggingErase) {
                                        latestOnEraseEnd()
                                        eraserCursorPos = null
                                    }
                                    break
                                }
                                if (pressed.size >= 2) {
                                    // Yield to 2-finger pinch/scroll handler
                                    if (isDraggingErase) {
                                        latestOnEraseEnd()
                                        eraserCursorPos = null
                                        isDraggingErase = false
                                    }
                                    continue
                                }
                                val change = pressed.first()
                                if (change.isConsumed) continue

                                val vp = latestViewport
                                val worldX = vp.screenToWorldX(change.position.x)
                                val worldY = vp.screenToWorldY(change.position.y)
                                eraserCursorPos = change.position

                                if (!isDraggingErase) {
                                    isDraggingErase = true
                                    latestOnInteraction()
                                    latestOnEraseStart(worldX, worldY)
                                } else {
                                    latestOnEraseMove(worldX, worldY)
                                }
                                change.consume()
                            }
                        }
                    },
            )
        } else {
            InProgressStrokes(
                defaultBrush = if (isInkHidden || isMultiTouchActive) null else currentBrush,
                nextBrush = {
                    if (isInkHidden || isMultiTouchActive) null else onGetNextBrush()
                },
                pointerEventToWorldTransform = pointerToWorldMatrix,
                textureBitmapStore = textureStore,
                onStrokesFinished = { finishedWorldStrokes ->
                    val now = SystemClock.uptimeMillis()
                    val nearMultiTouch = (now - lastMultiTouchTimeMs) < 200L
                    val validStrokes = finishedWorldStrokes.filter { stroke ->
                        // Ignore accidental tiny dots caused by starting a 2-finger pinch
                        !(nearMultiTouch && stroke.inputs.size <= 4)
                    }
                    if (validStrokes.isEmpty()) return@InProgressStrokes

                    val localized = validStrokes.map { stroke ->
                        localizeWorldStrokeToPage(stroke, latestPages.size)
                    }
                    // Synchronously add to Snapshot State before returning to prevent 1-frame flicker
                    pendingStrokes = pendingStrokes + localized
                    latestOnStrokesAdded(localized)
                },
            )
        }

        // Layer 3: Coexisting 2-finger Pinch-to-Zoom & 2-finger Pan/Scroll
        // Placed AFTER InProgressStrokes so it is hit-tested first and shares 1-finger events down.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInputWithSiblingFallthrough {
                    awaitEachGesture {
                        var inTwoFingerGesture = false
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) {
                                if (inTwoFingerGesture) {
                                    isMultiTouchActive = false
                                    lastMultiTouchTimeMs = SystemClock.uptimeMillis()
                                }
                                break
                            }

                            if (pressed.size == 1 && !inTwoFingerGesture) {
                                // Notify UI (e.g. dismiss tool popover) without consuming so ink draws
                                if (!event.changes.first().previousPressed) {
                                    latestOnInteraction()
                                }
                                continue
                            }

                            if (pressed.size >= 2) {
                                if (!inTwoFingerGesture) {
                                    inTwoFingerGesture = true
                                    isMultiTouchActive = true
                                    lastMultiTouchTimeMs = SystemClock.uptimeMillis()
                                    latestOnInteraction()
                                }

                                val zoomDelta = event.calculateZoom()
                                val prevCentroid = event.calculateCentroid(useCurrent = false)
                                val currCentroid = event.calculateCentroid(useCurrent = true)

                                val vp = latestViewport
                                val newZoom = (vp.zoom * zoomDelta)
                                    .coerceIn(PageMetrics.MIN_ZOOM, PageMetrics.MAX_ZOOM)

                                if (prevCentroid != Offset.Unspecified && currCentroid != Offset.Unspecified) {
                                    // Keep the world point under the fingers anchored 1:1 during pinch & pan
                                    val worldXBefore = vp.screenToWorldX(prevCentroid.x)
                                    val worldYBefore = vp.screenToWorldY(prevCentroid.y)

                                    val newEffectiveScale = vp.baseScale * newZoom
                                    val newCenterOffsetX =
                                        (vp.viewportWidthPx - PageMetrics.PAGE_WIDTH * newEffectiveScale) * 0.5f

                                    val desiredOffsetX = currCentroid.x - worldXBefore * newEffectiveScale
                                    val desiredOffsetY = currCentroid.y - worldYBefore * newEffectiveScale

                                    val newPanX = desiredOffsetX - newCenterOffsetX
                                    val newScrollY = PageMetrics.TOP_MARGIN_WORLD * vp.baseScale - desiredOffsetY

                                    latestOnViewportChange(
                                        vp.copy(
                                            zoom = newZoom,
                                            panXPx = newPanX,
                                            scrollYPx = newScrollY,
                                        ).clamped(latestPages.size),
                                    )
                                }

                                event.changes.forEach { it.consume() }
                            } else if (inTwoFingerGesture) {
                                // Keep consuming remaining finger until lifted so it doesn't leave a mark
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                },
        )
    }
}
