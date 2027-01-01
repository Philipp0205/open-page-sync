package org.openpagesync.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    private val vm: LibraryViewModel by viewModels()
    private val syncVm: SyncViewModel by viewModels()
    private val readVm: WhereToReadViewModel by viewModels()
    private val scanVm: ScanToReadViewModel by viewModels()
    private val playback by lazy { PlaybackController.get(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val state by vm.state.collectAsStateWithLifecycle()
            val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) vm.picked(uri, isFolder = false)
            }
            val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                if (uri != null) vm.picked(uri, isFolder = true)
            }
            val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
            val syncing by syncVm.isOpen.collectAsStateWithLifecycle()
            val reading by readVm.isOpen.collectAsStateWithLifecycle()
            val scanning by scanVm.isOpen.collectAsStateWithLifecycle()
            val player by playback.state.collectAsStateWithLifecycle()
            var showPlayer by rememberSaveable { mutableStateOf(false) }

            val actions = remember {
                LibraryActions(
                    onPlay = { id ->
                        LibraryRepository.get(applicationContext).get(id)?.let { playback.open(it, play = true) }
                        showPlayer = true
                    },
                    onOpenPlayer = { showPlayer = true },
                    onMiniPlayPause = playback::togglePlay,
                    onAddFile = { pickFile.launch(arrayOf("audio/*", "application/octet-stream")) },
                    onAddFolder = { pickFolder.launch(null) },
                    onLanguageChange = vm::setLanguage,
                    onConfirmImport = vm::confirmImport,
                    onCancelImport = vm::cancelImport,
                    onStart = { id ->
                        requestNotificationPermission(askNotifications::launch)
                        vm.start(id)
                    },
                    onPause = vm::pause,
                    onDelete = vm::delete,
                    onSync = syncVm::open,
                    onWhereToRead = readVm::open,
                    onMessageShown = vm::messageShown,
                )
            }
            MaterialTheme {
                if (syncing) {
                    BackHandler { syncVm.close() }
                    SyncRoute(syncVm, onBack = syncVm::close)
                } else if (reading && scanning) {
                    BackHandler { scanVm.close() }
                    ScanToReadRoute(scanVm, onBack = scanVm::close)
                } else if (reading) {
                    BackHandler { readVm.close() }
                    WhereToReadRoute(readVm, onBack = readVm::close, onScanToRead = scanVm::open)
                } else if (showPlayer) {
                    BackHandler { showPlayer = false }
                    PlayerScreen(
                        player,
                        PlayerActions(
                            onBack = { showPlayer = false },
                            onTogglePlay = playback::togglePlay,
                            onSkipBack = { playback.skip(-Playlist.SKIP_MS) },
                            onSkipForward = { playback.skip(Playlist.SKIP_MS) },
                            onSeek = playback::seekToBookMs,
                            onSpeed = playback::setSpeed,
                            onSleep = playback::setSleep,
                        ),
                    )
                } else LibraryScreen(state, actions)
            }
        }
    }

    /** Android 13+ needs a runtime grant to show the progress notification; transcription runs without it. */
    private fun requestNotificationPermission(launch: (String) -> Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
