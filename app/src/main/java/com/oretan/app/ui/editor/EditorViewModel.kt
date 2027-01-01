package com.oretan.app.ui.editor

import android.content.Context
import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.ink.brush.Brush
import androidx.ink.geometry.AffineTransform
import androidx.ink.geometry.Intersection.intersects
import androidx.ink.geometry.MutableParallelogram
import androidx.ink.geometry.MutableSegment
import androidx.ink.geometry.MutableVec
import androidx.ink.strokes.Stroke
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.oretan.app.data.NoteDocument
import com.oretan.app.data.NoteImageItem
import com.oretan.app.data.NotePage
import com.oretan.app.data.NoteRepository
import com.oretan.app.data.NoteTextItem
import com.oretan.app.data.PaperStyle
import com.oretan.app.ink.InkExporter
import com.oretan.app.ink.PageMetrics
import com.oretan.app.ink.PageTextRenderer
import com.oretan.app.ink.ToolConfig
import com.oretan.app.ink.ToolMode
import com.oretan.app.ink.strokeIntersectsRect
import com.oretan.app.ink.translateStroke
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.abs

data class BlockSelectionState(
    val pageIndex: Int,
    val strokeIndices: Set<Int>,
    val textIds: Set<String>,
    val boundsLeft: Float,
    val boundsTop: Float,
    val boundsRight: Float,
    val boundsBottom: Float,
) {
    val isEmpty: Boolean
        get() = strokeIndices.isEmpty() && textIds.isEmpty()
}

data class EditorUiState(
    val isLoading: Boolean = true,
    val documentId: Long = 0L,
    val title: String = "Kertas Kosong",
    val pages: List<NotePage> = listOf(NotePage()),
    val toolConfig: ToolConfig = ToolConfig(),
    val selectedImagePageIndex: Int? = null,
    val selectedImageId: String? = null,
    val blockSelection: BlockSelectionState? = null,
    val isInkHidden: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val isSaving: Boolean = false,
    val isExporting: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

sealed interface EditorEvent {
    data class ShowMessage(val message: String) : EditorEvent
    data class ScrollToPage(val pageIndex: Int) : EditorEvent
}

class EditorViewModel(
    private val noteId: Long,
    private val repository: NoteRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<EditorEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<EditorEvent> = _events.asSharedFlow()

    private val _activeBrush = MutableStateFlow(ToolConfig().buildActiveBrush())
    val activeBrush: StateFlow<Brush> = _activeBrush.asStateFlow()

    fun getCurrentBrush(): Brush = _activeBrush.value

    // Snapshot undo/redo stack (immutable Stroke objects make list snapshots very lightweight)
    private val history = mutableListOf<List<NotePage>>()
    private var historyIndex = -1
    private val maxHistorySize = 60

    // Per-drag eraser state so a single continuous drag becomes one clean Undo step
    private var prevEraseWorld: MutableVec? = null
    private var pagesBeforeEraseDrag: List<NotePage>? = null
    private var erasedDuringCurrentDrag = false

    private var autoSaveJob: Job? = null

    init {
        viewModelScope.launch {
            val loaded = repository.loadNote(noteId) ?: repository.createNewNote()
            history.clear()
            history.add(loaded.pages)
            historyIndex = 0
            _uiState.update {
                it.copy(
                    isLoading = false,
                    documentId = loaded.id,
                    title = loaded.title,
                    pages = loaded.pages,
                    createdAt = loaded.createdAt,
                    canUndo = false,
                    canRedo = false,
                )
            }
        }
    }

    private fun pushHistory(newPages: List<NotePage>, scheduleSave: Boolean = true) {
        if (historyIndex < history.size - 1) {
            history.subList(historyIndex + 1, history.size).clear()
        }
        history.add(newPages)
        historyIndex++
        while (history.size > maxHistorySize) {
            history.removeAt(0)
            historyIndex--
        }
        _uiState.update {
            it.copy(
                pages = newPages,
                canUndo = historyIndex > 0,
                canRedo = historyIndex < history.size - 1,
            )
        }
        if (scheduleSave) {
            scheduleAutoSave()
        }
    }

    fun onStrokesAdded(localizedStrokes: List<Pair<Int, Stroke>>) {
        if (localizedStrokes.isEmpty()) return
        val currentPages = _uiState.value.pages.toMutableList()
        if (currentPages.isEmpty()) return

        var changed = false
        for ((pageIndex, stroke) in localizedStrokes) {
            if (pageIndex in currentPages.indices) {
                val target = currentPages[pageIndex]
                currentPages[pageIndex] = target.copy(strokes = target.strokes + stroke)
                changed = true
            }
        }
        if (changed) {
            pushHistory(currentPages.toList())
        }
    }

    fun undo() {
        if (historyIndex <= 0) return
        historyIndex--
        val snapshot = history[historyIndex]
        _uiState.update {
            it.copy(
                pages = snapshot,
                selectedImagePageIndex = null,
                selectedImageId = null,
                blockSelection = null,
                canUndo = historyIndex > 0,
                canRedo = historyIndex < history.size - 1,
            )
        }
        scheduleAutoSave()
    }

    fun redo() {
        if (historyIndex >= history.size - 1) return
        historyIndex++
        val snapshot = history[historyIndex]
        _uiState.update {
            it.copy(
                pages = snapshot,
                selectedImagePageIndex = null,
                selectedImageId = null,
                blockSelection = null,
                canUndo = historyIndex > 0,
                canRedo = historyIndex < history.size - 1,
            )
        }
        scheduleAutoSave()
    }

    fun selectTool(mode: ToolMode) {
        _uiState.update { state ->
            val updated = state.toolConfig.copy(activeTool = mode)
            _activeBrush.value = updated.buildActiveBrush()
            state.copy(
                toolConfig = updated,
                selectedImagePageIndex = null,
                selectedImageId = null,
                blockSelection = null,
                isInkHidden = false, // Automatically show ink when picking a drawing tool
            )
        }
    }

    fun setPenColor(color: Color) {
        _uiState.update { state ->
            val updated = state.toolConfig.copy(activeTool = ToolMode.PEN, penColor = color)
            _activeBrush.value = updated.buildActiveBrush()
            state.copy(toolConfig = updated, isInkHidden = false)
        }
    }

    fun setPenSize(size: Float) {
        _uiState.update { state ->
            val updated = state.toolConfig.copy(activeTool = ToolMode.PEN, penSize = size)
            _activeBrush.value = updated.buildActiveBrush()
            state.copy(toolConfig = updated)
        }
    }

    fun setHighlighterColor(color: Color) {
        _uiState.update { state ->
            val updated = state.toolConfig.copy(
                activeTool = ToolMode.HIGHLIGHTER,
                highlighterColor = color,
            )
            _activeBrush.value = updated.buildActiveBrush()
            state.copy(toolConfig = updated, isInkHidden = false)
        }
    }

    fun setHighlighterSize(size: Float) {
        _uiState.update { state ->
            val updated = state.toolConfig.copy(
                activeTool = ToolMode.HIGHLIGHTER,
                highlighterSize = size,
            )
            _activeBrush.value = updated.buildActiveBrush()
            state.copy(toolConfig = updated)
        }
    }

    fun setEraserRadius(radius: Float) {
        _uiState.update { state ->
            state.copy(
                toolConfig = state.toolConfig.copy(
                    activeTool = ToolMode.ERASER,
                    eraserRadius = radius,
                ),
            )
        }
    }

    fun toggleInkVisibility() {
        _uiState.update { it.copy(isInkHidden = !it.isInkHidden) }
    }

    fun startErase(worldX: Float, worldY: Float) {
        prevEraseWorld = MutableVec(worldX, worldY)
        pagesBeforeEraseDrag = _uiState.value.pages
        erasedDuringCurrentDrag = false
        eraseAt(worldX, worldY)
    }

    fun eraseAt(worldX: Float, worldY: Float) {
        val prev = prevEraseWorld ?: MutableVec(worldX, worldY)
        val curr = MutableVec(worldX, worldY)
        prevEraseWorld = curr

        val padding = _uiState.value.toolConfig.eraserRadius
        val currentPages = _uiState.value.pages
        var anyChanged = false

        val updatedPages = currentPages.mapIndexed { pageIndex, page ->
            if (page.strokes.isEmpty()) return@mapIndexed page

            val pageTop = PageMetrics.pageTopWorld(pageIndex)
            val pageBottom = pageTop + PageMetrics.PAGE_HEIGHT
            val minY = minOf(prev.y, curr.y) - padding
            val maxY = maxOf(prev.y, curr.y) + padding
            if (maxY < pageTop || minY > pageBottom) {
                return@mapIndexed page
            }

            val localSegment = MutableSegment(
                MutableVec(prev.x, prev.y - pageTop),
                MutableVec(curr.x, curr.y - pageTop),
            )
            val eraserBox = MutableParallelogram()
                .populateFromSegmentAndPadding(localSegment, padding)

            val remaining = page.strokes.filterNot { stroke ->
                stroke.shape.intersects(eraserBox, AffineTransform.IDENTITY)
            }
            if (remaining.size != page.strokes.size) {
                anyChanged = true
                page.copy(strokes = remaining)
            } else {
                page
            }
        }

        if (anyChanged) {
            erasedDuringCurrentDrag = true
            _uiState.update { it.copy(pages = updatedPages) }
        }
    }

    fun endErase() {
        prevEraseWorld = null
        if (erasedDuringCurrentDrag) {
            // Commit the entire drag as a single Undo snapshot
            pushHistory(_uiState.value.pages)
        }
        pagesBeforeEraseDrag = null
        erasedDuringCurrentDrag = false
    }

    fun addBlankPage(afterPageIndex: Int? = null, style: PaperStyle? = null) {
        val currentPages = _uiState.value.pages
        val insertIndex = if (afterPageIndex != null && afterPageIndex in currentPages.indices) {
            afterPageIndex + 1
        } else {
            currentPages.size
        }
        val referencePage = currentPages.getOrNull((insertIndex - 1).coerceAtLeast(0))
        val targetStyle = style
            ?: if (referencePage != null && !referencePage.isPdfPage) referencePage.paperStyle else PaperStyle.BLANK

        val newPages = currentPages.toMutableList().apply {
            add(insertIndex, NotePage(paperStyle = targetStyle))
        }
        pushHistory(newPages)
        _events.tryEmit(EditorEvent.ScrollToPage(insertIndex))
        _events.tryEmit(EditorEvent.ShowMessage("Halaman kosong ditambahkan (Hal. ${insertIndex + 1})"))
    }

    fun importPdfPages(uri: Uri, afterPageIndex: Int) {
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            runCatching {
                repository.importPdfPages(uri)
            }.onSuccess { importedPages ->
                val currentPages = _uiState.value.pages
                val insertIndex = (afterPageIndex + 1).coerceIn(0, currentPages.size)
                val newPages = currentPages.toMutableList().apply {
                    addAll(insertIndex, importedPages)
                }
                pushHistory(newPages)
                _events.tryEmit(EditorEvent.ScrollToPage(insertIndex))
                _events.tryEmit(
                    EditorEvent.ShowMessage("${importedPages.size} halaman PDF disisipkan"),
                )
            }.onFailure { err ->
                _events.tryEmit(
                    EditorEvent.ShowMessage(err.message ?: "Gagal menyisipkan file PDF"),
                )
            }
            _uiState.update { it.copy(isSaving = false) }
        }
    }

    fun setPagePaperStyle(pageIndex: Int, style: PaperStyle, applyToAll: Boolean = false) {
        val currentPages = _uiState.value.pages
        if (currentPages.isEmpty()) return
        val newPages = if (applyToAll) {
            currentPages.map { it.copy(paperStyle = style) }
        } else {
            currentPages.mapIndexed { idx, page ->
                if (idx == pageIndex) page.copy(paperStyle = style) else page
            }
        }
        pushHistory(newPages)
    }

    fun setTextColor(color: Color) {
        _uiState.update { state ->
            state.copy(
                toolConfig = state.toolConfig.copy(
                    activeTool = ToolMode.TEXT,
                    textColor = color,
                ),
                isInkHidden = false,
            )
        }
    }

    fun setTextSize(size: Float) {
        _uiState.update { state ->
            state.copy(
                toolConfig = state.toolConfig.copy(
                    activeTool = ToolMode.TEXT,
                    textSize = size,
                ),
            )
        }
    }

    fun setTextBold(isBold: Boolean) {
        _uiState.update { state ->
            state.copy(
                toolConfig = state.toolConfig.copy(
                    activeTool = ToolMode.TEXT,
                    textBold = isBold,
                ),
            )
        }
    }

    fun addTextItem(
        pageIndex: Int,
        text: String,
        x: Float,
        y: Float,
        color: Color,
        fontSize: Float,
        isBold: Boolean,
    ) {
        val trimmed = text.trimEnd()
        if (trimmed.isBlank()) return
        val currentPages = _uiState.value.pages
        if (pageIndex !in currentPages.indices) return

        val clampedX = x.coerceIn(24f, PageMetrics.PAGE_WIDTH - 140f)
        val clampedY = y.coerceIn(24f, PageMetrics.PAGE_HEIGHT - 60f)
        val newItem = NoteTextItem(
            text = trimmed,
            x = clampedX,
            y = clampedY,
            fontSize = fontSize.coerceIn(16f, 72f),
            colorArgb = color.toArgb(),
            isBold = isBold,
        )
        val newPages = currentPages.mapIndexed { idx, page ->
            if (idx == pageIndex) page.copy(texts = page.texts + newItem) else page
        }
        pushHistory(newPages)
    }

    fun updateTextItem(
        pageIndex: Int,
        itemId: String,
        newText: String,
        color: Color,
        fontSize: Float,
        isBold: Boolean,
    ) {
        val trimmed = newText.trimEnd()
        if (trimmed.isBlank()) {
            deleteTextItem(pageIndex, itemId)
            return
        }
        val currentPages = _uiState.value.pages
        if (pageIndex !in currentPages.indices) return
        val newPages = currentPages.mapIndexed { idx, page ->
            if (idx == pageIndex) {
                page.copy(
                    texts = page.texts.map { item ->
                        if (item.id == itemId) {
                            item.copy(
                                text = trimmed,
                                colorArgb = color.toArgb(),
                                fontSize = fontSize.coerceIn(16f, 72f),
                                isBold = isBold,
                            )
                        } else {
                            item
                        }
                    },
                )
            } else {
                page
            }
        }
        pushHistory(newPages)
    }

    fun deleteTextItem(pageIndex: Int, itemId: String) {
        val currentPages = _uiState.value.pages
        if (pageIndex !in currentPages.indices) return
        val targetPage = currentPages[pageIndex]
        val remaining = targetPage.texts.filterNot { it.id == itemId }
        if (remaining.size == targetPage.texts.size) return
        val newPages = currentPages.mapIndexed { idx, page ->
            if (idx == pageIndex) page.copy(texts = remaining) else page
        }
        pushHistory(newPages)
    }

    private var movedTextDuringDrag = false

    fun moveTextItemLive(pageIndex: Int, itemId: String, newX: Float, newY: Float) {
        val currentPages = _uiState.value.pages
        if (pageIndex !in currentPages.indices) return
        val clampedX = newX.coerceIn(16f, PageMetrics.PAGE_WIDTH - 90f)
        val clampedY = newY.coerceIn(16f, PageMetrics.PAGE_HEIGHT - 44f)
        val updated = currentPages.mapIndexed { idx, page ->
            if (idx == pageIndex) {
                page.copy(
                    texts = page.texts.map { item ->
                        if (item.id == itemId) item.copy(x = clampedX, y = clampedY) else item
                    },
                )
            } else {
                page
            }
        }
        movedTextDuringDrag = true
        _uiState.update { it.copy(pages = updated) }
    }

    fun commitTextMove() {
        if (movedTextDuringDrag) {
            movedTextDuringDrag = false
            pushHistory(_uiState.value.pages)
        }
    }

    private var transformedImageDuringDrag = false

    fun insertImage(
        uri: Uri,
        targetPageIndex: Int,
        visibleCenterYCanonical: Float,
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            runCatching {
                repository.importImage(uri)
            }.onSuccess { imported ->
                val currentPages = _uiState.value.pages
                val pageIdx = targetPageIndex.coerceIn(0, currentPages.lastIndex.coerceAtLeast(0))
                if (pageIdx in currentPages.indices) {
                    val aspect = imported.pixelHeight.toFloat() / imported.pixelWidth.coerceAtLeast(1)
                    // Default ~46% page width on the left side so user has immediate room beside it to answer
                    var boxW = 460f
                    var boxH = boxW * aspect
                    if (boxH > 760f) {
                        boxH = 760f
                        boxW = (boxH / aspect).coerceIn(140f, 820f)
                    }
                    val startX = 36f
                    val startY = (visibleCenterYCanonical - boxH * 0.5f)
                        .coerceIn(36f, (PageMetrics.PAGE_HEIGHT - boxH - 36f).coerceAtLeast(36f))

                    val newItem = NoteImageItem(
                        filePath = imported.filePath,
                        x = startX,
                        y = startY,
                        width = boxW,
                        height = boxH,
                    )
                    val newPages = currentPages.mapIndexed { idx, page ->
                        if (idx == pageIdx) page.copy(images = page.images + newItem) else page
                    }
                    pushHistory(newPages)
                    _uiState.update {
                        it.copy(
                            selectedImagePageIndex = pageIdx,
                            selectedImageId = newItem.id,
                            blockSelection = null,
                            isInkHidden = false,
                        )
                    }
                    _events.tryEmit(
                        EditorEvent.ShowMessage("Tahan lama gambar kapan saja untuk geser, ubah ukuran, atau crop"),
                    )
                }
            }.onFailure { err ->
                _events.tryEmit(
                    EditorEvent.ShowMessage(err.message ?: "Gagal menyisipkan gambar"),
                )
            }
            _uiState.update { it.copy(isSaving = false) }
        }
    }

    fun selectImage(pageIndex: Int, itemId: String) {
        _uiState.update {
            it.copy(
                selectedImagePageIndex = pageIndex,
                selectedImageId = itemId,
                blockSelection = null,
            )
        }
    }

    fun clearImageSelection() {
        if (_uiState.value.selectedImageId != null) {
            _uiState.update {
                it.copy(
                    selectedImagePageIndex = null,
                    selectedImageId = null,
                )
            }
        }
    }

    fun transformImageLive(
        pageIndex: Int,
        itemId: String,
        newX: Float,
        newY: Float,
        newWidth: Float,
        newHeight: Float,
    ) {
        val currentPages = _uiState.value.pages
        if (pageIndex !in currentPages.indices) return
        val safeW = newWidth.coerceIn(90f, PageMetrics.PAGE_WIDTH - 24f)
        val safeH = newHeight.coerceIn(70f, PageMetrics.PAGE_HEIGHT - 24f)
        val safeX = newX.coerceIn(8f, (PageMetrics.PAGE_WIDTH - safeW - 8f).coerceAtLeast(8f))
        val safeY = newY.coerceIn(8f, (PageMetrics.PAGE_HEIGHT - safeH - 8f).coerceAtLeast(8f))

        val updated = currentPages.mapIndexed { idx, page ->
            if (idx == pageIndex) {
                page.copy(
                    images = page.images.map { img ->
                        if (img.id == itemId) {
                            img.copy(x = safeX, y = safeY, width = safeW, height = safeH)
                        } else {
                            img
                        }
                    },
                )
            } else {
                page
            }
        }
        transformedImageDuringDrag = true
        _uiState.update { it.copy(pages = updated) }
    }

    fun commitImageTransform() {
        if (transformedImageDuringDrag) {
            transformedImageDuringDrag = false
            pushHistory(_uiState.value.pages)
        }
    }

    fun deleteSelectedImage() {
        val pageIdx = _uiState.value.selectedImagePageIndex ?: return
        val itemId = _uiState.value.selectedImageId ?: return
        val currentPages = _uiState.value.pages
        if (pageIdx !in currentPages.indices) return
        val target = currentPages[pageIdx]
        val remaining = target.images.filterNot { it.id == itemId }
        if (remaining.size == target.images.size) return

        val newPages = currentPages.mapIndexed { idx, page ->
            if (idx == pageIdx) page.copy(images = remaining) else page
        }
        _uiState.update {
            it.copy(
                selectedImagePageIndex = null,
                selectedImageId = null,
            )
        }
        pushHistory(newPages)
    }

    fun selectFirstImageOnPage(pageIndex: Int) {
        val page = _uiState.value.pages.getOrNull(pageIndex) ?: return
        val target = page.images.lastOrNull() ?: return
        _uiState.update {
            it.copy(
                selectedImagePageIndex = pageIndex,
                selectedImageId = target.id,
            )
        }
    }

    fun cropSelectedImage(
        cropLeft: Float,
        cropTop: Float,
        cropRight: Float,
        cropBottom: Float,
        imagePixelWidth: Int,
        imagePixelHeight: Int,
    ) {
        val pageIdx = _uiState.value.selectedImagePageIndex ?: return
        val itemId = _uiState.value.selectedImageId ?: return
        val currentPages = _uiState.value.pages
        if (pageIdx !in currentPages.indices) return
        val targetImg = currentPages[pageIdx].images.firstOrNull { it.id == itemId } ?: return

        val cl = cropLeft.coerceIn(0f, 0.92f)
        val ct = cropTop.coerceIn(0f, 0.92f)
        val cr = cropRight.coerceIn((cl + 0.06f).coerceAtMost(1f), 1f)
        val cb = cropBottom.coerceIn((ct + 0.06f).coerceAtMost(1f), 1f)

        val rawW = imagePixelWidth.coerceAtLeast(1).toFloat()
        val rawH = imagePixelHeight.coerceAtLeast(1).toFloat()
        val oldCropW = (targetImg.cropRight - targetImg.cropLeft).coerceAtLeast(0.05f)
        val newCropPixelW = ((cr - cl) * rawW).coerceAtLeast(1f)
        val newCropPixelH = ((cb - ct) * rawH).coerceAtLeast(1f)
        val newAspect = (newCropPixelH / newCropPixelW).coerceIn(0.10f, 6.0f)

        // Preserve comfortable visual text scale after cropping margins away
        val oldPixelsPerCanonical = ((oldCropW * rawW) / targetImg.width.coerceAtLeast(1f)).coerceAtLeast(0.1f)
        var newW = (newCropPixelW / oldPixelsPerCanonical)
            .coerceIn(minOf(targetImg.width, 220f).coerceAtLeast(120f), PageMetrics.PAGE_WIDTH - 48f)
        var newH = newW * newAspect
        if (newH > 820f) {
            newH = 820f
            newW = (newH / newAspect).coerceIn(100f, PageMetrics.PAGE_WIDTH - 48f)
        }
        val safeX = targetImg.x.coerceIn(8f, (PageMetrics.PAGE_WIDTH - newW - 8f).coerceAtLeast(8f))
        val safeY = targetImg.y.coerceIn(8f, (PageMetrics.PAGE_HEIGHT - newH - 8f).coerceAtLeast(8f))

        val newPages = currentPages.mapIndexed { idx, page ->
            if (idx == pageIdx) {
                page.copy(
                    images = page.images.map { img ->
                        if (img.id == itemId) {
                            img.copy(
                                x = safeX,
                                y = safeY,
                                width = newW,
                                height = newH,
                                cropLeft = cl,
                                cropTop = ct,
                                cropRight = cr,
                                cropBottom = cb,
                            )
                        } else {
                            img
                        }
                    },
                )
            } else {
                page
            }
        }
        pushHistory(newPages)
    }

    fun selectBlockInRect(
        pageIndex: Int,
        rectLeft: Float,
        rectTop: Float,
        rectRight: Float,
        rectBottom: Float,
    ) {
        val page = _uiState.value.pages.getOrNull(pageIndex) ?: return
        val minX = minOf(rectLeft, rectRight)
        val maxX = maxOf(rectLeft, rectRight)
        val minY = minOf(rectTop, rectBottom)
        val maxY = maxOf(rectTop, rectBottom)

        // Ignore accidental tiny taps without dragging out a block
        if (maxX - minX < 10f && maxY - minY < 10f) {
            clearBlockSelection()
            return
        }

        val hitStrokeIndices = LinkedHashSet<Int>()
        val hitTextIds = LinkedHashSet<String>()
        var unionL = Float.POSITIVE_INFINITY
        var unionT = Float.POSITIVE_INFINITY
        var unionR = Float.NEGATIVE_INFINITY
        var unionB = Float.NEGATIVE_INFINITY

        page.strokes.forEachIndexed { idx, stroke ->
            if (strokeIntersectsRect(stroke, minX, minY, maxX, maxY)) {
                hitStrokeIndices.add(idx)
                val b = stroke.shape.computeBoundingBox()
                if (b != null) {
                    unionL = minOf(unionL, b.xMin)
                    unionT = minOf(unionT, b.yMin)
                    unionR = maxOf(unionR, b.xMax)
                    unionB = maxOf(unionB, b.yMax)
                }
            }
        }

        page.texts.forEach { textItem ->
            val tb = PageTextRenderer.measureTextBounds(textItem, padding = 4f)
            val overlaps = tb.right >= minX && tb.left <= maxX && tb.bottom >= minY && tb.top <= maxY
            if (overlaps) {
                hitTextIds.add(textItem.id)
                unionL = minOf(unionL, tb.left)
                unionT = minOf(unionT, tb.top)
                unionR = maxOf(unionR, tb.right)
                unionB = maxOf(unionB, tb.bottom)
            }
        }

        if (hitStrokeIndices.isEmpty() && hitTextIds.isEmpty()) {
            clearBlockSelection()
            return
        }

        val pad = 12f
        val safeL = if (unionL.isFinite()) (unionL - pad).coerceIn(0f, PageMetrics.PAGE_WIDTH) else minX
        val safeT = if (unionT.isFinite()) (unionT - pad).coerceIn(0f, PageMetrics.PAGE_HEIGHT) else minY
        val safeR = if (unionR.isFinite()) (unionR + pad).coerceIn(safeL + 24f, PageMetrics.PAGE_WIDTH) else maxX
        val safeB = if (unionB.isFinite()) (unionB + pad).coerceIn(safeT + 24f, PageMetrics.PAGE_HEIGHT) else maxY

        _uiState.update {
            it.copy(
                selectedImagePageIndex = null,
                selectedImageId = null,
                blockSelection = BlockSelectionState(
                    pageIndex = pageIndex,
                    strokeIndices = hitStrokeIndices,
                    textIds = hitTextIds,
                    boundsLeft = safeL,
                    boundsTop = safeT,
                    boundsRight = safeR,
                    boundsBottom = safeB,
                ),
            )
        }
    }

    fun clearBlockSelection() {
        if (_uiState.value.blockSelection != null) {
            _uiState.update { it.copy(blockSelection = null) }
        }
    }

    fun commitBlockMove(dx: Float, dy: Float) {
        val sel = _uiState.value.blockSelection ?: return
        if (abs(dx) < 0.5f && abs(dy) < 0.5f) return
        val currentPages = _uiState.value.pages
        if (sel.pageIndex !in currentPages.indices) return

        val clampedDx = dx.coerceIn(
            -sel.boundsLeft + 4f,
            (PageMetrics.PAGE_WIDTH - sel.boundsRight - 4f).coerceAtLeast(-sel.boundsLeft + 4f),
        )
        val clampedDy = dy.coerceIn(
            -sel.boundsTop + 4f,
            (PageMetrics.PAGE_HEIGHT - sel.boundsBottom - 4f).coerceAtLeast(-sel.boundsTop + 4f),
        )
        if (abs(clampedDx) < 0.5f && abs(clampedDy) < 0.5f) return

        val newPages = currentPages.mapIndexed { idx, page ->
            if (idx != sel.pageIndex) return@mapIndexed page
            val movedStrokes = page.strokes.mapIndexed { sIdx, stroke ->
                if (sIdx in sel.strokeIndices) {
                    translateStroke(stroke, clampedDx, clampedDy)
                } else {
                    stroke
                }
            }
            val movedTexts = page.texts.map { textItem ->
                if (textItem.id in sel.textIds) {
                    textItem.copy(
                        x = (textItem.x + clampedDx).coerceIn(8f, PageMetrics.PAGE_WIDTH - 48f),
                        y = (textItem.y + clampedDy).coerceIn(8f, PageMetrics.PAGE_HEIGHT - 32f),
                    )
                } else {
                    textItem
                }
            }
            page.copy(strokes = movedStrokes, texts = movedTexts)
        }

        _uiState.update {
            it.copy(
                blockSelection = sel.copy(
                    boundsLeft = (sel.boundsLeft + clampedDx).coerceIn(0f, PageMetrics.PAGE_WIDTH),
                    boundsTop = (sel.boundsTop + clampedDy).coerceIn(0f, PageMetrics.PAGE_HEIGHT),
                    boundsRight = (sel.boundsRight + clampedDx).coerceIn(0f, PageMetrics.PAGE_WIDTH),
                    boundsBottom = (sel.boundsBottom + clampedDy).coerceIn(0f, PageMetrics.PAGE_HEIGHT),
                ),
            )
        }
        pushHistory(newPages)
    }

    fun deleteBlockSelection() {
        val sel = _uiState.value.blockSelection ?: return
        val currentPages = _uiState.value.pages
        if (sel.pageIndex !in currentPages.indices) return

        val newPages = currentPages.mapIndexed { idx, page ->
            if (idx != sel.pageIndex) return@mapIndexed page
            val remainingStrokes = page.strokes.filterIndexed { sIdx, _ -> sIdx !in sel.strokeIndices }
            val remainingTexts = page.texts.filterNot { it.id in sel.textIds }
            page.copy(strokes = remainingStrokes, texts = remainingTexts)
        }
        _uiState.update { it.copy(blockSelection = null) }
        pushHistory(newPages)
    }

    fun clearPage(pageIndex: Int) {
        val currentPages = _uiState.value.pages
        if (pageIndex !in currentPages.indices) return
        val target = currentPages[pageIndex]
        if (target.strokes.isEmpty() && target.texts.isEmpty() && target.images.isEmpty()) return
        val newPages = currentPages.mapIndexed { idx, page ->
            if (idx == pageIndex) {
                page.copy(strokes = emptyList(), texts = emptyList(), images = emptyList())
            } else {
                page
            }
        }
        _uiState.update {
            it.copy(
                selectedImagePageIndex = null,
                selectedImageId = null,
                blockSelection = null,
            )
        }
        pushHistory(newPages)
        _events.tryEmit(EditorEvent.ShowMessage("Halaman ${pageIndex + 1} dibersihkan"))
    }

    fun deletePage(pageIndex: Int) {
        val currentPages = _uiState.value.pages
        if (currentPages.size <= 1 || pageIndex !in currentPages.indices) {
            _events.tryEmit(EditorEvent.ShowMessage("Minimal harus ada 1 halaman"))
            return
        }
        val newPages = currentPages.toMutableList().apply { removeAt(pageIndex) }
        _uiState.update {
            it.copy(
                selectedImagePageIndex = null,
                selectedImageId = null,
                blockSelection = null,
            )
        }
        pushHistory(newPages)
        _events.tryEmit(EditorEvent.ShowMessage("Halaman ${pageIndex + 1} dihapus"))
    }

    fun renameDocument(newTitle: String) {
        val cleaned = newTitle.trim().ifBlank { "Kertas Kosong" }
        _uiState.update { it.copy(title = cleaned) }
        saveNow(showToast = false)
    }

    private fun currentDocumentSnapshot(): NoteDocument {
        val s = _uiState.value
        return NoteDocument(
            id = s.documentId,
            title = s.title,
            pages = s.pages,
            createdAt = s.createdAt,
            updatedAt = System.currentTimeMillis(),
        )
    }

    private fun scheduleAutoSave() {
        autoSaveJob?.cancel()
        autoSaveJob = viewModelScope.launch {
            delay(500)
            persistCurrentDocument()
        }
    }

    fun saveNow(showToast: Boolean = true, onComplete: () -> Unit = {}) {
        autoSaveJob?.cancel()
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            persistCurrentDocument()
            _uiState.update { it.copy(isSaving = false) }
            if (showToast) {
                _events.tryEmit(EditorEvent.ShowMessage("Oretan tersimpan"))
            }
            onComplete()
        }
    }

    fun saveAsCopy() {
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            runCatching {
                repository.saveCopy(currentDocumentSnapshot())
            }.onSuccess { copy ->
                _events.tryEmit(EditorEvent.ShowMessage("Disimpan sebagai \"${copy.title}\""))
            }.onFailure {
                _events.tryEmit(EditorEvent.ShowMessage("Gagal menyimpan salinan"))
            }
            _uiState.update { it.copy(isSaving = false) }
        }
    }

    private suspend fun persistCurrentDocument() {
        val state = _uiState.value
        if (state.isLoading || state.documentId == 0L) return
        runCatching {
            repository.saveNote(currentDocumentSnapshot())
        }
    }

    fun exportPdf(context: Context) {
        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            runCatching {
                val doc = currentDocumentSnapshot()
                val uri = InkExporter.exportToPdf(
                    context = context,
                    document = doc,
                    includeInk = !_uiState.value.isInkHidden,
                )
                InkExporter.launchShareSheet(context, uri, "application/pdf", doc.title)
            }.onFailure {
                _events.tryEmit(EditorEvent.ShowMessage("Gagal mengekspor PDF"))
            }
            _uiState.update { it.copy(isExporting = false) }
        }
    }

    fun exportPng(context: Context, pageIndex: Int?) {
        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            runCatching {
                val doc = currentDocumentSnapshot()
                val uri = InkExporter.exportToPng(
                    context = context,
                    document = doc,
                    pageIndex = pageIndex,
                    includeInk = !_uiState.value.isInkHidden,
                )
                InkExporter.launchShareSheet(context, uri, "image/png", doc.title)
            }.onFailure {
                _events.tryEmit(EditorEvent.ShowMessage("Gagal mengekspor PNG"))
            }
            _uiState.update { it.copy(isExporting = false) }
        }
    }

    class Factory(
        private val noteId: Long,
        private val repository: NoteRepository,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return EditorViewModel(noteId, repository) as T
        }
    }
}
