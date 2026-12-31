package com.oretan.app.ui.home

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oretan.app.data.NoteSummary
import com.oretan.app.data.PaperStyle
import com.oretan.app.ui.theme.OretanColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenNote: (Long) -> Unit,
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val pdfPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.importPdf(uri)
        }
    }

    var renameTarget by remember { mutableStateOf<NoteSummary?>(null) }
    var deleteTarget by remember { mutableStateOf<NoteSummary?>(null) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is HomeEvent.OpenEditor -> onOpenNote(event.noteId)
                is HomeEvent.ShowMessage -> snackbarHostState.showSnackbar(event.message)
            }
        }
    }

    Scaffold(
        containerColor = OretanColors.CanvasBackdrop,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            HomeSearchTopBar(
                query = uiState.query,
                isImportingPdf = uiState.isImportingPdf,
                onQueryChange = { viewModel.updateSearchQuery(it) },
                onImportPdfClick = { pdfPickerLauncher.launch(arrayOf("application/pdf")) },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { viewModel.createNewNote(PaperStyle.BLANK) },
                containerColor = OretanColors.PillLight,
                contentColor = OretanColors.PillLightText,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.navigationBarsPadding(),
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                    )
                },
                text = {
                    Text(
                        text = "Kertas Baru",
                        fontWeight = FontWeight.SemiBold,
                    )
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when {
                uiState.isLoading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = OretanColors.PillLight)
                    }
                }

                uiState.notes.isEmpty() -> {
                    EmptyNotesState(
                        hasSearchQuery = uiState.query.isNotBlank(),
                    )
                }

                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 158.dp),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 14.dp,
                            bottom = 96.dp,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(
                            items = uiState.notes,
                            key = { it.id },
                        ) { note ->
                            NoteGridCard(
                                note = note,
                                onClick = { onOpenNote(note.id) },
                                onRename = { renameTarget = note },
                                onDuplicate = { viewModel.duplicateNote(note.id) },
                                onSharePdf = { viewModel.shareNoteAsPdf(context, note.id) },
                                onSharePng = { viewModel.shareNoteAsPng(context, note.id) },
                                onDelete = { deleteTarget = note },
                            )
                        }
                    }
                }
            }
        }
    }

    renameTarget?.let { target ->
        var text by remember(target.id) { mutableStateOf(target.title) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = OretanColors.SurfaceElevated,
            title = { Text("Ubah nama", color = OretanColors.TextPrimary) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = OretanColors.TextPrimary,
                        unfocusedTextColor = OretanColors.TextPrimary,
                        focusedBorderColor = OretanColors.PillLight,
                        unfocusedBorderColor = OretanColors.BorderSubtle,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.renameNote(target.id, text)
                        renameTarget = null
                    },
                ) {
                    Text("Simpan", color = OretanColors.PillLight)
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text("Batal", color = OretanColors.TextSecondary)
                }
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = OretanColors.SurfaceElevated,
            title = { Text("Hapus oretan?", color = OretanColors.TextPrimary) },
            text = {
                Text(
                    text = "\"${target.title}\" akan dihapus permanen dari perangkat ini.",
                    color = OretanColors.TextSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteNote(target.id)
                        deleteTarget = null
                    },
                ) {
                    Text("Hapus", color = OretanColors.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("Batal", color = OretanColors.TextSecondary)
                }
            },
        )
    }
}

@Composable
private fun HomeSearchTopBar(
    query: String,
    isImportingPdf: Boolean,
    onQueryChange: (String) -> Unit,
    onImportPdfClick: () -> Unit,
) {
    Surface(color = OretanColors.SurfaceDark) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "Oretan",
                    color = OretanColors.TextPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.3).sp,
                )

                Surface(
                    onClick = onImportPdfClick,
                    enabled = !isImportingPdf,
                    color = OretanColors.SurfaceElevated,
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, OretanColors.BorderSubtle),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        if (isImportingPdf) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = OretanColors.PillLight,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.UploadFile,
                                contentDescription = null,
                                tint = OretanColors.TextPrimary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Text(
                            text = if (isImportingPdf) "Mengimpor..." else "Impor PDF",
                            color = OretanColors.TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            Surface(
                color = OretanColors.SurfaceElevated,
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(1.dp, OretanColors.BorderSubtle),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 14.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = "Cari",
                        tint = OretanColors.TextSecondary,
                        modifier = Modifier.size(19.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (query.isEmpty()) {
                            Text(
                                text = "Cari judul oretan...",
                                color = OretanColors.TextMuted,
                                fontSize = 14.sp,
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = onQueryChange,
                            singleLine = true,
                            textStyle = TextStyle(
                                color = OretanColors.TextPrimary,
                                fontSize = 14.sp,
                            ),
                            cursorBrush = SolidColor(OretanColors.PillLight),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (query.isNotEmpty()) {
                        IconButton(
                            onClick = { onQueryChange("") },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Hapus pencarian",
                                tint = OretanColors.TextSecondary,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoteGridCard(
    note: NoteSummary,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onSharePdf: () -> Unit,
    onSharePng: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    val thumbnailBitmap by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = note.thumbnailPath,
        key2 = note.updatedAt,
    ) {
        value = withContext(Dispatchers.IO) {
            val path = note.thumbnailPath ?: return@withContext null
            val file = File(path)
            if (!file.exists()) return@withContext null
            BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
        }
    }

    Surface(
        color = OretanColors.SurfaceElevated,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, OretanColors.BorderSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            // Crisp white A4 preview sheet
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.75f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(OretanColors.PaperWhite),
            ) {
                val bmp = thumbnailBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = note.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                // Multi-page badge in bottom-right of preview
                Surface(
                    color = OretanColors.SurfaceDark.copy(alpha = 0.82f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp),
                ) {
                    Text(
                        text = "${note.pageCount} hal",
                        color = OretanColors.TextPrimary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = note.title,
                        color = OretanColors.TextPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = formatTimestamp(note.updatedAt),
                        color = OretanColors.TextSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = "Opsi catatan",
                            tint = OretanColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }

                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        containerColor = OretanColors.SurfaceElevated,
                    ) {
                        DropdownMenuItem(
                            text = { Text("Ubah nama", color = OretanColors.TextPrimary) },
                            leadingIcon = {
                                Icon(Icons.Outlined.DriveFileRenameOutline, null, tint = OretanColors.TextPrimary)
                            },
                            onClick = {
                                menuExpanded = false
                                onRename()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Duplikat", color = OretanColors.TextPrimary) },
                            leadingIcon = {
                                Icon(Icons.Outlined.ContentCopy, null, tint = OretanColors.TextPrimary)
                            },
                            onClick = {
                                menuExpanded = false
                                onDuplicate()
                            },
                        )
                        HorizontalDivider(color = OretanColors.BorderSubtle)
                        DropdownMenuItem(
                            text = { Text("Bagikan PDF", color = OretanColors.TextPrimary) },
                            leadingIcon = {
                                Icon(Icons.Outlined.PictureAsPdf, null, tint = OretanColors.TextPrimary)
                            },
                            onClick = {
                                menuExpanded = false
                                onSharePdf()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Bagikan PNG", color = OretanColors.TextPrimary) },
                            leadingIcon = {
                                Icon(Icons.Outlined.Image, null, tint = OretanColors.TextPrimary)
                            },
                            onClick = {
                                menuExpanded = false
                                onSharePng()
                            },
                        )
                        HorizontalDivider(color = OretanColors.BorderSubtle)
                        DropdownMenuItem(
                            text = { Text("Hapus", color = OretanColors.Danger) },
                            leadingIcon = {
                                Icon(Icons.Outlined.DeleteOutline, null, tint = OretanColors.Danger)
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyNotesState(
    hasSearchQuery: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Outlined.EditNote,
            contentDescription = null,
            tint = OretanColors.TextMuted,
            modifier = Modifier.size(60.dp),
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = if (hasSearchQuery) "Oretan tidak ditemukan" else "Belum ada oretan",
            color = OretanColors.TextPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (hasSearchQuery) {
                "Coba kata kunci lain untuk mencari oretan Anda."
            } else {
                "Tekan \"+ Kertas Baru\" di bawah untuk mulai mencoret."
            },
            color = OretanColors.TextSecondary,
            fontSize = 13.5.sp,
            textAlign = TextAlign.Center,
        )
    }
}

private fun formatTimestamp(epochMillis: Long): String {
    val formatter = SimpleDateFormat("dd MMM, HH.mm", Locale("id", "ID"))
    return formatter.format(Date(epochMillis))
}
