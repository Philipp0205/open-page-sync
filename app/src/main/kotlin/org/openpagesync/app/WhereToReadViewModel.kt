package org.openpagesync.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.openpagesync.matcher.Matcher
import org.openpagesync.matcher.WordIndex

/** Audio to page. Only ever reads the player; it never seeks. */
class WhereToReadViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = LibraryRepository.get(app)
    private val player: PlayerAccess = MediaSessionPlayerAccess(app)

    private val _state = MutableStateFlow(WhereToReadUiState())
    val state: StateFlow<WhereToReadUiState> = _state.asStateFlow()

    private val _isOpen = MutableStateFlow(false)
    val isOpen: StateFlow<Boolean> = _isOpen.asStateFlow()

    private var bookId: String? = null
    private var pickedKey: String? = null

    fun open(id: String) {
        val b = repo.get(id) ?: return
        bookId = id
        pickedKey = null
        _isOpen.value = true
        _state.value = WhereToReadUiState(b.title, b.status == TranscriptionStatus.DONE, b.pageCount)
        refresh()
    }

    fun close() { _isOpen.value = false }

    /** The book and the player position (book ms) to scan for, when a position has been read. */
    fun scanTarget(): Pair<String, Long>? {
        val id = bookId ?: return null
        val r = _state.value.result ?: return null
        return id to r.bookMs
    }

    fun pickSession(key: String) {
        pickedKey = key
        refresh()
    }

    /** Re-reads the player position and the passage. */
    fun refresh() {
        val id = bookId ?: return
        viewModelScope.launch(Dispatchers.Default) {
            val b = repo.get(id) ?: return@launch
            val transcribed = b.status == TranscriptionStatus.DONE
            if (!transcribed) {
                _state.update { it.copy(transcribed = false, pageCount = b.pageCount, result = null) }
                return@launch
            }
            val access = player.hasAccess()
            val sessions = if (access) player.activeSessions() else emptyList()
            val view = PlayerViews.resolve(b, access, sessions, pickedKey)
            val result = (view as? PlayerView.Active)?.let { a ->
                try {
                    WordIndex(AndroidSqlDb(repo.indexFile(b.id))).use { idx ->
                        WhereToRead.result(b, a.position.bookMs, idx.audioSeconds, Matcher(idx).passageEndingAt(a.position.bookMs))
                    }
                } catch (e: Exception) {
                    null
                }
            }
            _state.update { it.copy(transcribed = true, pageCount = b.pageCount, player = view, result = result) }
        }
    }

    fun editPageCount() = _state.update { it.copy(showPageDialog = true) }

    fun dismissPageDialog() = _state.update { it.copy(showPageDialog = false) }

    fun savePageCount(pages: Int?) {
        val id = bookId ?: return
        repo.update(id) { it.copy(pageCount = pages) }
        _state.update { it.copy(showPageDialog = false) }
        refresh()
    }
}
