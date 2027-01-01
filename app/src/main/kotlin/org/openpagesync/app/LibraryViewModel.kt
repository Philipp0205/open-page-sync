package org.openpagesync.app

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = LibraryRepository.get(app)
    private val importing = MutableStateFlow<String?>(null)
    private val pending = MutableStateFlow<PendingImport?>(null)
    private val message = MutableStateFlow<String?>(null)

    private val playback = PlaybackController.get(app)

    val state: StateFlow<LibraryUiState> =
        combine(repo.books, importing, pending, message, playback.state) { books, imp, p, msg, pl ->
            LibraryUiState(books, imp, p, msg, pl)
        }
            .stateIn(viewModelScope, SharingStarted.Eagerly, LibraryUiState(repo.books.value))

    init {
        playback.connect()
        // after a process kill the library may still say "transcribing"; make sure the work really runs again.
        repo.books.value
            .filter { it.status == TranscriptionStatus.TRANSCRIBING || it.status == TranscriptionStatus.WAITING_FOR_MODEL }
            .forEach { TranscribeWorker.start(app, it.id) }
    }

    fun picked(uri: Uri, isFolder: Boolean) {
        val name = Uri.decode(uri.lastPathSegment ?: "Audiobook").substringAfterLast('/').substringAfterLast(':')
        pending.value = PendingImport(uri.toString(), isFolder, name, Language.defaultFor(Locale.getDefault().language))
    }

    fun setLanguage(lang: Language) {
        pending.value = pending.value?.copy(language = lang)
    }

    fun cancelImport() {
        pending.value = null
    }

    fun confirmImport() {
        val p = pending.value ?: return
        pending.value = null
        importing.value = p.name
        viewModelScope.launch {
            try {
                val book = withContext(Dispatchers.IO) { Importer.import(getApplication(), Uri.parse(p.uri), p.isFolder, p.language) }
                repo.add(book)
            } catch (e: Exception) {
                message.value = "Import failed: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                importing.value = null
            }
        }
    }

    fun start(id: String) {
        repo.update(id, change = { it.copy(status = TranscriptionStatus.WAITING_FOR_MODEL, failReason = null) })
        TranscribeWorker.start(getApplication(), id)
    }

    fun pause(id: String) {
        repo.update(id, change = { it.copy(status = TranscriptionStatus.PAUSED) })
        TranscribeWorker.stop(getApplication(), id)
    }

    fun delete(id: String) {
        val book = repo.get(id) ?: return
        TranscribeWorker.stop(getApplication(), id)
        repo.remove(id)
        viewModelScope.launch(Dispatchers.IO) {
            repo.bookDir(id).deleteRecursively()
            Importer.releasePermission(getApplication(), book, repo.books.value)
        }
    }

    fun messageShown() {
        message.value = null
    }
}
