package org.openpagesync.app

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the player screen and the mini player show. [book] is null when nothing is loaded. */
data class PlayerUiState(
    val book: Book? = null,
    val bookMs: Long = 0,
    val playing: Boolean = false,
    val speed: Float = 1f,
    val fileName: String = "",
    val sleep: SleepTimer = SleepTimer(),
) {
    val snapshot: PlaybackSnapshot?
        get() = book?.let { PlaybackSnapshot(it.id, bookMs, playing, speed, Playlist.locate(it, bookMs).fileIndex, fileName) }
}

/** Process-wide handle on the playback service: connects a MediaController, persists resume positions, runs the sleep timer. */
class PlaybackController private constructor(private val context: Context) {
    private val repo = LibraryRepository.get(context)
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private var controller: MediaController? = null
    private var connecting = false
    private val waiting = mutableListOf<(MediaController) -> Unit>()
    private var sleep = SleepTimer()
    private var lastSaveMs = 0L

    private fun withController(block: (MediaController) -> Unit) {
        controller?.let { block(it); return }
        waiting += block
        if (connecting) return
        connecting = true
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            connecting = false
            val c = try { future.get() } catch (e: Exception) { waiting.clear(); return@addListener }
            controller = c
            c.addListener(listener)
            val todo = waiting.toList(); waiting.clear()
            todo.forEach { it(c) }
            publish()
            startLoop()
        }, ContextCompat.getMainExecutor(context))
    }

    private var looping = false
    private fun startLoop() {
        if (looping) return
        looping = true
        main.launch {
            var last = System.currentTimeMillis()
            while (true) {
                delay(500)
                val now = System.currentTimeMillis()
                val c = controller ?: continue
                if (c.isPlaying) {
                    val step = sleep.tick(now - last)
                    sleep = step.timer
                    if (step.pause) c.pause()
                    if (now - lastSaveMs >= SAVE_EVERY_MS) saveResume()
                }
                last = now
                publish()
            }
        }
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            sleep = if (isPlaying) sleep.resume() else sleep.pause()
            saveResume()
            publish()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int,
        ) {
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                val step = sleep.onFileEnded()
                sleep = step.timer
                if (step.pause) controller?.let { it.pause(); it.seekTo(it.currentMediaItemIndex, 0) }
            }
            saveResume()
            publish()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) sleep = sleep.cancel()
            saveResume()
            publish()
        }
    }

    private fun loadedBookId(c: MediaController): String? = c.currentMediaItem?.mediaId?.substringBeforeLast(':')

    private fun publish() {
        val c = controller ?: return
        val id = loadedBookId(c)
        val book = id?.let { repo.get(it) }
        _state.value = if (book == null) PlayerUiState(sleep = sleep) else PlayerUiState(
            book = book,
            bookMs = Playlist.bookMs(book, c.currentMediaItemIndex, c.currentPosition),
            playing = c.isPlaying,
            speed = c.playbackParameters.speed,
            fileName = book.files.getOrNull(c.currentMediaItemIndex)?.name.orEmpty(),
            sleep = sleep,
        )
    }

    private fun saveResume() {
        val c = controller ?: return
        val id = loadedBookId(c) ?: return
        val book = repo.get(id) ?: return
        val ms = Playlist.bookMs(book, c.currentMediaItemIndex, c.currentPosition)
        lastSaveMs = System.currentTimeMillis()
        io.launch { repo.update(id) { Resume.withPosition(it, ms) } }
    }

    /** Loads [book] (from its saved position, or [startAtMs]) unless it is already loaded; optionally starts playing. */
    fun open(book: Book, play: Boolean, startAtMs: Long? = null) {
        withController { c ->
            if (loadedBookId(c) != book.id) {
                saveResume()
                val fresh = repo.get(book.id) ?: book
                val at = startAtMs?.let { Playlist.locate(fresh, it) } ?: Resume.startPosition(fresh)
                c.setMediaItems(items(fresh), at.fileIndex, at.positionMs)
                c.setPlaybackSpeed(fresh.playbackSpeed)
                c.prepare()
                sleep = SleepTimer()
            } else if (startAtMs != null) seekInBook(c, repo.get(book.id) ?: book, startAtMs)
            if (play) c.play()
            publish()
        }
    }

    private fun items(book: Book): List<MediaItem> = book.files.mapIndexed { i, f ->
        MediaItem.Builder()
            .setMediaId("${book.id}:$i")
            .setUri(Uri.parse(f.uri))
            .setMediaMetadata(MediaMetadata.Builder().setTitle(f.name).setAlbumTitle(book.title).build())
            .build()
    }

    private fun seekInBook(c: MediaController, book: Book, bookMs: Long) {
        val p = Playlist.locate(book, bookMs)
        c.seekTo(p.fileIndex, p.positionMs)
    }

    /** Seeks the loaded book (loads it first if needed), keeping the play state. Explicit user action only. */
    fun seekBook(book: Book, bookMs: Long) = open(book, play = false, startAtMs = bookMs)

    fun togglePlay() = withController { c -> if (c.isPlaying) c.pause() else c.play() }

    fun skip(deltaMs: Long) = withController { c ->
        val book = loadedBookId(c)?.let { repo.get(it) } ?: return@withController
        val now = Playlist.bookMs(book, c.currentMediaItemIndex, c.currentPosition)
        seekInBook(c, book, Playlist.skip(book, now, deltaMs))
    }

    fun seekToBookMs(bookMs: Long) = withController { c ->
        val book = loadedBookId(c)?.let { repo.get(it) } ?: return@withController
        seekInBook(c, book, bookMs)
    }

    fun setSpeed(speed: Float) = withController { c ->
        c.setPlaybackSpeed(speed)
        loadedBookId(c)?.let { id -> io.launch { repo.update(id) { Resume.withSpeed(it, speed) } } }
        publish()
    }

    fun setSleep(mode: SleepMode) {
        sleep = sleep.start(mode)
        if (controller?.isPlaying == false) sleep = sleep.pause()
        publish()
    }

    /** Connects to a service that may already be playing (after the app was reopened). */
    fun connect() = withController { }

    companion object {
        private const val SAVE_EVERY_MS = 5_000L

        @Volatile private var instance: PlaybackController? = null

        fun get(context: Context): PlaybackController =
            instance ?: synchronized(this) {
                instance ?: PlaybackController(context.applicationContext).also { instance = it }
            }
    }
}
