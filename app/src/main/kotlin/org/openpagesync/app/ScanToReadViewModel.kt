package org.openpagesync.app

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.openpagesync.matcher.Matcher
import org.openpagesync.matcher.PageFilter
import org.openpagesync.matcher.WordIndex

/** Live scan-to-read. Reads the transcript and the camera only; it never seeks the player and nothing leaves the phone. */
class ScanToReadViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = LibraryRepository.get(app)
    private val tessData = TessDataManager(app)
    private val ocr: OcrEngine = TesseractOcr(tessData)

    private val _state = MutableStateFlow(ScanToReadUiState())
    val state: StateFlow<ScanToReadUiState> = _state.asStateFlow()

    private val _isOpen = MutableStateFlow(false)
    val isOpen: StateFlow<Boolean> = _isOpen.asStateFlow()

    private class Session(val book: Book, val index: WordIndex, val matcher: Matcher, val tracker: ScanTracker)

    private val lock = Any()
    private var session: Session? = null
    private var prepJob: Job? = null

    @Volatile private var viewWidth = 0
    @Volatile private var viewHeight = 0

    fun viewportChanged(w: Int, h: Int) { viewWidth = w; viewHeight = h }

    /** Starts scanning for the page at [targetBookMs] (the player position, read once; it is never changed). */
    fun open(bookId: String, targetBookMs: Long) {
        closeSession()
        val b = repo.get(bookId) ?: return
        _isOpen.value = true
        _state.value = ScanToReadUiState(b.title)
        try {
            val index = WordIndex(AndroidSqlDb(repo.indexFile(b.id)))
            val matcher = Matcher(index)
            val target = ScanTarget.build(index, matcher, targetBookMs)
            synchronized(lock) { session = Session(b, index, matcher, ScanTracker(target, b.pageCount)) }
        } catch (e: Exception) {
            _state.update { it.copy(data = OcrData.Failed("Could not read the transcript: ${e.message ?: "unknown error"}")) }
            return
        }
        prepareData(b)
    }

    fun retryData() {
        val b = synchronized(lock) { session?.book } ?: return
        prepareData(b)
    }

    private fun prepareData(b: Book) {
        prepJob?.cancel()
        prepJob = viewModelScope.launch(Dispatchers.IO) {
            val lang = TessLanguages.forBook(b.language)
            try {
                if (!tessData.isPresent(lang)) {
                    _state.update { it.copy(data = OcrData.Downloading(0)) }
                    tessData.ensure(lang) { p -> _state.update { it.copy(data = OcrData.Downloading(p)) } }
                }
                _state.update { it.copy(data = OcrData.Ready) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(data = OcrData.Failed("Could not download the OCR data: ${e.message ?: "network error"}")) }
            }
        }
    }

    /** Called on the analysis thread with an upright frame; one call at a time. */
    fun processFrame(bitmap: Bitmap) {
        val s = synchronized(lock) { session } ?: return
        if (_state.value.data != OcrData.Ready) return
        val page = ocr.recognize(bitmap, s.book.language)
        val body = PageFilter.filter(page)
        val text = PageFilter.text(body)
        synchronized(lock) {
            if (session !== s) return // closed while reading
            val best = if (text.isBlank()) null else s.matcher.match(text).firstOrNull()
            val frame = FrameInput(
                scannedWordPos = best?.let { s.index.positionAt(it.startMs) },
                bodyWordCount = body.sumOf { it.wordCount },
                words = page.words,
                imageWidth = page.width,
                imageHeight = page.height,
                rotationDegrees = 0,
                viewWidth = viewWidth,
                viewHeight = viewHeight,
            )
            val g = s.tracker.onFrame(frame)
            _state.update { it.copy(guidance = g) }
        }
    }

    private fun closeSession() {
        prepJob?.cancel()
        synchronized(lock) {
            session?.index?.close()
            session = null
        }
    }

    fun close() {
        closeSession()
        _isOpen.value = false
    }

    override fun onCleared() = closeSession()
}
