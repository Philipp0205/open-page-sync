package org.openpagesync.app

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openpagesync.matcher.Matcher
import org.openpagesync.matcher.WordIndex
import java.io.File

class SyncViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = LibraryRepository.get(app)
    private val external: PlayerAccess = MediaSessionPlayerAccess(app)
    private val playback = PlaybackController.get(app)
    private var useExternal = false
    private val builtIn = PlayerSource.BuiltIn({ playback.state.value.snapshot }, { b, ms -> playback.seekBook(b, ms) })
    private fun source(): PlayerSource =
        PlayerSource.select(useExternal, builtIn) { PlayerSource.External(external) { pickedKey } }
    private val tessData = TessDataManager(app)
    private val ocr: OcrEngine = TesseractOcr(tessData)

    private val _state = MutableStateFlow(SyncUiState())
    val state: StateFlow<SyncUiState> = _state.asStateFlow()

    private val _isOpen = MutableStateFlow(false)
    /** whether the sync screens are showing (instead of the library). */
    val isOpen: StateFlow<Boolean> = _isOpen.asStateFlow()

    fun close() {
        job?.cancel()
        _isOpen.value = false
    }

    private var book: Book? = null
    private var job: Job? = null
    private var lastImage: Uri? = null
    private var pickedKey: String? = null

    /** Starts a sync for [bookId]. */
    fun open(bookId: String) {
        job?.cancel()
        val b = repo.get(bookId) ?: return
        book = b
        _isOpen.value = true
        pickedKey = null
        useExternal = false
        playback.connect()
        _state.value = SyncUiState(
            bookTitle = b.title, language = b.language,
            step = SyncStep.Camera,
            player = PlayerView.BuiltInIdle,
        )
        refreshPlayer()
    }

    /** Called on resume: the user may have just granted notification access in settings. */
    fun recheckAccess() {
        if (book == null) return
        refreshPlayer()
        val s = _state.value
        if (s.step == SyncStep.Onboarding && useExternal && external.hasAccess()) _state.update { it.copy(step = SyncStep.Camera) }
    }

    fun skipOnboarding() {
        _state.update { if (it.step == SyncStep.Onboarding) it.copy(step = SyncStep.Camera) else it }
    }

    fun showOnboarding() = useAnotherPlayer()

    /** The explicit "Use another player" choice: the only place notification access gets asked for. */
    fun useAnotherPlayer() {
        useExternal = true
        pickedKey = null
        _state.update { it.copy(useExternal = true, step = if (!external.hasAccess() && it.step == SyncStep.Camera) SyncStep.Onboarding else it.step) }
        refreshPlayer()
    }

    fun useBuiltIn() {
        useExternal = false
        _state.update { it.copy(useExternal = false, step = if (it.step == SyncStep.Onboarding) SyncStep.Camera else it.step) }
        refreshPlayer()
    }

    fun refreshPlayer() {
        val b = book ?: return
        viewModelScope.launch(Dispatchers.Default) {
            val view = source().view(b)
            _state.update { it.copy(player = view) }
        }
    }

    fun pickSession(key: String) {
        pickedKey = key
        refreshPlayer()
    }

    fun retake() {
        job?.cancel()
        _state.update { it.copy(step = SyncStep.Camera) }
    }

    fun retry() { lastImage?.let(::process) }

    /** A photo was taken or an image picked. Everything below runs off the main thread. */
    fun process(uri: Uri) {
        val b = book ?: return
        lastImage = uri
        job?.cancel()
        job = viewModelScope.launch(Dispatchers.Default) {
            val lang = TessLanguages.forBook(b.language)
            try {
                if (!tessData.isPresent(lang)) {
                    set(SyncStep.Working(WorkStage.PREPARING_DATA, 0))
                    try {
                        tessData.ensure(lang) { p -> set(SyncStep.Working(WorkStage.PREPARING_DATA, p)) }
                    } catch (e: java.io.IOException) {
                        set(SyncStep.DownloadFailed("Could not download the OCR data: ${e.message ?: "network error"}"))
                        return@launch
                    } catch (e: IllegalStateException) {
                        set(SyncStep.DownloadFailed("Could not download the OCR data: ${e.message}"))
                        return@launch
                    }
                }
                set(SyncStep.Working(WorkStage.READING_PAGE))
                val text = run {
                    val bmp = ImagePrep.load(getApplication(), uri)
                    try { PageMatching.queryText(ocr.recognize(bmp, b.language)) } finally { bmp.recycle() }
                }
                set(SyncStep.Working(WorkStage.MATCHING))
                val results = withContext(Dispatchers.Default) {
                    val db = AndroidSqlDb(repo.indexFile(b.id))
                    WordIndex(db).use { Matcher(it).match(text) }
                }
                val candidates = PageMatching.candidates(results)
                refreshPlayer()
                set(if (candidates.isEmpty()) SyncStep.NoMatch else SyncStep.Result(candidates))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                set(SyncStep.Failed(e.message ?: "something went wrong"))
            } finally {
                if (uri.scheme == "file") uri.path?.let { File(it).delete() }
            }
        }
    }

    private fun set(step: SyncStep) = _state.update { it.copy(step = step) }

    fun reportError(message: String) = set(SyncStep.Failed(message))

    /** Seeks the player. Only called from an explicit tap on a candidate. */
    fun jump(candidate: Candidate) {
        val b = book ?: return
        val view = _state.value.player
        val message = source().jump(b, view, candidate.bookMs)
        _state.update { it.copy(message = message) }
        refreshPlayer()
    }

    fun messageShown() = _state.update { it.copy(message = null) }
}
