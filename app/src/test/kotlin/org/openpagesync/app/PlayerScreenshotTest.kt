package org.openpagesync.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Player screen at phone size (411x891 dp) with fixed state. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class PlayerScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val min = 60_000L
    private val effi = Book("1", "Effi Briest", Language.DE,
        (1..3).map { BookFile("content://x/$it", "Kapitel 0$it", 40 * min) }, TranscriptionStatus.DONE)

    private fun shot(name: String, state: PlayerUiState) {
        compose.setContent { MaterialTheme { PlayerScreen(state, PlayerActions()) } }
        compose.onRoot().captureRoboImage("screenshots/$name.png")
    }

    private val base = PlayerUiState(effi, 64 * min + 12_000, playing = true, speed = 1.25f, fileName = "Kapitel 02")

    @Test fun playing() = shot("player_playing", base)

    @Test fun paused() = shot("player_paused", base.copy(playing = false, speed = 1f))

    @Test fun sleepTimer() = shot("player_sleep_timer", base.copy(sleep = SleepTimer().start(SleepMode.MIN_30).tick(4 * min + 20_000).timer))
}
