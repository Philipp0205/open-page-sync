package org.openpagesync.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Sync screens at phone size (411x891 dp) with fake data. Written to app/screenshots/ by recordRoborazziDebug. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class SyncScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val min = 60_000L
    private val effi = Book("1", "Effi Briest", Language.DE,
        (1..3).map { BookFile("content://x/$it", "kapitel 0$it.mp3", 40 * min) }, TranscriptionStatus.DONE)

    private val candidates = listOf(
        Candidate(74 * min + 33_000, 0.95, "es war ein heller tag als effi mit ihrer mutter im garten saß und an einem stück"),
        Candidate(31 * min + 12_000, 0.70, "die sonne stand schon tief und der gärtner trug die letzten körbe"),
        Candidate(98 * min + 5_000, 0.65, "der pfarrer sprach lange über die pflichten einer jungen frau"),
        Candidate(12 * min + 40_000, 0.55, "am nächsten morgen fuhr der wagen vor dem haus vor"),
        Candidate(55 * min, 0.50, "und so blieb es bei dem was gesagt worden war"),
    )

    private val session = PlayerSession("k", "org.example.player", "Kapitel 02", "Effi Briest", null, 40 * min, 24 * min + 3_000, true)
    private val active = PlayerView.Active(session, BookTime.toBookPosition(effi, session), true)

    private fun shot(name: String, state: SyncUiState, permission: CameraPermission = CameraPermission.GRANTED) {
        compose.setContent {
            MaterialTheme { SyncScreen(state, permission, SyncActions()) { Placeholder() } }
        }
        compose.onRoot().captureRoboImage("screenshots/$name.png")
    }

    @Composable
    private fun Placeholder() {
        Box(Modifier.fillMaxSize().background(Color(0xFF3A3A3A)), contentAlignment = Alignment.Center) {
            Text("camera preview", color = Color.White)
        }
    }

    private fun state(step: SyncStep, player: PlayerView = active) =
        SyncUiState(effi.title, effi.language, step, player)

    @Test fun camera() = shot("sync_camera", state(SyncStep.Camera))

    @Test fun cameraNoAccessHint() = shot("sync_camera_no_access", state(SyncStep.Camera, PlayerView.NoAccess))

    @Test fun cameraPermissionAsk() = shot("sync_camera_permission", state(SyncStep.Camera), CameraPermission.ASK)

    @Test fun cameraPermissionDenied() = shot("sync_camera_denied", state(SyncStep.Camera), CameraPermission.DENIED)

    @Test fun result() = shot("sync_result", state(SyncStep.Result(candidates)))

    @Test fun resultWithoutAccess() = shot("sync_result_no_access", state(SyncStep.Result(candidates), PlayerView.NoAccess))

    @Test fun resultPickSession() = shot("sync_result_pick_session", state(SyncStep.Result(candidates), PlayerView.Pick(listOf(
        session, session.copy(key = "k2", title = "Morning podcast", album = null, packageName = "org.example.podcasts"),
    ))))

    @Test fun onboarding() = shot("sync_onboarding", state(SyncStep.Onboarding, PlayerView.NoAccess))

    @Test fun noMatch() = shot("sync_no_match", state(SyncStep.NoMatch))

    @Test fun downloadingOcrData() = shot("sync_ocr_download", state(SyncStep.Working(WorkStage.PREPARING_DATA, 42)))

    @Test fun downloadFailed() = shot("sync_ocr_download_failed",
        state(SyncStep.DownloadFailed("Could not download the OCR data: network error")))

    @Test fun readingPage() = shot("sync_reading", state(SyncStep.Working(WorkStage.READING_PAGE)))

    /** built-in player: no notification access needed, tap-to-jump */
    @Test fun resultBuiltIn() = shot("sync_result_builtin",
        state(SyncStep.Result(candidates), PlayerView.BuiltIn(24 * min, false, "kapitel 01.mp3")))
}
