package com.oretan.app.ui.editor

import android.graphics.Matrix as AndroidMatrix
import android.graphics.RectF
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.Stroke as ComposeStroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.util.fastForEach
import androidx.core.graphics.withMatrix
import androidx.core.graphics.withSave
import androidx.ink.authoring.compose.InProgressStrokes
import androidx.ink.brush.Brush
import androidx.ink.brush.StockBrushes
import androidx.ink.brush.TextureBitmapStore
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import com.oretan.app.data.NoteImageItem
import com.oretan.app.data.NotePage
import com.oretan.app.data.NoteTextItem
import com.oretan.app.data.PaperStyle
import com.oretan.app.ink.CanvasViewport
import com.oretan.app.ink.HighResPdfTile
import com.oretan.app.ink.PageImageBitmapCache
import com.oretan.app.ink.PageImageManager
import com.oretan.app.ink.PageMetrics
import com.oretan.app.ink.PageTextRenderer
import com.oretan.app.ink.PaperBackgroundDrawer
import com.oretan.app.ink.PdfPageBitmapCache
import com.oretan.app.ink.PdfPageManager
import com.oretan.app.ink.localizeWorldStrokeToPage
import com.oretan.app.ink.pointerInputWithSiblingFallthrough
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * High-FPS multi-page smooth ink canvas powered by Jetpack Ink 1.0.0:
 * - Reads [viewportState] strictly inside the Canvas Draw phase so 2-finger zoom/pan/fling
 *   runs at native 60/120fps with ZERO Compose recomposition.
 * - Freezes `InProgressStrokes`'s transform while navigating with 2 fingers or flinging,
 *   avoiding pointerInput/AndroidView churn, then syncs synchronously on settle.
 * - Smooth 2-finger pinch-to-zoom (up to 10x) + pan + natural momentum fling.
 * - Adaptive high-resolution viewport PDF tile rendering so PDF text stays vector-sharp at 10x.
 */
@Composable
fun MultiPageInkCanvas(
    pages: List<NotePage>,
    viewportState: MutableState<CanvasViewport>,
    currentBrush: Brush,
    onGetNextBrush: () -> Brush,
    isEraserMode: Boolean,
    isTextMode: Boolean,
    eraserRadiusWorld: Float,
    isInkHidden: Boolean,
    selectedImagePageIndex: Int?,
    selectedImageId: String?,
    blockSelection: BlockSelectionState?,
    onStrokesAdded: (List<Pair<Int, Stroke>>) -> Unit,
    onEraseStart: (Float, Float) -> Unit,
    onEraseMove: (Float, Float) -> Unit,
    onEraseEnd: () -> Unit,
    onTapEmptyForText: (pageIndex: Int, pageX: Float, pageY: Float) -> Unit,
    onTapExistingText: (pageIndex: Int, item: NoteTextItem) -> Unit,
    onMoveTextLive: (pageIndex: Int, itemId: String, newX: Float, newY: Float) -> Unit,
    onCommitTextMove: () -> Unit,
    onSelectImage: (pageIndex: Int, itemId: String) -> Unit,
    onClearImageSelection: () -> Unit,
    onTransformImageLive: (pageIndex: Int, itemId: String, newX: Float, newY: Float, newW: Float, newH: Float) -> Unit,
    onCommitImageTransform: () -> Unit,
    onSelectBlockInRect: (pageIndex: Int, left: Float, top: Float, right: Float, bottom: Float) -> Unit,
    onClearBlockSelection: () -> Unit,
    onCommitBlockMove: (dx: Float, dy: Float) -> Unit,
    onCanvasInteraction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val textureStore = remember { TextureBitmapStore { null } }
    val strokeRenderer = remember(textureStore) { CanvasStrokeRenderer.create(textureStore) }
    val pdfCache = remember { PdfPageBitmapCache() }
    val imageCache = remember { PageImageBitmapCache() }
    val coroutineScope = rememberCoroutineScope()

    var pdfRenderVersion by remember { mutableIntStateOf(0) }
    var imageLoadVersion by remember { mutableIntStateOf(0) }
    var highResTiles by remember { mutableStateOf<List<HighResPdfTile>>(emptyList()) }

    DisposableEffect(Unit) {
        onDispose {
            pdfCache.clear()
            imageCache.clear()
            highResTiles.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
            highResTiles = emptyList()
        }
    }

    val multiplyPaint = remember { Paint().apply { blendMode = BlendMode.Multiply } }
    val pageMatrix = remember { AndroidMatrix() }
    val shiftedPageMatrix = remember { AndroidMatrix() }
    val pdfDestRect = remember { RectF() }
    val tileDestRect = remember { RectF() }
    val imageSrcRect = remember { android.graphics.Rect() }
    val imageDestRect = remember { RectF() }
    val blockSelectionRect = remember { RectF() }
    val pdfBitmapPaint = remember {
        android.graphics.Paint(
            android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG,
        )
    }
    val pageShadowPaint = remember {
        android.graphics.Paint().apply {
            color = android.graphics.Color.argb(90, 0, 0, 0)
            style = android.graphics.Paint.Style.FILL
            isAntiAlias = true
        }
    }
    val blockFillPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(20, 43, 44, 47)
            style = android.graphics.Paint.Style.FILL
        }
    }
    val blockBorderPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(230, 43, 44, 47)
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = 3.0f
            pathEffect = android.graphics.DashPathEffect(floatArrayOf(14f, 9f), 0f)
        }
    }
    val marqueeFillPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(28, 66, 133, 244)
            style = android.graphics.Paint.Style.FILL
        }
    }
    val marqueeBorderPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(220, 66, 133, 244)
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = 3.0f
            pathEffect = android.graphics.DashPathEffect(floatArrayOf(12f, 8f), 0f)
        }
    }

    // Read ONLY inside Canvas draw scope for 60/120fps zero-recomposition marquee & block drag!
    val marqueeRectState = remember { mutableStateOf<Pair<Int, RectF>?>(null) }
    val blockDragOffsetState = remember { mutableStateOf(Offset.Zero) }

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

    // Track multi-touch / fling / long-press state to freeze InProgressStrokes cleanly
    val haptic = LocalHapticFeedback.current
    var lastMultiTouchTimeMs by remember { mutableLongStateOf(0L) }
    var suppressInkUntilMs by remember { mutableLongStateOf(0L) }
    var isNavigating by remember { mutableStateOf(false) }
    var flingJob by remember { mutableStateOf<Job?>(null) }

    // Stable matrix for InProgressStrokes — updated ONLY when navigation settles (not per-frame!)
    var inkPointerToWorldMatrix by remember {
        mutableStateOf(viewportState.value.buildPointerEventToWorldMatrix())
    }

    LaunchedEffect(Unit) {
        snapshotFlow { Pair(isNavigating, viewportState.value) }.collect { (navigating, vp) ->
            if (!navigating) {
                inkPointerToWorldMatrix = vp.buildPointerEventToWorldMatrix()
            }
        }
    }

    // Debounced high-res PDF viewport tile renderer for crystal-clear text at zoom > 1.6x (up to 10x)
    LaunchedEffect(pages) {
        snapshotFlow { Pair(isNavigating, viewportState.value) }.collectLatest { (navigating, vp) ->
            if (vp.zoom <= 1.6f) {
                if (highResTiles.isNotEmpty()) {
                    val old = highResTiles
                    highResTiles = emptyList()
                    old.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
                }
                return@collectLatest
            }
            if (navigating) return@collectLatest

            // Wait briefly for camera to settle before rendering crisp native-DPI tile
            delay(110)

            val newTiles = withContext(Dispatchers.IO) {
                val results = mutableListOf<HighResPdfTile>()
                val screenW = vp.viewportWidthPx
                val screenH = vp.viewportHeightPx
                if (screenW <= 0f || screenH <= 0f) return@withContext emptyList()

                // Slight margin around screen so tiny adjustments stay crisp
                val padX = screenW * 0.08f
                val padY = screenH * 0.08f

                pages.forEachIndexed { pageIndex, page ->
                    if (!page.isPdfPage) return@forEachIndexed
                    val pageTop = PageMetrics.pageTopWorld(pageIndex)
                    val leftScreen = vp.worldToScreenX(0f)
                    val rightScreen = vp.worldToScreenX(PageMetrics.PAGE_WIDTH)
                    val topScreen = vp.worldToScreenY(pageTop)
                    val bottomScreen = vp.worldToScreenY(pageTop + PageMetrics.PAGE_HEIGHT)

                    val visLeft = maxOf(leftScreen, -padX)
                    val visRight = minOf(rightScreen, screenW + padX)
                    val visTop = maxOf(topScreen, -padY)
                    val visBottom = minOf(bottomScreen, screenH + padY)

                    if (visRight - visLeft < 24f || visBottom - visTop < 24f) {
                        return@forEachIndexed
                    }

                    val canonLeft = vp.screenToWorldX(visLeft).coerceIn(0f, PageMetrics.PAGE_WIDTH)
                    val canonRight = vp.screenToWorldX(visRight).coerceIn(0f, PageMetrics.PAGE_WIDTH)
                    val canonTop = (vp.screenToWorldY(visTop) - pageTop)
                        .coerceIn(0f, PageMetrics.PAGE_HEIGHT)
                    val canonBottom = (vp.screenToWorldY(visBottom) - pageTop)
                        .coerceIn(0f, PageMetrics.PAGE_HEIGHT)

                    if (canonRight - canonLeft < 4f || canonBottom - canonTop < 4f) {
                        return@forEachIndexed
                    }

                    // Match native screen pixel resolution, capped at 1440px longest side (~8 MB max)
                    val rawW = (visRight - visLeft).coerceAtLeast(32f)
                    val rawH = (visBottom - visTop).coerceAtLeast(32f)
                    val maxDim = 1440f
                    val downscale = minOf(1f, maxDim / maxOf(rawW, rawH))
                    val tileW = (rawW * downscale).roundToInt().coerceAtLeast(32)
                    val tileH = (rawH * downscale).roundToInt().coerceAtLeast(32)

                    val canonRect = RectF(canonLeft, canonTop, canonRight, canonBottom)
                    val bmp = PdfPageManager.renderPageRegionBitmap(
                        pdfFilePath = page.pdfFilePath!!,
                        pageIndex = page.pdfPageIndex!!,
                        pageRectCanonical = canonRect,
                        tileWidth = tileW,
                        tileHeight = tileH,
                    )
                    if (bmp != null) {
                        results.add(
                            HighResPdfTile(
                                pageIndex = pageIndex,
                                pdfFilePath = page.pdfFilePath,
                                pdfPageIndex = page.pdfPageIndex,
                                canonicalRect = canonRect,
                                bitmap = bmp,
                            ),
                        )
                    }
                    // Render at most 2 intersecting PDF pages simultaneously to keep RAM tight
                    if (results.size >= 2) return@withContext results
                }
                results
            }

            val oldTiles = highResTiles
            highResTiles = newTiles
            oldTiles.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
        }
    }

    // Visual eraser indicator position (screen px) & active dragged text id
    var eraserCursorPos by remember { mutableStateOf<Offset?>(null) }
    var draggingTextId by remember { mutableStateOf<String?>(null) }

    val latestPages by rememberUpdatedState(pages)
    val latestSelectedImagePageIndex by rememberUpdatedState(selectedImagePageIndex)
    val latestSelectedImageId by rememberUpdatedState(selectedImageId)
    val latestBlockSelection by rememberUpdatedState(blockSelection)
    val latestIsEraserMode by rememberUpdatedState(isEraserMode)
    val latestIsInkHidden by rememberUpdatedState(isInkHidden)
    val latestOnStrokesAdded by rememberUpdatedState(onStrokesAdded)
    val latestOnEraseStart by rememberUpdatedState(onEraseStart)
    val latestOnEraseMove by rememberUpdatedState(onEraseMove)
    val latestOnEraseEnd by rememberUpdatedState(onEraseEnd)
    val latestOnTapEmptyForText by rememberUpdatedState(onTapEmptyForText)
    val latestOnTapExistingText by rememberUpdatedState(onTapExistingText)
    val latestOnMoveTextLive by rememberUpdatedState(onMoveTextLive)
    val latestOnCommitTextMove by rememberUpdatedState(onCommitTextMove)
    val latestOnSelectImage by rememberUpdatedState(onSelectImage)
    val latestOnClearImageSelection by rememberUpdatedState(onClearImageSelection)
    val latestOnTransformImageLive by rememberUpdatedState(onTransformImageLive)
    val latestOnCommitImageTransform by rememberUpdatedState(onCommitImageTransform)
    val latestOnSelectBlockInRect by rememberUpdatedState(onSelectBlockInRect)
    val latestOnClearBlockSelection by rememberUpdatedState(onClearBlockSelection)
    val latestOnCommitBlockMove by rememberUpdatedState(onCommitBlockMove)
    val latestOnInteraction by rememberUpdatedState(onCanvasInteraction)

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { size ->
                if (size.width > 0 && size.height > 0) {
                    val current = viewportState.value
                    val updated = current.copy(
                        viewportWidthPx = size.width.toFloat(),
                        viewportHeightPx = size.height.toFloat(),
                    ).clamped(latestPages.size)
                    if (updated != current) {
                        viewportState.value = updated
                        if (!isNavigating) {
                            inkPointerToWorldMatrix = updated.buildPointerEventToWorldMatrix()
                        }
                    }
                }
            },
    ) {
        // Layer 1: Multi-page white paper / PDF sheets + images + dry ink + texts (Draw-phase only on pan/zoom!)
        Canvas(modifier = Modifier.fillMaxSize()) {
            @Suppress("UNUSED_VARIABLE")
            val currentPdfVersion = pdfRenderVersion
            @Suppress("UNUSED_VARIABLE")
            val currentImageVersion = imageLoadVersion
            val tiles = highResTiles

            // Reading viewportState / blockDragOffsetState / marqueeRectState ONLY inside Canvas draw scope skips Composition & Layout!
            val vp = viewportState.value
            val blockDrag = blockDragOffsetState.value
            val liveMarquee = marqueeRectState.value
            val activeBlock = blockSelection
            val nativeCanvas = drawContext.canvas.nativeCanvas
            val canvasBounds = drawContext.size.toRect()

            pages.forEachIndexed { pageIndex, page ->
                val pageTopWorld = PageMetrics.pageTopWorld(pageIndex)
                val topScreenY = vp.worldToScreenY(pageTopWorld)
                val bottomScreenY = vp.worldToScreenY(pageTopWorld + PageMetrics.PAGE_HEIGHT)

                // Cull off-screen pages for locked 60/120fps scrolling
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
                            concat(matrix)
                            PaperBackgroundDrawer.drawPageBackground(this, PaperStyle.BLANK)
                            pdfCache.requestRender(pdfPath, pdfIdx, coroutineScope) {
                                pdfRenderVersion++
                            }
                        }

                        // Overlay razor-sharp viewport tile when zoomed in
                        val matchingTile = tiles.firstOrNull {
                            it.pageIndex == pageIndex &&
                                it.pdfFilePath == pdfPath &&
                                it.pdfPageIndex == pdfIdx &&
                                !it.bitmap.isRecycled
                        }
                        if (matchingTile != null) {
                            val r = matchingTile.canonicalRect
                            tileDestRect.set(
                                vp.worldToScreenX(r.left),
                                vp.worldToScreenY(pageTopWorld + r.top),
                                vp.worldToScreenX(r.right),
                                vp.worldToScreenY(pageTopWorld + r.bottom),
                            )
                            drawBitmap(matchingTile.bitmap, null, tileDestRect, pdfBitmapPaint)
                        }
                    }

                    // Prefetch adjacent PDF page smoothly
                    pages.getOrNull(pageIndex + 1)?.let { nextPage ->
                        if (nextPage.isPdfPage) {
                            pdfCache.requestRender(
                                nextPage.pdfFilePath!!,
                                nextPage.pdfPageIndex!!,
                                coroutineScope,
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

                // Inserted question images (drawn BELOW ink so user can write/highlight directly on top,
                // and kept visible even when hiding handwritten ink)
                if (page.images.isNotEmpty()) {
                    nativeCanvas.withSave {
                        clipRect(leftScreenX, topScreenY, rightScreenX, bottomScreenY)
                        withMatrix(matrix) {
                            page.images.fastForEach { imgItem ->
                                val bmp = imageCache.get(imgItem.filePath)
                                if (bmp == null) {
                                    imageCache.requestLoad(imgItem.filePath, coroutineScope) {
                                        imageLoadVersion++
                                    }
                                }
                                PageImageManager.drawImageItem(
                                    canvas = this,
                                    item = imgItem,
                                    bitmap = bmp,
                                    srcRect = imageSrcRect,
                                    dstRect = imageDestRect,
                                )
                            }
                        }
                    }
                }

                val isBlockOnThisPage = activeBlock != null && activeBlock.pageIndex == pageIndex
                val hasBlockDrag = isBlockOnThisPage && (blockDrag.x != 0f || blockDrag.y != 0f)
                if (hasBlockDrag) {
                    shiftedPageMatrix.set(matrix)
                    shiftedPageMatrix.preTranslate(blockDrag.x, blockDrag.y)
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
                            for (strokeIdx in strokesToRender.indices) {
                                val stroke = strokesToRender[strokeIdx]
                                val useMatrix = if (hasBlockDrag && strokeIdx in activeBlock!!.strokeIndices) {
                                    shiftedPageMatrix
                                } else {
                                    matrix
                                }
                                val isHighlighter =
                                    stroke.brush.family == StockBrushes.highlighter()
                                if (isHighlighter) {
                                    drawContext.canvas.withSaveLayer(canvasBounds, multiplyPaint) {
                                        nativeCanvas.withMatrix(useMatrix) {
                                            strokeRenderer.draw(
                                                canvas = this,
                                                stroke = stroke,
                                                strokeToScreenTransform = useMatrix,
                                            )
                                        }
                                    }
                                } else {
                                    nativeCanvas.withMatrix(useMatrix) {
                                        strokeRenderer.draw(
                                            canvas = this,
                                            stroke = stroke,
                                            strokeToScreenTransform = useMatrix,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Vector typed texts on this page (always crisp up to 10x zoom)
                    if (page.texts.isNotEmpty()) {
                        nativeCanvas.withSave {
                            clipRect(leftScreenX, topScreenY, rightScreenX, bottomScreenY)
                            page.texts.fastForEach { textItem ->
                                val useMatrix = if (hasBlockDrag && textItem.id in activeBlock!!.textIds) {
                                    shiftedPageMatrix
                                } else {
                                    matrix
                                }
                                withMatrix(useMatrix) {
                                    PageTextRenderer.drawTextItem(
                                        canvas = this,
                                        item = textItem,
                                        showSelectionFrame = isTextMode &&
                                            (draggingTextId == textItem.id),
                                    )
                                }
                            }
                        }
                    }
                }

                // Draw active block selection frame ON TOP of strokes/texts
                if (isBlockOnThisPage) {
                    val sel = activeBlock!!
                    val strokeScale = (1f / vp.zoom.coerceAtLeast(1f)).coerceIn(0.25f, 1.0f)
                    blockBorderPaint.strokeWidth = 3.0f * strokeScale
                    blockSelectionRect.set(
                        sel.boundsLeft + blockDrag.x,
                        sel.boundsTop + blockDrag.y,
                        sel.boundsRight + blockDrag.x,
                        sel.boundsBottom + blockDrag.y,
                    )
                    nativeCanvas.withSave {
                        clipRect(leftScreenX, topScreenY, rightScreenX, bottomScreenY)
                        withMatrix(matrix) {
                            drawRoundRect(blockSelectionRect, 10f * strokeScale, 10f * strokeScale, blockFillPaint)
                            drawRoundRect(blockSelectionRect, 10f * strokeScale, 10f * strokeScale, blockBorderPaint)
                        }
                    }
                }

                // Draw live marquee selection rectangle while dragging after long-press
                if (liveMarquee != null && liveMarquee.first == pageIndex) {
                    val strokeScale = (1f / vp.zoom.coerceAtLeast(1f)).coerceIn(0.25f, 1.0f)
                    marqueeBorderPaint.strokeWidth = 3.0f * strokeScale
                    nativeCanvas.withSave {
                        clipRect(leftScreenX, topScreenY, rightScreenX, bottomScreenY)
                        withMatrix(matrix) {
                            drawRoundRect(liveMarquee.second, 8f * strokeScale, 8f * strokeScale, marqueeFillPaint)
                            drawRoundRect(liveMarquee.second, 8f * strokeScale, 8f * strokeScale, marqueeBorderPaint)
                        }
                    }
                }

                // Draw active image selection frame + resize handle ON TOP of strokes/texts
                if (selectedImagePageIndex == pageIndex && selectedImageId != null) {
                    val selImg = page.images.firstOrNull { it.id == selectedImageId }
                    if (selImg != null) {
                        nativeCanvas.withSave {
                            clipRect(leftScreenX, topScreenY, rightScreenX, bottomScreenY)
                            withMatrix(matrix) {
                                PageImageManager.drawSelectionOverlay(
                                    canvas = this,
                                    item = selImg,
                                    dstRect = imageDestRect,
                                    zoom = vp.zoom,
                                )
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

        // Layer 2: Active Image Move/Resize OR Eraser OR Text Tap/Drag OR Wet ink (`InProgressStrokes`)
        if (selectedImageId != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            var gestureStarted = false
                            var canceledByMultiTouch = false
                            var dragMode = 0 // 0 = none, 1 = move, 2 = resize
                            var activePageIdx = -1
                            var activeImageId: String? = null
                            var grabOffsetX = 0f
                            var grabOffsetY = 0f
                            var moveWidth = 0f
                            var moveHeight = 0f
                            var resizeAnchorX = 0f
                            var resizeAnchorY = 0f
                            var resizeAspect = 1f
                            var resizeRightOffset = 0f
                            var resizeBottomOffset = 0f
                            var tappedOtherImage: Pair<Int, String>? = null
                            var tappedOutside = false

                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                val pressed = event.changes.filter { it.pressed }

                                if (pressed.isEmpty()) {
                                    if (dragMode != 0) {
                                        latestOnCommitImageTransform()
                                    } else if (!canceledByMultiTouch && gestureStarted) {
                                        val other = tappedOtherImage
                                        if (other != null) {
                                            latestOnSelectImage(other.first, other.second)
                                        } else if (tappedOutside) {
                                            latestOnClearImageSelection()
                                        }
                                    }
                                    break
                                }

                                if (pressed.size >= 2) {
                                    canceledByMultiTouch = true
                                    if (dragMode != 0) {
                                        dragMode = 0
                                        latestOnCommitImageTransform()
                                    }
                                    continue
                                }

                                val change = pressed.first()
                                if (change.isConsumed || canceledByMultiTouch) continue

                                val vp = viewportState.value
                                val worldX = vp.screenToWorldX(change.position.x)
                                val worldY = vp.screenToWorldY(change.position.y)

                                if (!gestureStarted) {
                                    gestureStarted = true
                                    latestOnInteraction()
                                    val selPageIdx = latestSelectedImagePageIndex
                                    val selId = latestSelectedImageId
                                    val selImg = if (selPageIdx != null && selId != null) {
                                        latestPages.getOrNull(selPageIdx)?.images?.firstOrNull { it.id == selId }
                                    } else {
                                        null
                                    }

                                    if (selPageIdx != null && selImg != null) {
                                        val pageLocalY = worldY - PageMetrics.pageTopWorld(selPageIdx)
                                        val handleHitRadius = (46f / vp.zoom).coerceIn(18f, 56f)
                                        val boxPadding = (16f / vp.zoom).coerceIn(8f, 22f)

                                        if (PageImageManager.isOnResizeHandle(selImg, worldX, pageLocalY, handleHitRadius)) {
                                            dragMode = 2
                                            activePageIdx = selPageIdx
                                            activeImageId = selImg.id
                                            resizeAnchorX = selImg.x
                                            resizeAnchorY = selImg.y
                                            resizeAspect = (selImg.height / selImg.width.coerceAtLeast(1f))
                                                .coerceIn(0.15f, 6.0f)
                                            resizeRightOffset = (selImg.x + selImg.width) - worldX
                                            resizeBottomOffset = (selImg.y + selImg.height) - pageLocalY
                                        } else if (PageImageManager.hitTest(listOf(selImg), worldX, pageLocalY, boxPadding) != null) {
                                            dragMode = 1
                                            activePageIdx = selPageIdx
                                            activeImageId = selImg.id
                                            grabOffsetX = worldX - selImg.x
                                            grabOffsetY = pageLocalY - selImg.y
                                            moveWidth = selImg.width
                                            moveHeight = selImg.height
                                        } else {
                                            // Check if user tapped a different image on the tapped page
                                            val tapPageIdx = PageMetrics.pageIndexForWorldY(worldY, latestPages.size)
                                            val tapPage = latestPages.getOrNull(tapPageIdx)
                                            val tapLocalY = worldY - PageMetrics.pageTopWorld(tapPageIdx)
                                            val other = tapPage?.let {
                                                PageImageManager.hitTest(it.images, worldX, tapLocalY, boxPadding)
                                            }
                                            if (other != null) {
                                                tappedOtherImage = Pair(tapPageIdx, other.id)
                                            } else {
                                                tappedOutside = true
                                            }
                                        }
                                    } else {
                                        tappedOutside = true
                                    }
                                    change.consume()
                                } else {
                                    val imgId = activeImageId
                                    if (activePageIdx >= 0 && imgId != null) {
                                        val pageLocalY = worldY - PageMetrics.pageTopWorld(activePageIdx)
                                        if (dragMode == 1) {
                                            latestOnTransformImageLive(
                                                activePageIdx,
                                                imgId,
                                                worldX - grabOffsetX,
                                                pageLocalY - grabOffsetY,
                                                moveWidth,
                                                moveHeight,
                                            )
                                        } else if (dragMode == 2) {
                                            val targetW = (worldX + resizeRightOffset) - resizeAnchorX
                                            val targetH = (pageLocalY + resizeBottomOffset) - resizeAnchorY
                                            val blendedW = (targetW + targetH / resizeAspect) * 0.5f
                                            val maxWByWidth = (PageMetrics.PAGE_WIDTH - resizeAnchorX - 8f).coerceAtLeast(90f)
                                            val maxWByHeight = ((PageMetrics.PAGE_HEIGHT - resizeAnchorY - 8f) / resizeAspect)
                                                .coerceAtLeast(90f)
                                            val clampedW = blendedW.coerceIn(90f, minOf(maxWByWidth, maxWByHeight))
                                            val clampedH = clampedW * resizeAspect
                                            latestOnTransformImageLive(
                                                activePageIdx,
                                                imgId,
                                                resizeAnchorX,
                                                resizeAnchorY,
                                                clampedW,
                                                clampedH,
                                            )
                                        }
                                    }
                                    change.consume()
                                }
                            }
                        }
                    },
            )
        } else if (blockSelection != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            var gestureStarted = false
                            var canceledByMultiTouch = false
                            var isDraggingBlock = false
                            var tappedOutside = false
                            var dragStartPageX = 0f
                            var dragStartPageY = 0f

                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                val pressed = event.changes.filter { it.pressed }

                                if (pressed.isEmpty()) {
                                    if (isDraggingBlock) {
                                        val finalDelta = blockDragOffsetState.value
                                        blockDragOffsetState.value = Offset.Zero
                                        latestOnCommitBlockMove(finalDelta.x, finalDelta.y)
                                    } else if (!canceledByMultiTouch && gestureStarted && tappedOutside) {
                                        latestOnClearBlockSelection()
                                    }
                                    break
                                }

                                if (pressed.size >= 2) {
                                    canceledByMultiTouch = true
                                    if (isDraggingBlock) {
                                        isDraggingBlock = false
                                        val finalDelta = blockDragOffsetState.value
                                        blockDragOffsetState.value = Offset.Zero
                                        latestOnCommitBlockMove(finalDelta.x, finalDelta.y)
                                    }
                                    continue
                                }

                                val change = pressed.first()
                                if (change.isConsumed || canceledByMultiTouch) continue

                                val sel = latestBlockSelection
                                if (sel == null) {
                                    change.consume()
                                    continue
                                }

                                val vp = viewportState.value
                                val worldX = vp.screenToWorldX(change.position.x)
                                val worldY = vp.screenToWorldY(change.position.y)
                                val pageLocalY = worldY - PageMetrics.pageTopWorld(sel.pageIndex)

                                if (!gestureStarted) {
                                    gestureStarted = true
                                    latestOnInteraction()
                                    val pad = (24f / vp.zoom).coerceIn(10f, 32f)
                                    val insideBox =
                                        worldX >= sel.boundsLeft - pad &&
                                            worldX <= sel.boundsRight + pad &&
                                            pageLocalY >= sel.boundsTop - pad &&
                                            pageLocalY <= sel.boundsBottom + pad

                                    if (insideBox) {
                                        isDraggingBlock = true
                                        dragStartPageX = worldX
                                        dragStartPageY = pageLocalY
                                        blockDragOffsetState.value = Offset.Zero
                                    } else {
                                        tappedOutside = true
                                    }
                                    change.consume()
                                } else if (isDraggingBlock) {
                                    val rawDx = worldX - dragStartPageX
                                    val rawDy = pageLocalY - dragStartPageY
                                    val clampedDx = rawDx.coerceIn(
                                        -sel.boundsLeft + 4f,
                                        (PageMetrics.PAGE_WIDTH - sel.boundsRight - 4f)
                                            .coerceAtLeast(-sel.boundsLeft + 4f),
                                    )
                                    val clampedDy = rawDy.coerceIn(
                                        -sel.boundsTop + 4f,
                                        (PageMetrics.PAGE_HEIGHT - sel.boundsBottom - 4f)
                                            .coerceAtLeast(-sel.boundsTop + 4f),
                                    )
                                    blockDragOffsetState.value = Offset(clampedDx, clampedDy)
                                    change.consume()
                                } else {
                                    change.consume()
                                }
                            }
                        }
                    },
            )
        } else if (isEraserMode) {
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
                                    if (isDraggingErase) {
                                        latestOnEraseEnd()
                                        eraserCursorPos = null
                                        isDraggingErase = false
                                    }
                                    continue
                                }
                                val change = pressed.first()
                                if (change.isConsumed) continue

                                val vp = viewportState.value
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
        } else if (isTextMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            var downScreenPos: Offset? = null
                            var hitPageIndex = -1
                            var hitItem: NoteTextItem? = null
                            var hitImage: NoteImageItem? = null
                            var grabOffsetX = 0f
                            var grabOffsetY = 0f
                            var isDraggingText = false
                            var canceledByMultiTouch = false

                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                val pressed = event.changes.filter { it.pressed }

                                if (pressed.isEmpty()) {
                                    if (!canceledByMultiTouch && downScreenPos != null) {
                                        if (isDraggingText) {
                                            draggingTextId = null
                                            latestOnCommitTextMove()
                                        } else {
                                            val targetItem = hitItem
                                            val targetImg = hitImage
                                            if (targetItem != null && hitPageIndex >= 0) {
                                                latestOnTapExistingText(hitPageIndex, targetItem)
                                            } else if (targetImg != null && hitPageIndex >= 0) {
                                                latestOnSelectImage(hitPageIndex, targetImg.id)
                                            } else if (hitPageIndex >= 0) {
                                                val vp = viewportState.value
                                                val tapWorldX = vp.screenToWorldX(downScreenPos.x)
                                                val tapWorldY = vp.screenToWorldY(downScreenPos.y)
                                                val pageLocalY = tapWorldY - PageMetrics.pageTopWorld(hitPageIndex)
                                                if (tapWorldX in 0f..PageMetrics.PAGE_WIDTH &&
                                                    pageLocalY in 0f..PageMetrics.PAGE_HEIGHT
                                                ) {
                                                    latestOnTapEmptyForText(hitPageIndex, tapWorldX, pageLocalY)
                                                }
                                            }
                                        }
                                    } else if (isDraggingText) {
                                        draggingTextId = null
                                        latestOnCommitTextMove()
                                    }
                                    break
                                }

                                if (pressed.size >= 2) {
                                    canceledByMultiTouch = true
                                    if (isDraggingText) {
                                        draggingTextId = null
                                        isDraggingText = false
                                        latestOnCommitTextMove()
                                    }
                                    continue
                                }

                                val change = pressed.first()
                                if (change.isConsumed || canceledByMultiTouch) continue

                                val vp = viewportState.value
                                val worldX = vp.screenToWorldX(change.position.x)
                                val worldY = vp.screenToWorldY(change.position.y)

                                if (downScreenPos == null) {
                                    downScreenPos = change.position
                                    latestOnInteraction()
                                    val pIdx = PageMetrics.pageIndexForWorldY(worldY, latestPages.size)
                                    val page = latestPages.getOrNull(pIdx)
                                    if (page != null) {
                                        val pageLocalY = worldY - PageMetrics.pageTopWorld(pIdx)
                                        hitPageIndex = pIdx
                                        val found = PageTextRenderer.hitTest(
                                            items = page.texts,
                                            pageX = worldX,
                                            pageY = pageLocalY,
                                            touchPadding = (28f / vp.zoom).coerceIn(14f, 34f),
                                        )
                                        hitItem = found
                                        if (found != null) {
                                            grabOffsetX = worldX - found.x
                                            grabOffsetY = pageLocalY - found.y
                                        } else {
                                            hitImage = PageImageManager.hitTest(
                                                items = page.images,
                                                pageX = worldX,
                                                pageY = pageLocalY,
                                                touchPadding = (14f / vp.zoom).coerceIn(6f, 20f),
                                            )
                                        }
                                    }
                                    change.consume()
                                } else {
                                    val targetItem = hitItem
                                    if (targetItem != null && hitPageIndex >= 0) {
                                        val moveDist = hypot(
                                            change.position.x - downScreenPos.x,
                                            change.position.y - downScreenPos.y,
                                        )
                                        if (!isDraggingText && moveDist > 12f) {
                                            isDraggingText = true
                                            draggingTextId = targetItem.id
                                        }
                                        if (isDraggingText) {
                                            val pageLocalY = worldY - PageMetrics.pageTopWorld(hitPageIndex)
                                            latestOnMoveTextLive(
                                                hitPageIndex,
                                                targetItem.id,
                                                worldX - grabOffsetX,
                                                pageLocalY - grabOffsetY,
                                            )
                                        }
                                    }
                                    change.consume()
                                }
                            }
                        }
                    },
            )
        } else {
            InProgressStrokes(
                defaultBrush = if (isInkHidden || isNavigating) null else currentBrush,
                nextBrush = {
                    if (isInkHidden || isNavigating) null else onGetNextBrush()
                },
                pointerEventToWorldTransform = inkPointerToWorldMatrix,
                textureBitmapStore = textureStore,
                onStrokesFinished = { finishedWorldStrokes ->
                    val now = SystemClock.uptimeMillis()
                    if (
                        now <= suppressInkUntilMs ||
                        latestSelectedImageId != null ||
                        latestBlockSelection != null ||
                        marqueeRectState.value != null
                    ) {
                        return@InProgressStrokes
                    }
                    val nearMultiTouch = (now - lastMultiTouchTimeMs) < 220L
                    val validStrokes = finishedWorldStrokes.filter { stroke ->
                        !(nearMultiTouch && stroke.inputs.size <= 5)
                    }
                    if (validStrokes.isEmpty()) return@InProgressStrokes

                    val localized = validStrokes.map { stroke ->
                        localizeWorldStrokeToPage(stroke, latestPages.size)
                    }
                    pendingStrokes = pendingStrokes + localized
                    latestOnStrokesAdded(localized)
                },
            )
        }

        // Layer 3: Calm, Google-Drive-grade 2-finger Pinch-to-Zoom & Pan + Controlled Fling
        // + 1-finger Long-Press on an image (grab & drag) OR on strokes/texts (marquee block selection).
        // Placed AFTER InProgressStrokes so it observes Initial pass first and shares 1-finger ink down.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInputWithSiblingFallthrough {
                    val velocityTracker = VelocityTracker()
                    awaitEachGesture {
                        var inTwoFingerGesture = false
                        var consumedStopFlingTap = false
                        var initialSpan = 0f
                        var isZoomUnlocked = false
                        var hadActiveZoom = false
                        var pendingFlingVelocity = Offset.Zero

                        // Long-press state (image drag OR marquee block selection)
                        var longPressJob: Job? = null
                        var longPressDownPos: Offset? = null
                        var isLongPressImageActive = false
                        var isMarqueeSelecting = false
                        var longPressPageIdx = -1
                        var longPressImageId: String? = null
                        var longPressGrabOffsetX = 0f
                        var longPressGrabOffsetY = 0f
                        var longPressImgWidth = 0f
                        var longPressImgHeight = 0f
                        var movedDuringLongPress = false
                        var marqueeStartPageX = 0f
                        var marqueeStartPageY = 0f

                        velocityTracker.resetTracking()

                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressed = event.changes.filter { it.pressed }

                            if (pressed.isEmpty()) {
                                longPressJob?.cancel()
                                longPressJob = null
                                if (isLongPressImageActive) {
                                    suppressInkUntilMs = SystemClock.uptimeMillis() + 500L
                                    if (movedDuringLongPress) {
                                        latestOnCommitImageTransform()
                                    }
                                    isLongPressImageActive = false
                                } else if (isMarqueeSelecting) {
                                    suppressInkUntilMs = SystemClock.uptimeMillis() + 500L
                                    val finalMarquee = marqueeRectState.value
                                    marqueeRectState.value = null
                                    isMarqueeSelecting = false
                                    if (finalMarquee != null) {
                                        val r = finalMarquee.second
                                        latestOnSelectBlockInRect(
                                            finalMarquee.first,
                                            r.left,
                                            r.top,
                                            r.right,
                                            r.bottom,
                                        )
                                    }
                                } else if (inTwoFingerGesture) {
                                    lastMultiTouchTimeMs = SystemClock.uptimeMillis()
                                    val speed = hypot(pendingFlingVelocity.x, pendingFlingVelocity.y)
                                    if (!hadActiveZoom && speed > 280f) {
                                        // Cap speed and use calm friction so 2-finger scroll glides naturally
                                        val maxSpeed = 2800f
                                        val clampedVel = if (speed > maxSpeed) {
                                            val ratio = maxSpeed / speed
                                            Offset(
                                                pendingFlingVelocity.x * ratio,
                                                pendingFlingVelocity.y * ratio,
                                            )
                                        } else {
                                            pendingFlingVelocity
                                        }
                                        flingJob?.cancel()
                                        flingJob = coroutineScope.launch {
                                            try {
                                                val anim = Animatable(Offset.Zero, Offset.VectorConverter)
                                                var prevVal = Offset.Zero
                                                val decay = exponentialDecay<Offset>(
                                                    frictionMultiplier = 3.2f,
                                                    absVelocityThreshold = 40f,
                                                )
                                                anim.animateDecay(
                                                    initialVelocity = clampedVel,
                                                    animationSpec = decay,
                                                ) {
                                                    val delta = value - prevVal
                                                    prevVal = value
                                                    val cur = viewportState.value
                                                    viewportState.value = cur.copy(
                                                        panXPx = cur.panXPx + delta.x,
                                                        scrollYPx = cur.scrollYPx - delta.y,
                                                    ).clamped(latestPages.size)
                                                }
                                            } finally {
                                                isNavigating = false
                                                inkPointerToWorldMatrix =
                                                    viewportState.value.buildPointerEventToWorldMatrix()
                                            }
                                        }
                                    } else {
                                        isNavigating = false
                                        inkPointerToWorldMatrix =
                                            viewportState.value.buildPointerEventToWorldMatrix()
                                    }
                                } else if (consumedStopFlingTap) {
                                    isNavigating = false
                                    inkPointerToWorldMatrix =
                                        viewportState.value.buildPointerEventToWorldMatrix()
                                }
                                break
                            }

                            // Immediately stop an active momentum glide on touch without leaving a pen dot
                            if (!inTwoFingerGesture && !consumedStopFlingTap && flingJob?.isActive == true) {
                                flingJob?.cancel()
                                flingJob = null
                                if (pressed.size == 1) {
                                    consumedStopFlingTap = true
                                    event.changes.forEach { it.consume() }
                                    continue
                                }
                            }

                            if (consumedStopFlingTap && pressed.size == 1) {
                                event.changes.forEach { it.consume() }
                                continue
                            }

                            if (pressed.size == 1 && !inTwoFingerGesture) {
                                val change = pressed.first()
                                if (!change.previousPressed) {
                                    latestOnInteraction()
                                    if (latestSelectedImageId == null && latestBlockSelection == null) {
                                        val vp = viewportState.value
                                        val worldX = vp.screenToWorldX(change.position.x)
                                        val worldY = vp.screenToWorldY(change.position.y)
                                        val pIdx = PageMetrics.pageIndexForWorldY(worldY, latestPages.size)
                                        val page = latestPages.getOrNull(pIdx)
                                        if (page != null) {
                                            val pageLocalY = worldY - PageMetrics.pageTopWorld(pIdx)
                                            val hitImg = if (page.images.isNotEmpty()) {
                                                PageImageManager.hitTest(
                                                    items = page.images,
                                                    pageX = worldX,
                                                    pageY = pageLocalY,
                                                    touchPadding = (12f / vp.zoom).coerceIn(6f, 18f),
                                                )
                                            } else {
                                                null
                                            }
                                            if (hitImg != null) {
                                                longPressDownPos = change.position
                                                longPressPageIdx = pIdx
                                                longPressImageId = hitImg.id
                                                longPressGrabOffsetX = worldX - hitImg.x
                                                longPressGrabOffsetY = pageLocalY - hitImg.y
                                                longPressImgWidth = hitImg.width
                                                longPressImgHeight = hitImg.height
                                                movedDuringLongPress = false
                                                longPressJob?.cancel()
                                                longPressJob = coroutineScope.launch {
                                                    delay(380L)
                                                    suppressInkUntilMs = SystemClock.uptimeMillis() + 650L
                                                    isLongPressImageActive = true
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    latestOnSelectImage(pIdx, hitImg.id)
                                                }
                                            } else if (
                                                !latestIsEraserMode &&
                                                !latestIsInkHidden &&
                                                (page.strokes.isNotEmpty() || page.texts.isNotEmpty()) &&
                                                worldX in 0f..PageMetrics.PAGE_WIDTH &&
                                                pageLocalY in 0f..PageMetrics.PAGE_HEIGHT
                                            ) {
                                                longPressDownPos = change.position
                                                longPressPageIdx = pIdx
                                                marqueeStartPageX = worldX
                                                marqueeStartPageY = pageLocalY
                                                longPressJob?.cancel()
                                                longPressJob = coroutineScope.launch {
                                                    delay(380L)
                                                    suppressInkUntilMs = SystemClock.uptimeMillis() + 650L
                                                    isMarqueeSelecting = true
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    marqueeRectState.value = Pair(
                                                        pIdx,
                                                        RectF(
                                                            (marqueeStartPageX - 4f).coerceIn(0f, PageMetrics.PAGE_WIDTH),
                                                            (marqueeStartPageY - 4f).coerceIn(0f, PageMetrics.PAGE_HEIGHT),
                                                            (marqueeStartPageX + 4f).coerceIn(0f, PageMetrics.PAGE_WIDTH),
                                                            (marqueeStartPageY + 4f).coerceIn(0f, PageMetrics.PAGE_HEIGHT),
                                                        ),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                } else if (isLongPressImageActive) {
                                    change.consume()
                                    val imgId = longPressImageId
                                    if (longPressPageIdx >= 0 && imgId != null) {
                                        val vp = viewportState.value
                                        val worldX = vp.screenToWorldX(change.position.x)
                                        val worldY = vp.screenToWorldY(change.position.y)
                                        val pageLocalY = worldY - PageMetrics.pageTopWorld(longPressPageIdx)
                                        movedDuringLongPress = true
                                        latestOnTransformImageLive(
                                            longPressPageIdx,
                                            imgId,
                                            worldX - longPressGrabOffsetX,
                                            pageLocalY - longPressGrabOffsetY,
                                            longPressImgWidth,
                                            longPressImgHeight,
                                        )
                                    }
                                } else if (isMarqueeSelecting) {
                                    change.consume()
                                    if (longPressPageIdx >= 0) {
                                        val vp = viewportState.value
                                        val currX = vp.screenToWorldX(change.position.x)
                                            .coerceIn(0f, PageMetrics.PAGE_WIDTH)
                                        val currY = (
                                            vp.screenToWorldY(change.position.y) -
                                                PageMetrics.pageTopWorld(longPressPageIdx)
                                            ).coerceIn(0f, PageMetrics.PAGE_HEIGHT)
                                        marqueeRectState.value = Pair(
                                            longPressPageIdx,
                                            RectF(
                                                minOf(marqueeStartPageX, currX),
                                                minOf(marqueeStartPageY, currY),
                                                maxOf(marqueeStartPageX, currX),
                                                maxOf(marqueeStartPageY, currY),
                                            ),
                                        )
                                    }
                                } else if (longPressJob != null && longPressDownPos != null) {
                                    val dist = hypot(
                                        change.position.x - longPressDownPos!!.x,
                                        change.position.y - longPressDownPos!!.y,
                                    )
                                    if (dist > 14f) {
                                        // User is drawing/swiping normally — cancel long press immediately
                                        longPressJob?.cancel()
                                        longPressJob = null
                                    }
                                }
                                continue
                            }

                            if (pressed.size >= 2) {
                                longPressJob?.cancel()
                                longPressJob = null
                                if (isLongPressImageActive) {
                                    suppressInkUntilMs = SystemClock.uptimeMillis() + 500L
                                    if (movedDuringLongPress) {
                                        latestOnCommitImageTransform()
                                    }
                                    isLongPressImageActive = false
                                }
                                if (isMarqueeSelecting) {
                                    suppressInkUntilMs = SystemClock.uptimeMillis() + 500L
                                    marqueeRectState.value = null
                                    isMarqueeSelecting = false
                                }
                                if (!inTwoFingerGesture) {
                                    flingJob?.cancel()
                                    flingJob = null
                                    inTwoFingerGesture = true
                                    consumedStopFlingTap = false
                                    isNavigating = true
                                    initialSpan = 0f
                                    isZoomUnlocked = false
                                    hadActiveZoom = false
                                    pendingFlingVelocity = Offset.Zero
                                    lastMultiTouchTimeMs = SystemClock.uptimeMillis()
                                    velocityTracker.resetTracking()
                                    latestOnInteraction()
                                }

                                // Use ONLY pointers active in both previous & current frames (zero 1st-frame jump)
                                val continuous = pressed.filter { it.previousPressed }
                                if (continuous.size >= 2) {
                                    val prevCentroid = averagePosition(continuous, useCurrent = false)
                                    val currCentroid = averagePosition(continuous, useCurrent = true)
                                    val prevSpan = averageSpread(continuous, prevCentroid, useCurrent = false)
                                    val currSpan = averageSpread(continuous, currCentroid, useCurrent = true)

                                    if (initialSpan == 0f && prevSpan > 12f) {
                                        initialSpan = prevSpan
                                    }
                                    if (!isZoomUnlocked && initialSpan > 12f && kotlin.math.abs(currSpan - initialSpan) > 18f) {
                                        isZoomUnlocked = true
                                    }

                                    val zoomDelta = if (isZoomUnlocked && prevSpan > 16f && currSpan > 16f) {
                                        val ratio = (currSpan / prevSpan).coerceIn(0.86f, 1.16f)
                                        if (kotlin.math.abs(ratio - 1f) > 0.004f) {
                                            hadActiveZoom = true
                                        }
                                        ratio
                                    } else {
                                        1f
                                    }

                                    val vp = viewportState.value
                                    val newZoom = (vp.zoom * zoomDelta)
                                        .coerceIn(PageMetrics.MIN_ZOOM, PageMetrics.MAX_ZOOM)

                                    val worldXBefore = vp.screenToWorldX(prevCentroid.x)
                                    val worldYBefore = vp.screenToWorldY(prevCentroid.y)

                                    val newEffectiveScale = vp.baseScale * newZoom
                                    val newCenterOffsetX =
                                        (vp.viewportWidthPx - PageMetrics.PAGE_WIDTH * newEffectiveScale) * 0.5f

                                    val desiredOffsetX = currCentroid.x - worldXBefore * newEffectiveScale
                                    val desiredOffsetY = currCentroid.y - worldYBefore * newEffectiveScale

                                    val newPanX = desiredOffsetX - newCenterOffsetX
                                    val newScrollY = PageMetrics.TOP_MARGIN_WORLD * vp.baseScale - desiredOffsetY

                                    viewportState.value = vp.copy(
                                        zoom = newZoom,
                                        panXPx = newPanX,
                                        scrollYPx = newScrollY,
                                    ).clamped(latestPages.size)

                                    if (!hadActiveZoom) {
                                        velocityTracker.addPosition(
                                            continuous.first().uptimeMillis,
                                            currCentroid,
                                        )
                                        val v = velocityTracker.calculateVelocity()
                                        pendingFlingVelocity = Offset(v.x, v.y)
                                    } else {
                                        pendingFlingVelocity = Offset.Zero
                                    }
                                }

                                event.changes.forEach { it.consume() }
                            } else if (inTwoFingerGesture && pressed.size == 1) {
                                // Freeze camera cleanly when 1 of 2 fingers lifts first to prevent centroid jump
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                },
        )
    }
}

private fun averagePosition(
    changes: List<PointerInputChange>,
    useCurrent: Boolean,
): Offset {
    var sumX = 0f
    var sumY = 0f
    for (i in changes.indices) {
        val pos = if (useCurrent) changes[i].position else changes[i].previousPosition
        sumX += pos.x
        sumY += pos.y
    }
    val inv = 1f / changes.size
    return Offset(sumX * inv, sumY * inv)
}

private fun averageSpread(
    changes: List<PointerInputChange>,
    centroid: Offset,
    useCurrent: Boolean,
): Float {
    var sumDist = 0f
    for (i in changes.indices) {
        val pos = if (useCurrent) changes[i].position else changes[i].previousPosition
        sumDist += hypot(pos.x - centroid.x, pos.y - centroid.y)
    }
    return sumDist / changes.size
}
