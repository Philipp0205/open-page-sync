package org.openpagesync.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.FlowRow

class PlayerActions(
    val onBack: () -> Unit = {},
    val onTogglePlay: () -> Unit = {},
    val onSkipBack: () -> Unit = {},
    val onSkipForward: () -> Unit = {},
    val onSeek: (Long) -> Unit = {},
    val onSpeed: (Float) -> Unit = {},
    val onSleep: (SleepMode) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun PlayerScreen(state: PlayerUiState, actions: PlayerActions) {
    val book = state.book
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(book?.title ?: "Player", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { TextButton(onClick = actions.onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (book == null) {
                Text("Loading\u2026", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 16.dp))
                return@Column
            }
            Text(
                state.fileName.ifEmpty { book.title },
                style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            )
            var dragging by remember { mutableStateOf<Float?>(null) }
            val total = book.totalMs.coerceAtLeast(1L)
            val shownMs = dragging?.toLong() ?: Playlist.elapsed(book, state.bookMs)
            Column {
                Slider(
                    value = shownMs.toFloat(),
                    onValueChange = { dragging = it },
                    onValueChangeFinished = { dragging?.let { actions.onSeek(it.toLong()) }; dragging = null },
                    valueRange = 0f..total.toFloat(),
                )
                Row(Modifier.fillMaxWidth()) {
                    Text(Format.clock(shownMs), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Text(Playlist.remainingLabel(book, shownMs), style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(onClick = actions.onSkipBack) { Text("-30 s") }
                Button(onClick = actions.onTogglePlay, modifier = Modifier.size(width = 120.dp, height = 72.dp)) {
                    Text(if (state.playing) "Pause" else "Play", style = MaterialTheme.typography.titleLarge)
                }
                FilledTonalButton(onClick = actions.onSkipForward) { Text("+30 s") }
            }
            Text("Speed", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Playlist.SPEEDS.forEach { s ->
                    FilterChip(
                        selected = Playlist.nearestSpeed(state.speed) == s,
                        onClick = { actions.onSpeed(s) },
                        label = { Text(Playlist.speedLabel(s)) },
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Sleep timer", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (state.sleep.active) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                        Text(state.sleep.display, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SleepMode.entries.forEach { m ->
                    FilterChip(
                        selected = state.sleep.mode == m,
                        onClick = { actions.onSleep(m) },
                        label = { Text(m.label) },
                    )
                }
            }
        }
    }
}

/** Pinned at the bottom of the library while a book is loaded in the built-in player. */
@Composable
fun MiniPlayer(state: PlayerUiState, onOpen: () -> Unit, onTogglePlay: () -> Unit) {
    val book = state.book ?: return
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).clickable(onClick = onOpen),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(book.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(state.fileName, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = onTogglePlay) { Text(if (state.playing) "Pause" else "Play") }
        }
    }
}
