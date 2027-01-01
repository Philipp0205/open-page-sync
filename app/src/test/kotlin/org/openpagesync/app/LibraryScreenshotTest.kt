package org.openpagesync.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Library screen at phone size (411x891 dp) with fixed state, so the pngs are deterministic.
 * They are written by `./gradlew :app:recordRoborazziDebug` into app/screenshots/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class LibraryScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val hour = 3_600_000L
    private fun file(name: String, h: Double) = BookFile("content://fixture/$name", name, (h * hour).toLong())

    private val alice = Book(
        "1", "Alice's Adventures in Wonderland", Language.EN, listOf(file("alice.m4b", 2.6)),
        TranscriptionStatus.DONE, processedMs = (2.6 * hour).toLong(),
    )
    private val effi = Book(
        "2", "Effi Briest", Language.DE, (1..12).map { file("kapitel %02d.mp3".format(it), 0.9) },
        TranscriptionStatus.TRANSCRIBING, processedMs = (0.9 * hour * 4.6).toLong(),
    )
    private val waiting = Book(
        "3", "Pride and Prejudice", Language.EN, listOf(file("pride.m4b", 11.7)),
        TranscriptionStatus.WAITING_FOR_MODEL, modelPercent = 42,
    )
    private val fresh = Book("4", "Frankenstein", Language.EN, listOf(file("frankenstein.mp3", 8.4)))
    private val paused = Book(
        "5", "Der Process", Language.DE, listOf(file("process.m4b", 6.1)),
        TranscriptionStatus.PAUSED, processedMs = (6.1 * hour * 0.3).toLong(),
    )
    private val failed = Book(
        "6", "Dracula", Language.EN, listOf(file("dracula.m4b", 15.0)),
        TranscriptionStatus.FAILED, failReason = "model download failed",
    )

    private fun shot(name: String, state: LibraryUiState) {
        compose.setContent { androidx.compose.material3.MaterialTheme { LibraryScreen(state, LibraryActions()) } }
        compose.onRoot().captureRoboImage("screenshots/$name.png")
    }

    @Test fun empty() = shot("library_empty", LibraryUiState())

    @Test fun importing() = shot(
        "library_importing",
        LibraryUiState(books = listOf(alice), importing = "Moby Dick (chapters)"),
    )

    @Test fun transcribing() = shot("library_transcribing", LibraryUiState(books = listOf(effi, waiting, paused, fresh)))

    @Test fun done() = shot("library_done", LibraryUiState(books = listOf(alice, failed)))

    @Test fun miniPlayer() = shot(
        "library_mini_player",
        LibraryUiState(
            books = listOf(alice, effi, fresh),
            player = PlayerUiState(alice, 31 * 60_000L, playing = true, fileName = "alice.m4b"),
        ),
    )
}
