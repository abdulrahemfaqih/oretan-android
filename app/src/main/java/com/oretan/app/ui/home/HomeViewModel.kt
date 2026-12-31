package com.oretan.app.ui.home

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.oretan.app.data.NoteRepository
import com.oretan.app.data.NoteSummary
import com.oretan.app.data.PaperStyle
import com.oretan.app.ink.InkExporter
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HomeUiState(
    val notes: List<NoteSummary> = emptyList(),
    val query: String = "",
    val isLoading: Boolean = true,
    val isImportingPdf: Boolean = false,
)

sealed interface HomeEvent {
    data class OpenEditor(val noteId: Long) : HomeEvent
    data class ShowMessage(val message: String) : HomeEvent
}

class HomeViewModel(
    private val repository: NoteRepository,
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val importingPdf = MutableStateFlow(false)

    val uiState: StateFlow<HomeUiState> = combine(
        repository.observeSummaries(),
        searchQuery,
        importingPdf,
    ) { allNotes, query, isImporting ->
        val filtered = if (query.isBlank()) {
            allNotes
        } else {
            val needle = query.trim().lowercase()
            allNotes.filter { it.title.lowercase().contains(needle) }
        }
        HomeUiState(
            notes = filtered,
            query = query,
            isLoading = false,
            isImportingPdf = isImporting,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState(),
    )

    private val _events = MutableSharedFlow<HomeEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<HomeEvent> = _events.asSharedFlow()

    fun updateSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun createNewNote(paperStyle: PaperStyle = PaperStyle.BLANK) {
        viewModelScope.launch {
            val nextNumber = uiState.value.notes.size + 1
            val defaultTitle = "Kertas Kosong ($nextNumber)"
            val created = repository.createNewNote(title = defaultTitle, paperStyle = paperStyle)
            _events.tryEmit(HomeEvent.OpenEditor(created.id))
        }
    }

    fun importPdf(uri: Uri) {
        if (importingPdf.value) return
        viewModelScope.launch {
            importingPdf.value = true
            runCatching {
                repository.importPdfAsNewNote(uri)
            }.onSuccess { importedDoc ->
                _events.tryEmit(HomeEvent.OpenEditor(importedDoc.id))
            }.onFailure { err ->
                _events.tryEmit(
                    HomeEvent.ShowMessage(err.message ?: "Gagal mengimpor file PDF"),
                )
            }
            importingPdf.value = false
        }
    }

    fun renameNote(id: Long, newTitle: String) {
        viewModelScope.launch {
            repository.renameNote(id, newTitle)
            _events.tryEmit(HomeEvent.ShowMessage("Judul diperbarui"))
        }
    }

    fun duplicateNote(id: Long) {
        viewModelScope.launch {
            val loaded = repository.loadNote(id) ?: return@launch
            repository.saveCopy(loaded)
            _events.tryEmit(HomeEvent.ShowMessage("Salinan dibuat"))
        }
    }

    fun deleteNote(id: Long) {
        viewModelScope.launch {
            repository.deleteNote(id)
            _events.tryEmit(HomeEvent.ShowMessage("Oretan dihapus"))
        }
    }

    fun shareNoteAsPdf(context: Context, id: Long) {
        viewModelScope.launch {
            runCatching {
                val doc = repository.loadNote(id) ?: error("Catatan tidak ditemukan")
                val uri = InkExporter.exportToPdf(context, doc)
                InkExporter.launchShareSheet(context, uri, "application/pdf", doc.title)
            }.onFailure {
                _events.tryEmit(HomeEvent.ShowMessage("Gagal mengekspor PDF"))
            }
        }
    }

    fun shareNoteAsPng(context: Context, id: Long) {
        viewModelScope.launch {
            runCatching {
                val doc = repository.loadNote(id) ?: error("Catatan tidak ditemukan")
                val uri = InkExporter.exportToPng(context, doc, pageIndex = null)
                InkExporter.launchShareSheet(context, uri, "image/png", doc.title)
            }.onFailure {
                _events.tryEmit(HomeEvent.ShowMessage("Gagal mengekspor PNG"))
            }
        }
    }

    class Factory(
        private val repository: NoteRepository,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HomeViewModel(repository) as T
        }
    }
}
