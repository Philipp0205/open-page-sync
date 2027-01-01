package org.openpagesync.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** A file or folder the user picked, waiting for a language choice. */
data class PendingImport(val uri: String, val isFolder: Boolean, val name: String, val language: Language)

data class LibraryUiState(
    val books: List<Book> = emptyList(),
    /** Name of the book being read in right now (file durations are scanned), or null. */
    val importing: String? = null,
    val pendingImport: PendingImport? = null,
    val message: String? = null,
    /** The built-in player, when a book is loaded in it; drives the mini player bar. */
    val player: PlayerUiState = PlayerUiState(),
)

class LibraryActions(
    val onPlay: (String) -> Unit = {},
    val onOpenPlayer: () -> Unit = {},
    val onMiniPlayPause: () -> Unit = {},
    val onAddFile: () -> Unit = {},
    val onAddFolder: () -> Unit = {},
    val onLanguageChange: (Language) -> Unit = {},
    val onConfirmImport: () -> Unit = {},
    val onCancelImport: () -> Unit = {},
    val onStart: (String) -> Unit = {},
    val onPause: (String) -> Unit = {},
    val onDelete: (String) -> Unit = {},
    val onSync: (String) -> Unit = {},
    val onWhereToRead: (String) -> Unit = {},
    val onMessageShown: () -> Unit = {},
)

@Composable
fun LibraryScreen(state: LibraryUiState, actions: LibraryActions) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            actions.onMessageShown()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = { if (state.player.book != null) MiniPlayer(state.player, actions.onOpenPlayer, actions.onMiniPlayPause) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Library", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = actions.onAddFile, enabled = state.importing == null) { Text("Add file") }
                OutlinedButton(onClick = actions.onAddFolder, enabled = state.importing == null) { Text("Add folder") }
            }
            if (state.importing != null) ImportingBanner(state.importing)

            if (state.books.isEmpty() && state.importing == null) {
                Text(
                    "No audiobooks yet. Add an m4b, mp3 or m4a file, or a folder of chapter files. " +
                        "Everything stays on this phone.",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(top = 24.dp),
                )
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
                items(state.books, key = { it.id }) { BookCard(it, actions) }
            }
        }
    }

    state.pendingImport?.let { LanguageDialog(it, actions) }
}

@Composable
private fun ImportingBanner(name: String) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CircularProgressIndicator(Modifier.padding(end = 0.dp), strokeWidth = 3.dp)
            Column {
                Text("Importing", style = MaterialTheme.typography.titleSmall)
                Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun BookCard(book: Book, actions: LibraryActions) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(book.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                "${book.language.label} \u00b7 ${formatDuration(book.totalMs)} \u00b7 ${book.files.size} ${if (book.files.size == 1) "file" else "files"}",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(book.statusLabel, style = MaterialTheme.typography.bodyMedium)
            when (book.status) {
                TranscriptionStatus.WAITING_FOR_MODEL ->
                    if (book.modelPercent in 1..99) LinearProgressIndicator(progress = { book.modelPercent / 100f }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                TranscriptionStatus.TRANSCRIBING, TranscriptionStatus.PAUSED, TranscriptionStatus.DONE ->
                    LinearProgressIndicator(progress = { book.progress }, modifier = Modifier.fillMaxWidth())
                else -> {}
            }
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (book.files.isNotEmpty()) TextButton(onClick = { actions.onPlay(book.id) }) { Text("Play") }
                when (book.status) {
                    TranscriptionStatus.TRANSCRIBING, TranscriptionStatus.WAITING_FOR_MODEL ->
                        TextButton(onClick = { actions.onPause(book.id) }) { Text("Pause") }
                    TranscriptionStatus.DONE -> {}
                    TranscriptionStatus.NOT_STARTED -> TextButton(onClick = { actions.onStart(book.id) }) { Text("Start") }
                    TranscriptionStatus.PAUSED -> TextButton(onClick = { actions.onStart(book.id) }) { Text("Resume") }
                    TranscriptionStatus.FAILED -> TextButton(onClick = { actions.onStart(book.id) }) { Text("Retry") }
                }
                TextButton(onClick = { actions.onSync(book.id) }, enabled = book.status == TranscriptionStatus.DONE) { Text("Sync") }
                TextButton(onClick = { actions.onWhereToRead(book.id) }) { Text("Where to read") }
                TextButton(onClick = { actions.onDelete(book.id) }) { Text("Delete") }
            }
        }
    }
}

@Composable
private fun LanguageDialog(pending: PendingImport, actions: LibraryActions) {
    AlertDialog(
        onDismissRequest = actions.onCancelImport,
        title = { Text("Language of this book") },
        text = {
            Column(Modifier.selectableGroup()) {
                Text(pending.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                Language.entries.forEach { lang ->
                    Row(
                        Modifier.fillMaxWidth().selectable(
                            selected = lang == pending.language,
                            onClick = { actions.onLanguageChange(lang) },
                            role = Role.RadioButton,
                        ).padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = lang == pending.language, onClick = null)
                        Text(lang.label, Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = actions.onConfirmImport) { Text("Import") } },
        dismissButton = { TextButton(onClick = actions.onCancelImport) { Text("Cancel") } },
    )
}

fun formatDuration(ms: Long): String {
    val totalMin = ms / 60_000
    val h = totalMin / 60
    val m = totalMin % 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}
