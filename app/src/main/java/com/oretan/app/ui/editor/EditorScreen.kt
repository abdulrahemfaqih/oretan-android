package com.oretan.app.ui.editor

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.ZoomOutMap
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FormatBold
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oretan.app.data.NoteTextItem
import com.oretan.app.data.PaperStyle
import com.oretan.app.ink.BrushPalette
import com.oretan.app.ink.CanvasViewport
import com.oretan.app.ink.PageMetrics
import com.oretan.app.ink.ToolConfig
import com.oretan.app.ink.ToolMode
import com.oretan.app.ui.theme.OretanColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class ActivePopover {
    NONE,
    PEN,
    HIGHLIGHTER,
    TEXT,
    ERASER,
}

private sealed interface TextDialogRequest {
    data class Create(val pageIndex: Int, val pageX: Float, val pageY: Float) : TextDialogRequest
    data class Edit(val pageIndex: Int, val item: NoteTextItem) : TextDialogRequest
}

@Composable
fun EditorScreen(
    viewModel: EditorViewModel,
    onNavigateBack: () -> Unit,
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val activeBrush by viewModel.activeBrush.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val viewportState = remember { mutableStateOf(CanvasViewport()) }
    var activePopover by remember { mutableStateOf(ActivePopover.NONE) }
    var isToolbarVisible by remember { mutableStateOf(true) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showPaperStyleDialog by remember { mutableStateOf(false) }
    var showCropDialog by remember { mutableStateOf(false) }
    var textDialogRequest by remember { mutableStateOf<TextDialogRequest?>(null) }

    val handleExit = {
        when {
            uiState.selectedImageId != null -> viewModel.clearImageSelection()
            uiState.blockSelection != null -> viewModel.clearBlockSelection()
            else -> viewModel.saveNow(showToast = false) {
                onNavigateBack()
            }
        }
    }

    BackHandler(onBack = handleExit)

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is EditorEvent.ShowMessage -> {
                    snackbarHostState.showSnackbar(event.message)
                }
                is EditorEvent.ScrollToPage -> {
                    val vp = viewportState.value
                    val targetWorldY = PageMetrics.pageTopWorld(event.pageIndex)
                    val targetScroll = (targetWorldY * vp.effectiveScale)
                        .coerceIn(0f, vp.maxScrollYPx(uiState.pages.size))
                    viewportState.value = vp.copy(scrollYPx = targetScroll).clamped(uiState.pages.size)
                }
            }
        }
    }

    // Derived discrete states only recompose when crossing page boundary or zoom threshold (NOT per pixel!)
    val pageCountState by rememberUpdatedState(uiState.pages.size)
    val currentPageIndex by remember {
        derivedStateOf { viewportState.value.currentVisiblePageIndex(pageCountState) }
    }
    val isZoomed by remember {
        derivedStateOf { viewportState.value.zoom > 1.04f }
    }
    val currentPage = uiState.pages.getOrNull(currentPageIndex)
    val isCurrentPagePdf = currentPage?.isPdfPage == true

    val pdfInsertLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.importPdfPages(uri, afterPageIndex = currentPageIndex)
        }
    }

    val imageInsertLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            activePopover = ActivePopover.NONE
            val vp = viewportState.value
            val pageTop = PageMetrics.pageTopWorld(currentPageIndex)
            val midWorldY = if (vp.viewportHeightPx > 0f) {
                vp.screenToWorldY(vp.viewportHeightPx * 0.44f)
            } else {
                pageTop + PageMetrics.PAGE_HEIGHT * 0.35f
            }
            val visibleCenterY = (midWorldY - pageTop)
                .coerceIn(120f, PageMetrics.PAGE_HEIGHT - 120f)
            viewModel.insertImage(
                uri = uri,
                targetPageIndex = currentPageIndex,
                visibleCenterYCanonical = visibleCenterY,
            )
        }
    }

    Scaffold(
        containerColor = OretanColors.CanvasBackdrop,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(bottom = if (isToolbarVisible) 86.dp else 18.dp),
            )
        },
        topBar = {
            EditorTopBar(
                title = uiState.title,
                isSaving = uiState.isSaving || uiState.isExporting,
                isZoomed = isZoomed,
                isCurrentPagePdf = isCurrentPagePdf,
                isInkHidden = uiState.isInkHidden,
                onBackClick = {
                    viewModel.saveNow(showToast = false) {
                        onNavigateBack()
                    }
                },
                onTitleClick = { showRenameDialog = true },
                onSaveClick = { viewModel.saveNow(showToast = true) },
                showMenu = showOverflowMenu,
                onMenuToggle = { showOverflowMenu = it },
                canDeletePage = uiState.pages.size > 1,
                onAddBlankPage = {
                    showOverflowMenu = false
                    viewModel.addBlankPage(afterPageIndex = currentPageIndex)
                },
                onInsertPdfClick = {
                    showOverflowMenu = false
                    pdfInsertLauncher.launch(arrayOf("application/pdf"))
                },
                onInsertImageClick = {
                    showOverflowMenu = false
                    imageInsertLauncher.launch("image/*")
                },
                onToggleInkVisibility = {
                    showOverflowMenu = false
                    viewModel.toggleInkVisibility()
                },
                onResetZoom = {
                    showOverflowMenu = false
                    viewportState.value = viewportState.value.copy(zoom = 1f, panXPx = 0f)
                        .clamped(uiState.pages.size)
                },
                onPaperStyleClick = {
                    showOverflowMenu = false
                    showPaperStyleDialog = true
                },
                onSaveCopyClick = {
                    showOverflowMenu = false
                    viewModel.saveAsCopy()
                },
                onExportPdf = {
                    showOverflowMenu = false
                    viewModel.exportPdf(context)
                },
                onExportCurrentPagePng = {
                    showOverflowMenu = false
                    viewModel.exportPng(context, pageIndex = currentPageIndex)
                },
                onExportAllPng = {
                    showOverflowMenu = false
                    viewModel.exportPng(context, pageIndex = null)
                },
                onClearCurrentPage = {
                    showOverflowMenu = false
                    viewModel.clearPage(currentPageIndex)
                },
                onDeleteCurrentPage = {
                    showOverflowMenu = false
                    viewModel.deletePage(currentPageIndex)
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (uiState.isLoading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = OretanColors.PillLight)
                }
            } else {
                // Main multi-page Jetpack Ink canvas (zero-recomposition 120Hz pan/zoom/fling)
                MultiPageInkCanvas(
                    pages = uiState.pages,
                    viewportState = viewportState,
                    currentBrush = activeBrush,
                    onGetNextBrush = { viewModel.getCurrentBrush() },
                    isEraserMode = uiState.toolConfig.activeTool == ToolMode.ERASER,
                    isTextMode = uiState.toolConfig.activeTool == ToolMode.TEXT,
                    eraserRadiusWorld = uiState.toolConfig.eraserRadius,
                    isInkHidden = uiState.isInkHidden,
                    selectedImagePageIndex = uiState.selectedImagePageIndex,
                    selectedImageId = uiState.selectedImageId,
                    blockSelection = uiState.blockSelection,
                    onStrokesAdded = { viewModel.onStrokesAdded(it) },
                    onEraseStart = { x, y -> viewModel.startErase(x, y) },
                    onEraseMove = { x, y -> viewModel.eraseAt(x, y) },
                    onEraseEnd = { viewModel.endErase() },
                    onTapEmptyForText = { pageIdx, px, py ->
                        textDialogRequest = TextDialogRequest.Create(pageIdx, px, py)
                    },
                    onTapExistingText = { pageIdx, item ->
                        textDialogRequest = TextDialogRequest.Edit(pageIdx, item)
                    },
                    onMoveTextLive = { pageIdx, itemId, nx, ny ->
                        viewModel.moveTextItemLive(pageIdx, itemId, nx, ny)
                    },
                    onCommitTextMove = { viewModel.commitTextMove() },
                    onSelectImage = { pageIdx, itemId ->
                        activePopover = ActivePopover.NONE
                        viewModel.selectImage(pageIdx, itemId)
                    },
                    onClearImageSelection = { viewModel.clearImageSelection() },
                    onTransformImageLive = { pageIdx, itemId, nx, ny, nw, nh ->
                        viewModel.transformImageLive(pageIdx, itemId, nx, ny, nw, nh)
                    },
                    onCommitImageTransform = { viewModel.commitImageTransform() },
                    onSelectBlockInRect = { pageIdx, l, t, r, b ->
                        activePopover = ActivePopover.NONE
                        viewModel.selectBlockInRect(pageIdx, l, t, r, b)
                    },
                    onClearBlockSelection = { viewModel.clearBlockSelection() },
                    onCommitBlockMove = { dx, dy -> viewModel.commitBlockMove(dx, dy) },
                    onCanvasInteraction = {
                        if (activePopover != ActivePopover.NONE) {
                            activePopover = ActivePopover.NONE
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                val hasActiveSelection = uiState.selectedImageId != null || uiState.blockSelection != null

                // Right-edge white floating scroll handle (reads viewportState in placement phase only)
                RightEdgeScrollHandle(
                    viewportState = viewportState,
                    pageCount = uiState.pages.size,
                    isToolbarVisible = isToolbarVisible,
                    modifier = Modifier.fillMaxSize(),
                )

                // Compact floating action bar ONLY when an image is actively selected for move/resize/crop
                AnimatedVisibility(
                    visible = uiState.selectedImageId != null,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(
                            bottom = if (isToolbarVisible) 92.dp else 22.dp,
                            start = 16.dp,
                            end = 16.dp,
                        ),
                ) {
                    Surface(
                        color = OretanColors.SurfaceElevated,
                        shape = RoundedCornerShape(28.dp),
                        border = BorderStroke(1.dp, OretanColors.BorderSubtle),
                        shadowElevation = 8.dp,
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            TextButton(
                                onClick = { showCropDialog = true },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Crop,
                                    contentDescription = "Potong gambar",
                                    tint = OretanColors.TextPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Crop",
                                    color = OretanColors.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            TextButton(
                                onClick = { viewModel.deleteSelectedImage() },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Hapus gambar",
                                    tint = OretanColors.Danger,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Hapus",
                                    color = OretanColors.Danger,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            Surface(
                                onClick = { viewModel.clearImageSelection() },
                                color = OretanColors.PillLight,
                                shape = RoundedCornerShape(20.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "Selesai atur gambar",
                                        tint = OretanColors.PillLightText,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = "Selesai",
                                        color = OretanColors.PillLightText,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }
                }

                // Minimalist floating action bar (Hapus & Selesai) ONLY when a block of strokes/texts is selected
                AnimatedVisibility(
                    visible = uiState.blockSelection != null && uiState.selectedImageId == null,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(
                            bottom = if (isToolbarVisible) 92.dp else 22.dp,
                            start = 16.dp,
                            end = 16.dp,
                        ),
                ) {
                    Surface(
                        color = OretanColors.SurfaceElevated,
                        shape = RoundedCornerShape(28.dp),
                        border = BorderStroke(1.dp, OretanColors.BorderSubtle),
                        shadowElevation = 8.dp,
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            TextButton(
                                onClick = { viewModel.deleteBlockSelection() },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Hapus blok terpilih",
                                    tint = OretanColors.Danger,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Hapus",
                                    color = OretanColors.Danger,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            Surface(
                                onClick = { viewModel.clearBlockSelection() },
                                color = OretanColors.PillLight,
                                shape = RoundedCornerShape(20.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "Selesai seleksi blok",
                                        tint = OretanColors.PillLightText,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = "Selesai",
                                        color = OretanColors.PillLightText,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }
                }

                // Subtle small floating button in bottom-right corner when toolbar is hidden
                AnimatedVisibility(
                    visible = !isToolbarVisible && !hasActiveSelection,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(end = 14.dp, bottom = 18.dp),
                ) {
                    Surface(
                        onClick = { isToolbarVisible = true },
                        color = OretanColors.SurfaceElevated.copy(alpha = 0.84f),
                        shape = CircleShape,
                        border = BorderStroke(1.dp, OretanColors.BorderSubtle),
                        shadowElevation = 6.dp,
                        modifier = Modifier.size(42.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.Draw,
                                contentDescription = "Tampilkan toolbar",
                                tint = OretanColors.TextPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                // Quick "+ Kertas" floating button — inserts blank scratch sheet right after active page
                AnimatedVisibility(
                    visible = isToolbarVisible && !hasActiveSelection,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(end = 14.dp, bottom = 92.dp),
                ) {
                    Surface(
                        onClick = { viewModel.addBlankPage(afterPageIndex = currentPageIndex) },
                        color = OretanColors.SurfaceElevated,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, OretanColors.BorderSubtle),
                        shadowElevation = 6.dp,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "Tambah kertas kosong",
                                tint = OretanColors.TextPrimary,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }

                // Bottom floating dark pill toolbar + settings popover
                AnimatedVisibility(
                    visible = isToolbarVisible,
                    enter = fadeIn() + slideInVertically { it },
                    exit = fadeOut() + slideOutVertically { it },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 18.dp, start = 12.dp, end = 12.dp),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        AnimatedVisibility(
                            visible = activePopover != ActivePopover.NONE && !hasActiveSelection,
                            enter = fadeIn() + slideInVertically { it / 3 },
                            exit = fadeOut() + slideOutVertically { it / 3 },
                        ) {
                            ToolSettingsPopover(
                                popover = activePopover,
                                toolConfig = uiState.toolConfig,
                                showPaperPatternPicker = !isCurrentPagePdf,
                                currentPaperStyle = currentPage?.paperStyle ?: PaperStyle.BLANK,
                                onSelectPenColor = { viewModel.setPenColor(it) },
                                onSelectPenSize = { viewModel.setPenSize(it) },
                                onSelectHighlighterColor = { viewModel.setHighlighterColor(it) },
                                onSelectHighlighterSize = { viewModel.setHighlighterSize(it) },
                                onSelectTextColor = { viewModel.setTextColor(it) },
                                onSelectTextSize = { viewModel.setTextSize(it) },
                                onToggleTextBold = { viewModel.setTextBold(!uiState.toolConfig.textBold) },
                                onSelectEraserRadius = { viewModel.setEraserRadius(it) },
                                onSelectPaperStyle = { style ->
                                    viewModel.setPagePaperStyle(currentPageIndex, style)
                                },
                                onClearCurrentPage = {
                                    activePopover = ActivePopover.NONE
                                    viewModel.clearPage(currentPageIndex)
                                },
                                modifier = Modifier.padding(bottom = 10.dp),
                            )
                        }

                        FloatingInkToolbar(
                            toolConfig = uiState.toolConfig,
                            canUndo = uiState.canUndo,
                            canRedo = uiState.canRedo,
                            onPenClick = {
                                if (uiState.toolConfig.activeTool == ToolMode.PEN) {
                                    activePopover = if (activePopover == ActivePopover.PEN) {
                                        ActivePopover.NONE
                                    } else {
                                        ActivePopover.PEN
                                    }
                                } else {
                                    viewModel.selectTool(ToolMode.PEN)
                                    activePopover = ActivePopover.NONE
                                }
                            },
                            onHighlighterClick = {
                                if (uiState.toolConfig.activeTool == ToolMode.HIGHLIGHTER) {
                                    activePopover = if (activePopover == ActivePopover.HIGHLIGHTER) {
                                        ActivePopover.NONE
                                    } else {
                                        ActivePopover.HIGHLIGHTER
                                    }
                                } else {
                                    viewModel.selectTool(ToolMode.HIGHLIGHTER)
                                    activePopover = ActivePopover.NONE
                                }
                            },
                            onTextClick = {
                                if (uiState.toolConfig.activeTool == ToolMode.TEXT) {
                                    activePopover = if (activePopover == ActivePopover.TEXT) {
                                        ActivePopover.NONE
                                    } else {
                                        ActivePopover.TEXT
                                    }
                                } else {
                                    viewModel.selectTool(ToolMode.TEXT)
                                    activePopover = ActivePopover.NONE
                                }
                            },
                            onEraserClick = {
                                if (uiState.toolConfig.activeTool == ToolMode.ERASER) {
                                    activePopover = if (activePopover == ActivePopover.ERASER) {
                                        ActivePopover.NONE
                                    } else {
                                        ActivePopover.ERASER
                                    }
                                } else {
                                    viewModel.selectTool(ToolMode.ERASER)
                                    activePopover = ActivePopover.NONE
                                }
                            },
                            onUndoClick = {
                                activePopover = ActivePopover.NONE
                                viewModel.undo()
                            },
                            onRedoClick = {
                                activePopover = ActivePopover.NONE
                                viewModel.redo()
                            },
                            onHideToolbarClick = {
                                activePopover = ActivePopover.NONE
                                isToolbarVisible = false
                            },
                        )
                    }
                }
            }
        }
    }

    textDialogRequest?.let { req ->
        val isEditing = req is TextDialogRequest.Edit
        val initialText = if (req is TextDialogRequest.Edit) req.item.text else ""
        val initialColor = if (req is TextDialogRequest.Edit) {
            Color(req.item.colorArgb)
        } else {
            uiState.toolConfig.textColor
        }
        val initialSize = if (req is TextDialogRequest.Edit) {
            req.item.fontSize
        } else {
            uiState.toolConfig.textSize
        }
        val initialBold = if (req is TextDialogRequest.Edit) {
            req.item.isBold
        } else {
            uiState.toolConfig.textBold
        }

        TextEditorDialog(
            isEditing = isEditing,
            initialText = initialText,
            initialColor = initialColor,
            initialSize = initialSize,
            initialBold = initialBold,
            onDismiss = { textDialogRequest = null },
            onDelete = if (req is TextDialogRequest.Edit) {
                {
                    viewModel.deleteTextItem(req.pageIndex, req.item.id)
                    textDialogRequest = null
                }
            } else {
                null
            },
            onConfirm = { text, color, size, bold ->
                viewModel.setTextColor(color)
                viewModel.setTextSize(size)
                viewModel.setTextBold(bold)
                when (req) {
                    is TextDialogRequest.Create -> viewModel.addTextItem(
                        pageIndex = req.pageIndex,
                        text = text,
                        x = req.pageX,
                        y = req.pageY,
                        color = color,
                        fontSize = size,
                        isBold = bold,
                    )
                    is TextDialogRequest.Edit -> viewModel.updateTextItem(
                        pageIndex = req.pageIndex,
                        itemId = req.item.id,
                        newText = text,
                        color = color,
                        fontSize = size,
                        isBold = bold,
                    )
                }
                textDialogRequest = null
            },
        )
    }

    if (showRenameDialog) {
        RenameNoteDialog(
            currentTitle = uiState.title,
            onDismiss = { showRenameDialog = false },
            onConfirm = { newTitle ->
                showRenameDialog = false
                viewModel.renameDocument(newTitle)
            },
        )
    }

    if (showPaperStyleDialog) {
        PaperStyleDialog(
            currentStyle = uiState.pages.getOrNull(currentPageIndex)?.paperStyle
                ?: PaperStyle.BLANK,
            pageCount = uiState.pages.size,
            onDismiss = { showPaperStyleDialog = false },
            onApply = { style, applyAll ->
                showPaperStyleDialog = false
                viewModel.setPagePaperStyle(currentPageIndex, style, applyToAll = applyAll)
            },
        )
    }

    if (showCropDialog) {
        val selPageIdx = uiState.selectedImagePageIndex
        val selImgId = uiState.selectedImageId
        val selectedImg = if (selPageIdx != null && selImgId != null) {
            uiState.pages.getOrNull(selPageIdx)?.images?.firstOrNull { it.id == selImgId }
        } else {
            null
        }
        if (selectedImg != null) {
            ImageCropDialog(
                imageItem = selectedImg,
                onDismiss = { showCropDialog = false },
                onApplyCrop = { cl, ct, cr, cb, pw, ph ->
                    showCropDialog = false
                    viewModel.cropSelectedImage(
                        cropLeft = cl,
                        cropTop = ct,
                        cropRight = cr,
                        cropBottom = cb,
                        imagePixelWidth = pw,
                        imagePixelHeight = ph,
                    )
                },
            )
        } else {
            showCropDialog = false
        }
    }
}

@Composable
private fun EditorTopBar(
    title: String,
    isSaving: Boolean,
    isZoomed: Boolean,
    isCurrentPagePdf: Boolean,
    isInkHidden: Boolean,
    onBackClick: () -> Unit,
    onTitleClick: () -> Unit,
    onSaveClick: () -> Unit,
    showMenu: Boolean,
    onMenuToggle: (Boolean) -> Unit,
    canDeletePage: Boolean,
    onAddBlankPage: () -> Unit,
    onInsertPdfClick: () -> Unit,
    onInsertImageClick: () -> Unit,
    onToggleInkVisibility: () -> Unit,
    onResetZoom: () -> Unit,
    onPaperStyleClick: () -> Unit,
    onSaveCopyClick: () -> Unit,
    onExportPdf: () -> Unit,
    onExportCurrentPagePng: () -> Unit,
    onExportAllPng: () -> Unit,
    onClearCurrentPage: () -> Unit,
    onDeleteCurrentPage: () -> Unit,
) {
    Surface(
        color = OretanColors.SurfaceDark,
        shadowElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(58.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBackClick) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Kembali",
                    tint = OretanColors.TextPrimary,
                )
            }

            Text(
                text = title,
                color = OretanColors.TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onTitleClick)
                    .padding(horizontal = 6.dp, vertical = 8.dp),
            )

            Spacer(modifier = Modifier.width(10.dp))

            // Minimalist light pill Save button matching Google Drive's clean top bar
            Surface(
                onClick = onSaveClick,
                enabled = !isSaving,
                color = OretanColors.PillLight,
                shape = RoundedCornerShape(22.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (isSaving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = OretanColors.PillLightText,
                        )
                    }
                    Text(
                        text = "Simpan",
                        color = OretanColors.PillLightText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            Box {
                IconButton(onClick = { onMenuToggle(true) }) {
                    Icon(
                        imageVector = Icons.Outlined.MoreVert,
                        contentDescription = "Menu lainnya",
                        tint = OretanColors.TextPrimary,
                    )
                }

                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { onMenuToggle(false) },
                    containerColor = OretanColors.SurfaceElevated,
                ) {
                    DropdownMenuItem(
                        text = { Text("Tambah kertas kosong", color = OretanColors.TextPrimary) },
                        leadingIcon = {
                            Icon(Icons.AutoMirrored.Outlined.NoteAdd, null, tint = OretanColors.TextPrimary)
                        },
                        onClick = onAddBlankPage,
                    )
                    DropdownMenuItem(
                        text = { Text("Sisipkan file PDF", color = OretanColors.TextPrimary) },
                        leadingIcon = {
                            Icon(Icons.Outlined.UploadFile, null, tint = OretanColors.TextPrimary)
                        },
                        onClick = onInsertPdfClick,
                    )
                    DropdownMenuItem(
                        text = { Text("Sisipkan gambar", color = OretanColors.TextPrimary) },
                        leadingIcon = {
                            Icon(Icons.Outlined.AddPhotoAlternate, null, tint = OretanColors.TextPrimary)
                        },
                        onClick = onInsertImageClick,
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (isInkHidden) "Tampilkan coretan" else "Sembunyikan coretan",
                                color = OretanColors.TextPrimary,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                if (isInkHidden) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                                null,
                                tint = OretanColors.TextPrimary,
                            )
                        },
                        onClick = onToggleInkVisibility,
                    )
                    if (isZoomed) {
                        DropdownMenuItem(
                            text = { Text("Reset zoom (100%)", color = OretanColors.TextPrimary) },
                            leadingIcon = {
                                Icon(Icons.Outlined.ZoomOutMap, null, tint = OretanColors.TextPrimary)
                            },
                            onClick = onResetZoom,
                        )
                    }
                    if (!isCurrentPagePdf) {
                        DropdownMenuItem(
                            text = { Text("Jenis kertas (Polos/Garis/Kotak)", color = OretanColors.TextPrimary) },
                            leadingIcon = {
                                Icon(Icons.Outlined.GridOn, null, tint = OretanColors.TextPrimary)
                            },
                            onClick = onPaperStyleClick,
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Simpan salinan", color = OretanColors.TextPrimary) },
                        leadingIcon = {
                            Icon(Icons.Outlined.ContentCopy, null, tint = OretanColors.TextPrimary)
                        },
                        onClick = onSaveCopyClick,
                    )
                    HorizontalDivider(color = OretanColors.BorderSubtle)
                    DropdownMenuItem(
                        text = { Text("Bagikan / Ekspor PDF", color = OretanColors.TextPrimary) },
                        leadingIcon = {
                            Icon(Icons.Outlined.PictureAsPdf, null, tint = OretanColors.TextPrimary)
                        },
                        onClick = onExportPdf,
                    )
                    DropdownMenuItem(
                        text = { Text("Bagikan halaman ini (PNG)", color = OretanColors.TextPrimary) },
                        leadingIcon = {
                            Icon(Icons.Outlined.Image, null, tint = OretanColors.TextPrimary)
                        },
                        onClick = onExportCurrentPagePng,
                    )
                    DropdownMenuItem(
                        text = { Text("Bagikan semua halaman (PNG)", color = OretanColors.TextPrimary) },
                        leadingIcon = {
                            Icon(Icons.Outlined.Description, null, tint = OretanColors.TextPrimary)
                        },
                        onClick = onExportAllPng,
                    )
                    HorizontalDivider(color = OretanColors.BorderSubtle)
                    DropdownMenuItem(
                        text = { Text("Bersihkan halaman ini", color = OretanColors.TextSecondary) },
                        leadingIcon = {
                            Icon(Icons.Outlined.AutoFixHigh, null, tint = OretanColors.TextSecondary)
                        },
                        onClick = onClearCurrentPage,
                    )
                    if (canDeletePage) {
                        DropdownMenuItem(
                            text = { Text("Hapus halaman ini", color = OretanColors.Danger) },
                            leadingIcon = {
                                Icon(Icons.Outlined.DeleteOutline, null, tint = OretanColors.Danger)
                            },
                            onClick = onDeleteCurrentPage,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Iconic white circular right-edge drag handle matching Google Drive PDF annotation.
 * Tracks drag delta in window coordinates via [LayoutCoordinates.localToWindow] so moving
 * the handle itself never causes coordinate feedback drift or stale scroll offsets.
 */
@Composable
private fun RightEdgeScrollHandle(
    viewportState: MutableState<CanvasViewport>,
    pageCount: Int,
    isToolbarVisible: Boolean,
    modifier: Modifier = Modifier,
) {
    val latestPageCount by rememberUpdatedState(pageCount)
    val isScrollable by remember {
        derivedStateOf { viewportState.value.maxScrollYPx(latestPageCount) > 1f }
    }
    if (!isScrollable) return

    var containerHeightPx by remember { mutableFloatStateOf(1f) }
    var handleCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    val density = LocalDensity.current
    val topMarginPx = with(density) { 16.dp.toPx() }
    val bottomMarginPx = with(density) { (if (isToolbarVisible) 154.dp else 36.dp).toPx() }
    val handleSizePx = with(density) { 48.dp.toPx() }
    val edgeOverlapPx = with(density) { 6.dp.roundToPx() }

    val trackHeight = (containerHeightPx - topMarginPx - bottomMarginPx - handleSizePx)
        .coerceAtLeast(1f)
    val latestTrackHeight by rememberUpdatedState(trackHeight)

    Box(
        modifier = modifier.onSizeChanged { containerHeightPx = it.height.toFloat() },
    ) {
        Surface(
            color = OretanColors.PaperWhite,
            shape = CircleShape,
            shadowElevation = 6.dp,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset {
                    val vp = viewportState.value
                    val maxScroll = vp.maxScrollYPx(latestPageCount).coerceAtLeast(1f)
                    val fraction = (vp.scrollYPx / maxScroll).coerceIn(0f, 1f)
                    val offsetY = topMarginPx + fraction * latestTrackHeight
                    IntOffset(x = edgeOverlapPx, y = offsetY.roundToInt())
                }
                .size(48.dp)
                .onGloballyPositioned { coords -> handleCoords = coords }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()

                        val startCoords = handleCoords ?: return@awaitEachGesture
                        val startWindowY = startCoords.localToWindow(down.position).y
                        val startScrollY = viewportState.value.scrollYPx

                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            val currCoords = handleCoords ?: break
                            val currWindowY = currCoords.localToWindow(change.position).y
                            val totalDragPx = currWindowY - startWindowY
                            val vp = viewportState.value
                            val maxScroll = vp.maxScrollYPx(latestPageCount).coerceAtLeast(1f)
                            val targetScroll = (
                                startScrollY + (totalDragPx / latestTrackHeight) * maxScroll
                                ).coerceIn(0f, maxScroll)
                            viewportState.value = vp.copy(scrollYPx = targetScroll)
                                .clamped(latestPageCount)
                            change.consume()
                        }
                    }
                },
        ) {
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.UnfoldMore,
                    contentDescription = "Geser halaman",
                    tint = OretanColors.PillLightText,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun FloatingInkToolbar(
    toolConfig: ToolConfig,
    canUndo: Boolean,
    canRedo: Boolean,
    onPenClick: () -> Unit,
    onHighlighterClick: () -> Unit,
    onTextClick: () -> Unit,
    onEraserClick: () -> Unit,
    onUndoClick: () -> Unit,
    onRedoClick: () -> Unit,
    onHideToolbarClick: () -> Unit,
) {
    Surface(
        color = OretanColors.SurfaceElevated,
        shape = RoundedCornerShape(32.dp),
        border = BorderStroke(1.dp, OretanColors.BorderSubtle),
        shadowElevation = 12.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // 1. Pen tool with active color bar underneath
            ToolbarToolButton(
                icon = Icons.Outlined.Edit,
                contentDescription = "Pena",
                isSelected = toolConfig.activeTool == ToolMode.PEN,
                indicatorColor = toolConfig.penColor,
                onClick = onPenClick,
            )

            // 2. Highlighter tool with active color bar underneath
            ToolbarToolButton(
                icon = Icons.Outlined.BorderColor,
                contentDescription = "Stabilo",
                isSelected = toolConfig.activeTool == ToolMode.HIGHLIGHTER,
                indicatorColor = toolConfig.highlighterColor,
                onClick = onHighlighterClick,
            )

            // 3. Text tool (replaces Eye icon slot — zero extra width!)
            ToolbarToolButton(
                icon = Icons.Rounded.Title,
                contentDescription = "Teks",
                isSelected = toolConfig.activeTool == ToolMode.TEXT,
                indicatorColor = toolConfig.textColor,
                onClick = onTextClick,
            )

            // 4. Eraser tool
            ToolbarToolButton(
                icon = Icons.Outlined.AutoFixHigh,
                contentDescription = "Penghapus",
                isSelected = toolConfig.activeTool == ToolMode.ERASER,
                indicatorColor = null,
                onClick = onEraserClick,
            )

            // 5. Undo
            ToolbarIconAction(
                icon = Icons.AutoMirrored.Rounded.Undo,
                contentDescription = "Urungkan",
                enabled = canUndo,
                onClick = onUndoClick,
            )

            // 6. Redo
            ToolbarIconAction(
                icon = Icons.AutoMirrored.Rounded.Redo,
                contentDescription = "Ulangi",
                enabled = canRedo,
                onClick = onRedoClick,
            )

            // Subtle divider + 7. Collapse toolbar
            Box(
                modifier = Modifier
                    .padding(horizontal = 2.dp)
                    .width(1.dp)
                    .height(22.dp)
                    .background(OretanColors.BorderSubtle),
            )
            ToolbarIconAction(
                icon = Icons.Rounded.KeyboardArrowDown,
                contentDescription = "Sembunyikan toolbar",
                enabled = true,
                onClick = onHideToolbarClick,
            )
        }
    }
}

@Composable
private fun ToolbarToolButton(
    icon: ImageVector,
    contentDescription: String,
    isSelected: Boolean,
    indicatorColor: Color?,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(43.dp)
            .clip(CircleShape)
            .background(if (isSelected) OretanColors.SurfaceHighlight else Color.Transparent)
            .clickable(onClick = onClick),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = OretanColors.TextPrimary,
                modifier = Modifier.size(20.dp),
            )
            if (indicatorColor != null) {
                Spacer(modifier = Modifier.height(3.dp))
                val isVeryDark = indicatorColor.luminance() < 0.08f
                Box(
                    modifier = Modifier
                        .width(19.dp)
                        .height(3.5.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(indicatorColor)
                        .then(
                            if (isVeryDark) {
                                Modifier.border(
                                    width = 0.7.dp,
                                    color = OretanColors.TextSecondary,
                                    shape = RoundedCornerShape(2.dp),
                                )
                            } else {
                                Modifier
                            },
                        ),
                )
            }
        }
    }
}

@Composable
private fun ToolbarIconAction(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(41.dp)
            .clip(CircleShape)
            .background(if (highlighted) OretanColors.SurfaceHighlight else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) OretanColors.TextPrimary else OretanColors.TextMuted,
            modifier = Modifier.size(21.dp),
        )
    }
}

@Composable
private fun ToolSettingsPopover(
    popover: ActivePopover,
    toolConfig: ToolConfig,
    showPaperPatternPicker: Boolean,
    currentPaperStyle: PaperStyle,
    onSelectPenColor: (Color) -> Unit,
    onSelectPenSize: (Float) -> Unit,
    onSelectHighlighterColor: (Color) -> Unit,
    onSelectHighlighterSize: (Float) -> Unit,
    onSelectTextColor: (Color) -> Unit,
    onSelectTextSize: (Float) -> Unit,
    onToggleTextBold: () -> Unit,
    onSelectEraserRadius: (Float) -> Unit,
    onSelectPaperStyle: (PaperStyle) -> Unit,
    onClearCurrentPage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = OretanColors.SurfaceElevated,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, OretanColors.BorderSubtle),
        shadowElevation = 10.dp,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .width(296.dp)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (popover) {
                ActivePopover.PEN -> {
                    ColorSwatchRow(
                        colors = BrushPalette.PenColors,
                        selectedColor = toolConfig.penColor,
                        onSelect = onSelectPenColor,
                    )
                    SizePresetRow(
                        sizes = BrushPalette.PenSizes,
                        selectedSize = toolConfig.penSize,
                        dotColor = toolConfig.penColor,
                        onSelect = onSelectPenSize,
                    )
                    ThicknessSliderRow(
                        label = "Tebal",
                        value = toolConfig.penSize,
                        valueRange = BrushPalette.MinPenSize..BrushPalette.MaxPenSize,
                        accentColor = toolConfig.penColor,
                        onValueChange = onSelectPenSize,
                    )
                    if (showPaperPatternPicker) {
                        PaperQuickToggleRow(
                            selected = currentPaperStyle,
                            onSelect = onSelectPaperStyle,
                        )
                    }
                }

                ActivePopover.HIGHLIGHTER -> {
                    ColorSwatchRow(
                        colors = BrushPalette.HighlighterColors,
                        selectedColor = toolConfig.highlighterColor,
                        onSelect = onSelectHighlighterColor,
                    )
                    SizePresetRow(
                        sizes = BrushPalette.HighlighterSizes,
                        selectedSize = toolConfig.highlighterSize,
                        dotColor = toolConfig.highlighterColor,
                        onSelect = onSelectHighlighterSize,
                    )
                    ThicknessSliderRow(
                        label = "Tebal",
                        value = toolConfig.highlighterSize,
                        valueRange = BrushPalette.MinHighlighterSize..BrushPalette.MaxHighlighterSize,
                        accentColor = toolConfig.highlighterColor,
                        onValueChange = onSelectHighlighterSize,
                    )
                }

                ActivePopover.TEXT -> {
                    ColorSwatchRow(
                        colors = BrushPalette.PenColors,
                        selectedColor = toolConfig.textColor,
                        onSelect = onSelectTextColor,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        BrushPalette.TextSizes.forEach { sz ->
                            val selected = abs(toolConfig.textSize - sz) < 1f
                            Surface(
                                onClick = { onSelectTextSize(sz) },
                                color = if (selected) OretanColors.PillLight else OretanColors.SurfaceDark,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, OretanColors.BorderSubtle),
                            ) {
                                Text(
                                    text = sz.roundToInt().toString(),
                                    color = if (selected) OretanColors.PillLightText else OretanColors.TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                )
                            }
                        }
                        Surface(
                            onClick = onToggleTextBold,
                            color = if (toolConfig.textBold) OretanColors.PillLight else OretanColors.SurfaceDark,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, OretanColors.BorderSubtle),
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FormatBold,
                                    contentDescription = "Tebal",
                                    tint = if (toolConfig.textBold) OretanColors.PillLightText else OretanColors.TextPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                    ThicknessSliderRow(
                        label = "Ukuran",
                        value = toolConfig.textSize,
                        valueRange = BrushPalette.MinTextSize..BrushPalette.MaxTextSize,
                        accentColor = toolConfig.textColor,
                        snapStep = 1f,
                        onValueChange = onSelectTextSize,
                    )
                    Text(
                        text = "Ketuk kertas untuk tulis · Seret teks untuk geser",
                        color = OretanColors.TextSecondary,
                        fontSize = 11.sp,
                    )
                }

                ActivePopover.ERASER -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        BrushPalette.EraserRadii.forEachIndexed { idx, radius ->
                            val selected = toolConfig.eraserRadius == radius
                            val dotSize = (12 + idx * 6).dp
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (selected) OretanColors.SurfaceHighlight
                                        else Color.Transparent,
                                    )
                                    .clickable { onSelectEraserRadius(radius) },
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(dotSize)
                                        .clip(CircleShape)
                                        .background(OretanColors.TextPrimary.copy(alpha = 0.85f)),
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(4.dp))

                        Surface(
                            onClick = onClearCurrentPage,
                            color = OretanColors.SurfaceHighlight,
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Text(
                                text = "Bersihkan",
                                color = OretanColors.TextPrimary,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }

                ActivePopover.NONE -> Unit
            }
        }
    }
}

@Composable
private fun ColorSwatchRow(
    colors: List<Color>,
    selectedColor: Color,
    onSelect: (Color) -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        colors.forEach { color ->
            val isSelected = color == selectedColor
            val isVeryDark = color.luminance() < 0.08f
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(color)
                    .border(
                        width = if (isSelected) 2.5.dp else 1.dp,
                        color = when {
                            isSelected -> OretanColors.PaperWhite
                            isVeryDark -> OretanColors.TextSecondary
                            else -> OretanColors.BorderSubtle
                        },
                        shape = CircleShape,
                    )
                    .clickable { onSelect(color) },
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = if (color.luminance() > 0.55f) OretanColors.PillLightText else Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SizePresetRow(
    sizes: List<Float>,
    selectedSize: Float,
    dotColor: Color,
    onSelect: (Float) -> Unit,
) {
    val isVeryDark = dotColor.luminance() < 0.08f
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        sizes.forEachIndexed { idx, sizeValue ->
            val isSelected = abs(selectedSize - sizeValue) < 0.12f
            val previewDiameter = (4.5f + idx * 3.4f).dp
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) OretanColors.SurfaceHighlight else Color.Transparent)
                    .clickable { onSelect(sizeValue) },
            ) {
                Box(
                    modifier = Modifier
                        .size(previewDiameter)
                        .clip(CircleShape)
                        .background(if (isVeryDark) OretanColors.PaperWhite else dotColor),
                )
            }
        }
    }
}

@Composable
private fun ThicknessSliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    accentColor: Color,
    snapStep: Float = 0.1f,
    onValueChange: (Float) -> Unit,
) {
    val thumbColor = if (accentColor.luminance() < 0.08f) OretanColors.PillLight else accentColor
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = label,
            color = OretanColors.TextSecondary,
            fontSize = 11.5.sp,
        )
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = { raw ->
                val snapped = (raw / snapStep).roundToInt() * snapStep
                onValueChange(snapped.coerceIn(valueRange.start, valueRange.endInclusive))
            },
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = thumbColor,
                activeTrackColor = thumbColor,
                inactiveTrackColor = OretanColors.SurfaceHighlight,
            ),
            modifier = Modifier
                .weight(1f)
                .height(28.dp),
        )
        Text(
            text = if (snapStep >= 1f) {
                value.roundToInt().toString()
            } else {
                String.format(Locale.US, "%.1f", value)
            },
            color = OretanColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.width(30.dp),
        )
    }
}

@Composable
private fun TextEditorDialog(
    isEditing: Boolean,
    initialText: String,
    initialColor: Color,
    initialSize: Float,
    initialBold: Boolean,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)?,
    onConfirm: (text: String, color: Color, size: Float, isBold: Boolean) -> Unit,
) {
    var text by remember(initialText) { mutableStateOf(initialText) }
    var color by remember(initialColor) { mutableStateOf(initialColor) }
    var fontSize by remember(initialSize) { mutableFloatStateOf(initialSize) }
    var isBold by remember(initialBold) { mutableStateOf(initialBold) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = OretanColors.SurfaceElevated,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (isEditing) "Edit teks" else "Tambah teks",
                    color = OretanColors.TextPrimary,
                    fontSize = 18.sp,
                )
                Surface(
                    onClick = { isBold = !isBold },
                    color = if (isBold) OretanColors.PillLight else OretanColors.SurfaceDark,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, OretanColors.BorderSubtle),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FormatBold,
                            contentDescription = "Tebal",
                            tint = if (isBold) OretanColors.PillLightText else OretanColors.TextPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    minLines = 2,
                    maxLines = 5,
                    placeholder = {
                        Text(
                            text = "Tulis rumus, catatan, atau keterangan...",
                            color = OretanColors.TextMuted,
                        )
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = OretanColors.TextPrimary,
                        unfocusedTextColor = OretanColors.TextPrimary,
                        focusedBorderColor = OretanColors.PillLight,
                        unfocusedBorderColor = OretanColors.BorderSubtle,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                )

                ColorSwatchRow(
                    colors = BrushPalette.PenColors,
                    selectedColor = color,
                    onSelect = { color = it },
                )

                ThicknessSliderRow(
                    label = "Ukuran",
                    value = fontSize,
                    valueRange = BrushPalette.MinTextSize..BrushPalette.MaxTextSize,
                    accentColor = color,
                    snapStep = 1f,
                    onValueChange = { fontSize = it },
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text("Hapus", color = OretanColors.Danger)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Batal", color = OretanColors.TextSecondary)
                }
                TextButton(
                    onClick = { onConfirm(text, color, fontSize, isBold) },
                ) {
                    Text("Simpan", color = OretanColors.PillLight, fontWeight = FontWeight.SemiBold)
                }
            }
        },
    )
}

@Composable
private fun PaperQuickToggleRow(
    selected: PaperStyle,
    onSelect: (PaperStyle) -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PaperStyle.entries.forEach { style ->
            val isSelected = style == selected
            Surface(
                onClick = { onSelect(style) },
                color = if (isSelected) OretanColors.PillLight else OretanColors.SurfaceDark,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(
                    1.dp,
                    if (isSelected) OretanColors.PillLight else OretanColors.BorderSubtle,
                ),
            ) {
                Text(
                    text = style.label,
                    color = if (isSelected) OretanColors.PillLightText else OretanColors.TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@Composable
private fun RenameNoteDialog(
    currentTitle: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember(currentTitle) { mutableStateOf(currentTitle) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = OretanColors.SurfaceElevated,
        title = { Text("Ubah judul oretan", color = OretanColors.TextPrimary) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                placeholder = { Text("Mis. TIU Deret Angka CPNS", color = OretanColors.TextMuted) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = OretanColors.TextPrimary,
                    unfocusedTextColor = OretanColors.TextPrimary,
                    focusedBorderColor = OretanColors.PillLight,
                    unfocusedBorderColor = OretanColors.BorderSubtle,
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }) {
                Text("Simpan", color = OretanColors.PillLight)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal", color = OretanColors.TextSecondary)
            }
        },
    )
}

@Composable
private fun PaperStyleDialog(
    currentStyle: PaperStyle,
    pageCount: Int,
    onDismiss: () -> Unit,
    onApply: (PaperStyle, Boolean) -> Unit,
) {
    var chosen by remember(currentStyle) { mutableStateOf(currentStyle) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = OretanColors.SurfaceElevated,
        title = { Text("Jenis kertas", color = OretanColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PaperStyle.entries.forEach { style ->
                    val selected = chosen == style
                    Surface(
                        onClick = { chosen = style },
                        color = if (selected) OretanColors.SurfaceHighlight else OretanColors.SurfaceDark,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            1.dp,
                            if (selected) OretanColors.PillLight else OretanColors.BorderSubtle,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(style.label, color = OretanColors.TextPrimary, fontSize = 15.sp)
                            if (selected) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = OretanColors.PillLight,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (pageCount > 1) {
                    TextButton(
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        onClick = { onApply(chosen, true) },
                    ) {
                        Text("Semua hal", color = OretanColors.TextSecondary)
                    }
                }
                TextButton(
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    onClick = { onApply(chosen, false) },
                ) {
                    Text("Terapkan", color = OretanColors.PillLight)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal", color = OretanColors.TextSecondary)
            }
        },
    )
}
