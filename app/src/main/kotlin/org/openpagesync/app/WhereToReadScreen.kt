package org.openpagesync.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

data class WhereToReadUiState(
    val bookTitle: String = "",
    val transcribed: Boolean = true,
    val pageCount: Int? = null,
    val player: PlayerView = PlayerView.NoAccess,
    /** The passage for the current player position; null until the player is [PlayerView.Active] and read. */
    val result: WhereToReadResult? = null,
    val showPageDialog: Boolean = false,
)

class WhereToReadActions(
    val onUseExternal: () -> Unit = {},
    val onUseBuiltIn: () -> Unit = {},
    val onBack: () -> Unit = {},
    val onOpenListenerSettings: () -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onPickSession: (String) -> Unit = {},
    val onEditPageCount: () -> Unit = {},
    val onDismissPageDialog: () -> Unit = {},
    /** null clears the page count */
    val onSavePageCount: (Int?) -> Unit = {},
    val onScanToRead: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhereToReadScreen(state: WhereToReadUiState, actions: WhereToReadActions, dialogHost: DialogHost = WindowDialogHost) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Where to read", style = MaterialTheme.typography.titleLarge)
                        Text(state.bookTitle, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = { TextButton(onClick = actions.onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            when {
                !state.transcribed -> NotTranscribed()
                state.player == PlayerView.NoAccess -> OnboardingContent(actions.onOpenListenerSettings, null, actions.onUseBuiltIn)
                state.player == PlayerView.BuiltInIdle -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("Not playing this book", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
                    Text(
                        "Start this book in the built-in player from the library (paused is fine), then refresh. " +
                            "Nothing is read from another player unless you choose it.",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Button(onClick = actions.onRefresh, modifier = Modifier.fillMaxWidth()) { Text("Refresh") }
                    OutlinedButton(onClick = actions.onUseExternal, modifier = Modifier.fillMaxWidth()) { Text("Use another player") }
                }
                state.player == PlayerView.NoSession -> Message(
                    "No player is active",
                    "Start your audiobook in your player app (paused is fine), then refresh.",
                    actions,
                )
                state.player is PlayerView.Pick -> PickSession(state.player, actions)
                else -> ResultContent(state, actions)
            }
        }
    }
    if (state.showPageDialog) dialogHost(actions.onDismissPageDialog) { PageCountForm(state.pageCount, actions) }
}

@Composable
private fun NotTranscribed() {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Not transcribed yet", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
        Text(
            "Where to read needs the transcript of this book. Finish transcribing it in the library, then come back. " +
                "Nothing is read from your player until then.",
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun Message(title: String, body: String, actions: WhereToReadActions) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
        Text(body, style = MaterialTheme.typography.bodyLarge)
        Button(onClick = actions.onRefresh, modifier = Modifier.fillMaxWidth()) { Text("Refresh") }
    }
}

@Composable
private fun PickSession(pick: PlayerView.Pick, actions: WhereToReadActions) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Which player?", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
        Text("Several players are active and none is clearly this book. Which one is it?", style = MaterialTheme.typography.bodyLarge)
        pick.sessions.forEach { s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(s.title ?: s.packageName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        listOfNotNull(s.album, s.packageName).joinToString(" \u00b7 "),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                    )
                }
                TextButton(onClick = { actions.onPickSession(s.key) }) { Text("Use") }
            }
        }
    }
}

@Composable
private fun ResultContent(state: WhereToReadUiState, actions: WhereToReadActions) {
    val active = state.player.bookMs != null
    val r = state.result
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (r == null || !active) {
                    Text("Reading the player position\u2026", style = MaterialTheme.typography.titleMedium)
                } else {
                    Text("Audio is at ${Format.clock(r.bookMs)}", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${formatPercent(r.percent)} of the book",
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                    )
                    LinearProgressIndicator(progress = { (r.percent / 100.0).toFloat() }, modifier = Modifier.fillMaxWidth())
                    if (r.page != null) {
                        Text("About page ${r.page.page} of ${r.page.of}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    } else {
                        Text("Set the page count of your book to see a page estimate.", style = MaterialTheme.typography.bodyMedium)
                    }
                    when (val p = state.player) {
                        is PlayerView.Active -> Text(describePlayer(p), style = MaterialTheme.typography.bodySmall)
                        is PlayerView.BuiltIn -> Text(
                            "Built-in player, ${if (p.playing) "playing" else "paused"}.", style = MaterialTheme.typography.bodySmall,
                        )
                        else -> {}
                    }
                }
            }
        }
        if (r != null) {
            Text("Just heard", style = MaterialTheme.typography.titleSmall)
            Text(
                if (r.text.isEmpty()) "No transcribed words at this position." else "\u2026 ${r.text}",
                style = MaterialTheme.typography.bodyLarge,
            )
            if (r.text.isNotEmpty()) {
                Text(
                    "The last ${Format.span((r.bookMs - r.passageStartMs).coerceAtLeast(0))} of audio, ending at the current word.",
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
        if (r != null && active) {
            Button(onClick = actions.onScanToRead, modifier = Modifier.fillMaxWidth()) { Text("Scan to read") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = actions.onRefresh) { Text("Refresh") }
            OutlinedButton(onClick = actions.onEditPageCount) {
                Text(if (state.pageCount == null) "Set page count" else "Pages: ${state.pageCount}")
            }
        }
        if (state.player is PlayerView.BuiltIn) TextButton(onClick = actions.onUseExternal) { Text("Use another player") }
        if (state.player is PlayerView.Active) TextButton(onClick = actions.onUseBuiltIn) { Text("Use built-in player") }
    }
}

private fun formatPercent(p: Double): String = String.format(java.util.Locale.ROOT, "%.1f%%", p)

/** Shows [content] in a real dialog window. Screenshot tests pass an inline host: text fields in dialog windows never go idle under robolectric. */
typealias DialogHost = @Composable (onDismiss: () -> Unit, content: @Composable () -> Unit) -> Unit

val WindowDialogHost: DialogHost = { onDismiss, content -> Dialog(onDismissRequest = onDismiss) { content() } }

@Composable
internal fun PageCountForm(current: Int?, actions: WhereToReadActions) {
    var text by remember { mutableStateOf(current?.toString().orEmpty()) }
    val parsed = WhereToRead.parsePageCount(text)
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Page count", style = MaterialTheme.typography.headlineSmall)
            Text(
                "How many pages does your paper book or e-book have? Used only for the \"about page\" estimate. Leave it empty to clear.",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedTextField(
                value = text,
                onValueChange = { v -> text = v.filter { it.isDigit() }.take(5) },
                label = { Text("Pages") },
                singleLine = true,
                isError = parsed == PageCountInput.Invalid,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = actions.onDismissPageDialog) { Text("Cancel") }
                TextButton(
                    enabled = parsed != PageCountInput.Invalid,
                    onClick = {
                        when (parsed) {
                            is PageCountInput.Value -> actions.onSavePageCount(parsed.pages)
                            PageCountInput.Clear -> actions.onSavePageCount(null)
                            PageCountInput.Invalid -> {}
                        }
                    },
                ) { Text(if (parsed == PageCountInput.Clear && current != null) "Clear" else "Save") }
            }
        }
    }
}
