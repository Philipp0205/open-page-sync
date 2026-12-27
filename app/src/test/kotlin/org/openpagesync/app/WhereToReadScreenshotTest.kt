package org.openpagesync.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Where-to-read screens at phone size (411x891 dp) with fake data. Written to app/screenshots/ by recordRoborazziDebug. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class WhereToReadScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val min = 60_000L
    private val effi = Book("1", "Effi Briest", Language.DE,
        (1..3).map { BookFile("content://x/$it", "kapitel 0$it.mp3", 40 * min) }, TranscriptionStatus.DONE, pageCount = 320)
    private val session = PlayerSession("k", "org.example.player", "Kapitel 02", "Effi Briest", null, 40 * min, 24 * min + 3_000, true)
    private val active = PlayerView.Active(session, BookTime.toBookPosition(effi, session), true)

    private fun shot(name: String, state: WhereToReadUiState) {
        // a text field in a real dialog window never goes idle under robolectric: show the same form inline on a scrim
        val inline: DialogHost = { _, content ->
            Box(Modifier.fillMaxSize().background(Color(0x99000000)).padding(24.dp), contentAlignment = Alignment.Center) { content() }
        }
        compose.setContent { MaterialTheme { WhereToReadScreen(state, WhereToReadActions(), inline) } }
        compose.onRoot().captureRoboImage("screenshots/$name.png")
    }

    private val text = "es war ein heller tag als effi mit ihrer mutter im garten saß und an einem stück arbeitete " +
        "die sonne stand schon tief und der gärtner trug die letzten körbe ins haus während die mutter von früher erzählte"

    private fun result(pageCount: Int?): WhereToReadResult {
        val bookMs = (active as PlayerView.Active).position.bookMs
        return WhereToRead.result(effi.copy(pageCount = pageCount), bookMs, 0.0, org.openpagesync.matcher.Passage(bookMs - 30_000, bookMs, text, 32))
    }

    @Test fun result() = shot("where_to_read_result",
        WhereToReadUiState(effi.title, true, 320, active, result(320)))

    @Test fun noAccess() = shot("where_to_read_no_access",
        WhereToReadUiState(effi.title, true, 320, PlayerView.NoAccess))

    @Test fun notTranscribed() = shot("where_to_read_not_transcribed",
        WhereToReadUiState(effi.title, false, null, PlayerView.NoAccess))

    @Test fun pageCountDialog() = shot("where_to_read_page_count",
        WhereToReadUiState(effi.title, true, 320, active, result(320), showPageDialog = true))
}
