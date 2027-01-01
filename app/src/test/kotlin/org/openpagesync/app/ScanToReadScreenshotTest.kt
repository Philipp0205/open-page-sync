package org.openpagesync.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Scan-to-read at phone size (411x891 dp) over a fake printed page. Written to app/screenshots/ by recordRoborazziDebug. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ScanToReadScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val lines = listOf(
        "Effi sah ihrer Mutter nach, die langsam",
        "die Stufen zum Garten hinabging. Es war",
        "ein heller Tag, und die Sonne stand schon",
        "tief über den Dächern des Städtchens.",
        "Der Gärtner trug die letzten Körbe ins",
        "Haus, während die Mutter von früher",
        "erzählte, von Hohen-Cremmen und den",
        "Sommern, die sie dort verbracht hatte.",
        "Alles war still im Haus, als Effi kam.",
        "Sie setzte sich ans Fenster und wartete.",
        "Draußen fuhr ein Wagen vor, und der",
        "Pfarrer stieg langsam die Treppe hinauf.",
        "Man sprach lange über die Pflichten",
        "einer jungen Frau und über das Wetter.",
    )
    private val lineHeightDp = 28
    private val firstLineTopDp = 220
    private val screenW = 411f
    private val screenH = 891f

    /** A warm paper page with printed lines; stands in for the camera preview. */
    @Composable
    private fun FakePage() {
        Box(Modifier.fillMaxSize().background(Color(0xFFF1E3C4))) {
            Column(Modifier.padding(start = 28.dp, end = 28.dp, top = firstLineTopDp.dp)) {
                lines.forEach {
                    Box(Modifier.height(lineHeightDp.dp), contentAlignment = Alignment.CenterStart) {
                        Text(it, color = Color(0xFF2B2118), fontSize = 16.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
                    }
                }
            }
        }
    }

    /** The two printed lines the target sentence sits on (index 8), as a viewport highlight. */
    private fun sentenceHighlight(): List<HighlightRect> {
        val top = (firstLineTopDp + 8 * lineHeightDp + 3) / screenH
        val bottom = (firstLineTopDp + 9 * lineHeightDp - 3) / screenH
        return listOf(HighlightRect(24 / screenW, top, 300 / screenW, bottom))
    }

    private fun shot(name: String, guidance: ScanGuidance, permission: CameraPermission = CameraPermission.GRANTED) {
        val state = ScanToReadUiState("Effi Briest", OcrData.Ready, guidance)
        compose.setContent { MaterialTheme { ScanToReadScreen(state, permission, ScanToReadActions()) { FakePage() } } }
        compose.onRoot().captureRoboImage("screenshots/$name.png")
    }

    @Test fun flipForward() = shot("scan_to_read_flip_forward", ScanGuidance.FlipForward(12, 0.22f, 0.58f))

    @Test fun flipBack() = shot("scan_to_read_flip_back", ScanGuidance.FlipBack(7, 0.71f, 0.58f))

    @Test fun almostThere() = shot("scan_to_read_almost_there", ScanGuidance.AlmostThere(FlipDirection.FORWARD, 0.575f, 0.585f))

    @Test fun matched() = shot(
        "scan_to_read_matched",
        ScanGuidance.Matched(sentenceHighlight(), "Alles war still im Haus, als Effi kam.", 0.58f),
    )

    @Test fun noMatch() = shot("scan_to_read_no_match", ScanGuidance.NoMatch)
}
