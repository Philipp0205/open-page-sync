package org.openpagesync.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Whether the OCR language data is on the phone. */
sealed interface OcrData {
    data object Checking : OcrData
    data class Downloading(val percent: Int) : OcrData
    data class Failed(val message: String) : OcrData
    data object Ready : OcrData
}

data class ScanToReadUiState(
    val bookTitle: String = "",
    val data: OcrData = OcrData.Checking,
    val guidance: ScanGuidance = ScanGuidance.Scanning,
)

class ScanToReadActions(
    val onBack: () -> Unit = {},
    val onAllowCamera: () -> Unit = {},
    val onOpenAppSettings: () -> Unit = {},
    val onRetryData: () -> Unit = {},
    /** size of the preview area in pixels, needed to place highlights. */
    val onViewportChanged: (Int, Int) -> Unit = { _, _ -> },
)

private val Amber = Color(0xFFFFC107)
private val CardBg = Color(0xE6202020)

@Composable
fun ScanToReadScreen(
    state: ScanToReadUiState,
    permission: CameraPermission,
    actions: ScanToReadActions,
    /** the live camera preview; screenshot tests pass a static fake page. */
    preview: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (permission == CameraPermission.GRANTED) {
            Box(Modifier.fillMaxSize().onSizeChanged { actions.onViewportChanged(it.width, it.height) }) { preview() }
            (state.guidance as? ScanGuidance.Matched)?.let { HighlightOverlay(it.highlights) }
        }
        Column(Modifier.fillMaxSize()) {
            TopBar(state.bookTitle, actions.onBack)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (permission) {
                    CameraPermission.ASK -> Notice(
                        "Camera access",
                        "The camera is used only to look for the page you are holding. Frames are read on this phone and never saved or uploaded.",
                        "Allow camera" to actions.onAllowCamera,
                    )
                    CameraPermission.DENIED -> Notice(
                        "Camera is off",
                        "Camera access was denied. Allow it in the app settings to scan a page.",
                        "Open app settings" to actions.onOpenAppSettings,
                    )
                    CameraPermission.GRANTED -> {}
                }
            }
            if (permission == CameraPermission.GRANTED) {
                Box(Modifier.padding(12.dp)) { GuidanceCard(state) { actions.onRetryData() } }
            }
        }
    }
}

@Composable
private fun TopBar(title: String, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Color(0x99000000)).statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onBack) { Text("Back", color = Color.White) }
        Text(title, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Notice(title: String, body: String, action: Pair<String, () -> Unit>) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(title, color = Color.White, style = MaterialTheme.typography.headlineSmall)
        Text(body, color = Color.White, style = MaterialTheme.typography.bodyLarge)
        Button(onClick = action.second, modifier = Modifier.fillMaxWidth()) { Text(action.first) }
    }
}

@Composable
private fun HighlightOverlay(rects: List<HighlightRect>) {
    Canvas(Modifier.fillMaxSize()) {
        for (r in rects) {
            val pad = 3f
            drawRoundRect(
                color = Amber.copy(alpha = 0.40f),
                topLeft = Offset(r.left * size.width - pad, r.top * size.height - pad),
                size = Size((r.right - r.left) * size.width + 2 * pad, (r.bottom - r.top) * size.height + 2 * pad),
                cornerRadius = CornerRadius(6f, 6f),
            )
        }
    }
}

@Composable
private fun GuidanceCard(state: ScanToReadUiState, onRetryData: () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = CardBg, contentColor = Color.White)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (val d = state.data) {
                OcrData.Checking -> Text("Getting ready\u2026", style = MaterialTheme.typography.titleMedium)
                is OcrData.Downloading -> {
                    Text("Preparing OCR data", style = MaterialTheme.typography.titleMedium)
                    Text("Downloaded once, then everything runs on this phone.", style = MaterialTheme.typography.bodySmall)
                    if (d.percent > 0) LinearProgressIndicator(progress = { d.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                is OcrData.Failed -> {
                    Text("OCR data not available", style = MaterialTheme.typography.titleMedium)
                    Text(d.message, style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = onRetryData) { Text("Retry") }
                }
                OcrData.Ready -> GuidanceContent(state.guidance)
            }
        }
    }
}

@Composable
private fun GuidanceContent(g: ScanGuidance) {
    when (g) {
        ScanGuidance.Scanning -> Text("Point the camera at a page\u2026", style = MaterialTheme.typography.titleMedium)
        ScanGuidance.NoMatch -> {
            Text("Hold the page steady", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("No match yet. Fill the frame with one page and keep it sharp and well lit.", style = MaterialTheme.typography.bodySmall)
        }
        is ScanGuidance.FlipForward -> Flip(FlipDirection.FORWARD, "Flip ~${g.pages} pages forward", g.scannedProgress, g.targetProgress)
        is ScanGuidance.FlipBack -> Flip(FlipDirection.BACK, "Flip ~${g.pages} pages back", g.scannedProgress, g.targetProgress)
        is ScanGuidance.AlmostThere -> Flip(
            g.direction,
            "Almost there \u2014 turn 1 page ${if (g.direction == FlipDirection.FORWARD) "forward" else "back"}",
            g.scannedProgress, g.targetProgress,
        )
        is ScanGuidance.Matched -> {
            Text("\u2713 Page matched", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Amber)
            Text("\u201c${g.matchedSnippet}\u201d", style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Flip(direction: FlipDirection, text: String, scanned: Float, target: Float) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (direction == FlipDirection.FORWARD) "\u2192" else "\u2190", fontSize = 36.sp, color = Amber, fontWeight = FontWeight.Bold)
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
    PositionBar(scanned, target)
    Row(Modifier.fillMaxWidth()) {
        Text("This page", style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
        Text("Audio position", style = MaterialTheme.typography.labelSmall, color = Amber)
    }
}

/** The book as a bar: filled up to the scanned page, with a marker where the audio is. */
@Composable
private fun PositionBar(scanned: Float, target: Float) {
    Canvas(Modifier.fillMaxWidth().height(14.dp)) {
        val h = size.height
        val trackY = h / 2 - 3.dp.toPx()
        drawRoundRect(Color(0x55FFFFFF), Offset(0f, trackY), Size(size.width, 6.dp.toPx()), CornerRadius(3.dp.toPx()))
        drawRoundRect(Color.White, Offset(0f, trackY), Size(size.width * scanned.coerceIn(0f, 1f), 6.dp.toPx()), CornerRadius(3.dp.toPx()))
        val x = size.width * target.coerceIn(0f, 1f)
        drawRoundRect(Amber, Offset(x - 2.dp.toPx(), 0f), Size(4.dp.toPx(), h), CornerRadius(2.dp.toPx()))
    }
}
