package org.openpagesync.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

enum class WorkStage { PREPARING_DATA, READING_PAGE, MATCHING }

sealed interface SyncStep {
    data object Onboarding : SyncStep
    data object Camera : SyncStep
    /** [percent] is the download progress while preparing OCR data. */
    data class Working(val stage: WorkStage, val percent: Int? = null) : SyncStep
    data class DownloadFailed(val message: String) : SyncStep
    data class Result(val candidates: List<Candidate>) : SyncStep
    data object NoMatch : SyncStep
    data class Failed(val message: String) : SyncStep
}

data class SyncUiState(
    val bookTitle: String = "",
    val language: Language = Language.EN,
    val step: SyncStep = SyncStep.Camera,
    val player: PlayerView = PlayerView.NoAccess,
    val message: String? = null,
    /** the user chose "Use another player" (external media session) instead of the built-in player */
    val useExternal: Boolean = false,
)

enum class CameraPermission { ASK, GRANTED, DENIED }

class SyncActions(
    val onUseExternal: () -> Unit = {},
    val onUseBuiltIn: () -> Unit = {},
    val onBack: () -> Unit = {},
    val onOpenListenerSettings: () -> Unit = {},
    val onSkipOnboarding: () -> Unit = {},
    val onShowOnboarding: () -> Unit = {},
    val onAllowCamera: () -> Unit = {},
    val onOpenAppSettings: () -> Unit = {},
    val onPickImage: () -> Unit = {},
    val onCapture: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onRetake: () -> Unit = {},
    val onJump: (Candidate) -> Unit = {},
    val onPickSession: (String) -> Unit = {},
    val onRefreshPlayer: () -> Unit = {},
    val onMessageShown: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncScreen(
    state: SyncUiState,
    permission: CameraPermission,
    actions: SyncActions,
    /** the live camera preview; screenshot tests pass a static placeholder. */
    preview: @Composable () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            actions.onMessageShown()
        }
    }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Column { Text("Sync", style = MaterialTheme.typography.titleLarge); Text(state.bookTitle, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                navigationIcon = { TextButton(onClick = actions.onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            when (val step = state.step) {
                SyncStep.Onboarding -> OnboardingContent(actions)
                SyncStep.Camera -> CameraContent(state, permission, actions, preview)
                is SyncStep.Working -> WorkingContent(step)
                is SyncStep.DownloadFailed -> MessageContent(
                    "OCR data not available", step.message + "\nThe data is downloaded once, then everything runs on this phone.",
                    "Retry" to actions.onRetry, "Back to camera" to actions.onRetake,
                )
                is SyncStep.Result -> ResultContent(state, step, actions)
                SyncStep.NoMatch -> MessageContent(
                    "No confident match",
                    "I could not find this page in the transcript with enough confidence. Make sure the page is sharp, " +
                        "well lit and fills the frame, and that this is the book you have transcribed.",
                    "Take another photo" to actions.onRetake, "Pick image" to actions.onPickImage,
                )
                is SyncStep.Failed -> MessageContent(
                    "Something went wrong", step.message, "Take another photo" to actions.onRetake, "Pick image" to actions.onPickImage,
                )
            }
        }
    }
}

@Composable
internal fun OnboardingContent(actions: SyncActions) =
    OnboardingContent(actions.onOpenListenerSettings, actions.onSkipOnboarding, actions.onUseBuiltIn)

/** The notification access explanation; [onSkip] null hides the "Continue without" button. */
@Composable
internal fun OnboardingContent(onOpenListenerSettings: () -> Unit, onSkip: (() -> Unit)?, onUseBuiltIn: (() -> Unit)? = null) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Connect your audiobook player", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
        Text(
            "To tell where your audio is, and to jump it to the page you photographed, open-page-sync reads the " +
                "playback position of the audiobook player you already use, and seeks in it. Android only allows " +
                "this with notification access.",
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(
            "The app does not read, store or send your notifications. Everything stays on this phone. " +
                "Audio only moves when you tap a jump button.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text("In the next screen, switch on open-page-sync, then come back.", style = MaterialTheme.typography.bodyMedium)
        Button(onClick = onOpenListenerSettings, modifier = Modifier.fillMaxWidth()) { Text("Open notification access settings") }
        if (onSkip != null) OutlinedButton(onClick = onSkip, modifier = Modifier.fillMaxWidth()) { Text("Continue without") }
        if (onUseBuiltIn != null) TextButton(onClick = onUseBuiltIn, modifier = Modifier.fillMaxWidth()) { Text("Use built-in player instead") }
    }
}

@Composable
private fun CameraContent(state: SyncUiState, permission: CameraPermission, actions: SyncActions, preview: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (permission) {
            CameraPermission.GRANTED -> {
                Column(Modifier.weight(1f).fillMaxWidth()) { preview() }
                Text(
                    "Fill the frame with one page. Hold steady. Reading happens on this phone, nothing is uploaded.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = actions.onCapture) { Text("Take photo") }
                    OutlinedButton(onClick = actions.onPickImage) { Text("Pick image") }
                }
            }
            CameraPermission.ASK -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Camera access", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
                Text(
                    "The camera is used only to photograph a page of your book. The photo is read on this phone and " +
                        "never saved or uploaded. If you prefer, pick a screenshot from your e-reader instead.",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Button(onClick = actions.onAllowCamera) { Text("Allow camera") }
                OutlinedButton(onClick = actions.onPickImage) { Text("Pick image") }
            }
            CameraPermission.DENIED -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Camera is off", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
                Text(
                    "Camera access was denied, so the app cannot photograph a page. You can still pick an image, " +
                        "for example a screenshot from your e-reader, or allow the camera in the app settings.",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Button(onClick = actions.onOpenAppSettings) { Text("Open app settings") }
                OutlinedButton(onClick = actions.onPickImage) { Text("Pick image") }
            }
        }
        if (state.player is PlayerView.BuiltIn || state.player == PlayerView.BuiltInIdle) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                Text("Jumps use the built-in player.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = actions.onUseExternal) { Text("Use another player") }
            }
        }
        if (state.player == PlayerView.NoAccess) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                Text(
                    "Without notification access you will see matches but cannot jump your player.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
                )
                TextButton(onClick = actions.onShowOnboarding) { Text("Set up") }
            }
        }
    }
}

@Composable
private fun WorkingContent(step: SyncStep.Working) {
    val label = when (step.stage) {
        WorkStage.PREPARING_DATA -> "Preparing OCR data"
        WorkStage.READING_PAGE -> "Reading page"
        WorkStage.MATCHING -> "Matching against the transcript"
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
        Text(label, style = MaterialTheme.typography.headlineSmall)
        if (step.stage == WorkStage.PREPARING_DATA) {
            Text(
                "Downloading the text recognition data for this book's language, once. It stays on this phone.",
                style = MaterialTheme.typography.bodyMedium,
            )
            val p = step.percent
            if (p != null && p > 0) LinearProgressIndicator(progress = { p / 100f }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            if (p != null) Text("$p%", style = MaterialTheme.typography.bodyMedium)
        } else {
            CircularProgressIndicator()
            Text(
                if (step.stage == WorkStage.READING_PAGE) "Step 2 of 3" else "Step 3 of 3",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun MessageContent(title: String, body: String, primary: Pair<String, () -> Unit>, secondary: Pair<String, () -> Unit>) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
        Text(body, style = MaterialTheme.typography.bodyLarge)
        Button(onClick = primary.second, modifier = Modifier.fillMaxWidth()) { Text(primary.first) }
        OutlinedButton(onClick = secondary.second, modifier = Modifier.fillMaxWidth()) { Text(secondary.first) }
    }
}

@Composable
private fun ResultContent(state: SyncUiState, result: SyncStep.Result, actions: SyncActions) {
    val audioMs = state.player.bookMs
    val canJump = audioMs != null || state.player == PlayerView.BuiltInIdle
    val builtIn = state.player is PlayerView.BuiltIn || state.player == PlayerView.BuiltInIdle
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { PlayerSummary(state.player, result.candidates.first(), actions) }
        item {
            Text(
                "${result.candidates.size} possible ${if (result.candidates.size == 1) "place" else "places"}, best first",
                style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp),
            )
        }
        itemsIndexed(result.candidates) { i, c -> CandidateCard(i, c, audioMs, canJump, builtIn, actions) }
        item {
            OutlinedButton(onClick = actions.onRetake, modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) { Text("Take another photo") }
        }
    }
}

@Composable
private fun PlayerSummary(player: PlayerView, best: Candidate, actions: SyncActions) {
    Card(Modifier.fillMaxWidth().padding(top = 8.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (player) {
                is PlayerView.Active -> {
                    Text(
                        "Audio is at ${Format.clock(player.position.bookMs)}, page is at ${Format.clock(best.bookMs)}",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(Format.deltaText(best.bookMs, player.position.bookMs), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                    Text(describePlayer(player), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = actions.onRefreshPlayer) { Text("Refresh audio position") }
                    TextButton(onClick = actions.onUseBuiltIn) { Text("Use built-in player") }
                }
                is PlayerView.BuiltIn -> {
                    Text(
                        "Audio is at ${Format.clock(player.bookMs)}, page is at ${Format.clock(best.bookMs)}",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(Format.deltaText(best.bookMs, player.bookMs), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                    Text(
                        "Built-in player, ${if (player.playing) "playing" else "paused"}. Tap Jump here to move it to a match.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = actions.onUseExternal) { Text("Use another player") }
                }
                PlayerView.BuiltInIdle -> {
                    Text("Page is at ${Format.clock(best.bookMs)}", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "The built-in player is not playing this book. Jump here opens it at the match.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = actions.onUseExternal) { Text("Use another player") }
                }
                PlayerView.NoAccess -> {
                    Text("Page is at ${Format.clock(best.bookMs)}", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Grant notification access to see where your audio is and to jump your player here.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = actions.onShowOnboarding) { Text("Set up player access") }
                    TextButton(onClick = actions.onUseBuiltIn) { Text("Use built-in player") }
                }
                PlayerView.NoSession -> {
                    Text("Page is at ${Format.clock(best.bookMs)}", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "No player is active. Start your audiobook in your player app (paused is fine), then refresh.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = actions.onRefreshPlayer) { Text("Refresh") }
                }
                is PlayerView.Pick -> {
                    Text("Page is at ${Format.clock(best.bookMs)}", style = MaterialTheme.typography.titleMedium)
                    Text("Several players are active and none is clearly this book. Which one is it?", style = MaterialTheme.typography.bodyMedium)
                    player.sessions.forEach { s ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(s.title ?: s.packageName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                Text(listOfNotNull(s.album, s.packageName).joinToString(" \u00b7 "), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(onClick = { actions.onPickSession(s.key) }) { Text("Use") }
                        }
                    }
                }
            }
        }
    }
}

internal fun describePlayer(p: PlayerView.Active): String {
    val who = p.session.title?.let { "Player: $it" } ?: "Player: ${p.session.packageName}"
    val how = when (p.position.assumption) {
        Assumption.SINGLE_FILE -> "single-file book, position taken as book time"
        Assumption.WHOLE_BOOK_DURATION -> "player shows the whole book, position taken as book time"
        Assumption.CHAPTER_FROM_METADATA -> "position is inside chapter ${(p.position.chapterIndex ?: 0) + 1}, added to the chapter's start"
        Assumption.ASSUMED_ABSOLUTE -> "could not tell which chapter file is playing, position assumed to be book time (may be off)"
    }
    val match = if (p.matchedBook) "" else " (not sure it is this book)"
    return "$who$match. $how."
}

@Composable
private fun CandidateCard(index: Int, c: Candidate, audioMs: Long?, canJump: Boolean, builtIn: Boolean, actions: SyncActions) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Format.clock(c.bookMs), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(
                    (if (index == 0) "best \u00b7 " else "") + "${(c.score * 100).toInt()}% match",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            Text(c.snippet, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (audioMs != null) Text(Format.deltaText(c.bookMs, audioMs), style = MaterialTheme.typography.labelSmall)
            TextButton(onClick = { actions.onJump(c) }, enabled = canJump) { Text(if (builtIn) "Jump here" else "Jump audio here") }
        }
    }
}
