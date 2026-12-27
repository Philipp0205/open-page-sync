package org.openpagesync.app

import org.openpagesync.matcher.MatchResult
import org.openpagesync.matcher.OcrLine
import org.openpagesync.matcher.OcrPage
import org.openpagesync.matcher.PageFilter
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun f(name: String, min: Int) = BookFile("content://x/$name", name, min * 60_000L)

private val chapters = Book("1", "Effi Briest", Language.DE, listOf(f("kapitel 01.mp3", 30), f("kapitel 02.mp3", 40), f("kapitel 03.mp3", 20)))
private val single = Book("2", "Alice", Language.EN, listOf(f("alice.m4b", 150)))

private fun session(
    title: String? = null, album: String? = null, pos: Long = 0, dur: Long? = null, key: String = "k", pkg: String = "p",
) = PlayerSession(key, pkg, title, album, null, dur, pos, true)

class FormatTest {
    @Test fun clock() {
        assertEquals("0:00:00", Format.clock(0))
        assertEquals("1:02:03", Format.clock(3_723_000))
        assertEquals("0:00:00", Format.clock(-5))
        assertEquals("10:00:59", Format.clock(36_059_999))
    }

    @Test fun deltaAheadBehindAndEqual() {
        assertEquals(750_000, Format.delta(1_000_000, 250_000))
        assertEquals("page is 12 min 30 s ahead of the audio", Format.deltaText(1_000_000, 250_000))
        assertEquals("page is 40 s behind the audio", Format.deltaText(60_000, 100_000))
        assertEquals("page is 1 h 5 min ahead of the audio", Format.deltaText(3_900_000, 0))
        assertEquals("audio is at the page", Format.deltaText(5_000, 5_400))
    }
}

class PlayerPositionsTest {
    @Test fun extrapolatesWhilePlayingAtSpeed() {
        assertEquals(10_000 + 4_000, PlayerPositions.extrapolate(10_000, 1_000, 5_000, 1f, true, null))
        assertEquals(10_000 + 8_000, PlayerPositions.extrapolate(10_000, 1_000, 5_000, 2f, true, null))
    }

    @Test fun noExtrapolationWhenPaused() {
        assertEquals(10_000, PlayerPositions.extrapolate(10_000, 1_000, 5_000, 1f, false, null))
    }

    @Test fun clampsToDuration() {
        assertEquals(12_000, PlayerPositions.extrapolate(10_000, 1_000, 50_000, 1f, true, 12_000))
    }
}

class SessionSelectionTest {
    @Test fun noSessions() = assertEquals(SessionChoice.NoSession, SessionSelection.choose(chapters, emptyList()))

    @Test fun matchingTitleWins() {
        val a = session(title = "Effi Briest", key = "a")
        val b = session(title = "Podcast 12", key = "b")
        val c = SessionSelection.choose(chapters, listOf(b, a))
        assertEquals(SessionChoice.Chosen(a, true), c)
    }

    @Test fun matchesFileNameOrAlbum() {
        assertTrue(SessionSelection.matches(chapters, session(title = "Kapitel 02")))
        assertTrue(SessionSelection.matches(chapters, session(album = "effi briest (gelesen)")))
        assertFalse(SessionSelection.matches(chapters, session(title = "Other")))
    }

    @Test fun singleSessionUsedEvenWithoutMatch() {
        val s = session(title = "Track 1")
        assertEquals(SessionChoice.Chosen(s, false), SessionSelection.choose(single, listOf(s)))
    }

    @Test fun severalWithoutMatchAsksTheUser() {
        val l = listOf(session(title = "x", key = "1"), session(title = "y", key = "2"))
        assertEquals(SessionChoice.Pick(l), SessionSelection.choose(single, l))
    }

    @Test fun severalMatchesAskTheUserAmongThose() {
        val a = session(title = "Alice", key = "1")
        val b = session(album = "Alice", key = "2")
        val c = session(title = "zzz", key = "3")
        assertEquals(SessionChoice.Pick(listOf(a, b)), SessionSelection.choose(single, listOf(a, b, c)))
    }

    @Test fun pickedSessionIsKept() {
        val l = listOf(session(title = "x", key = "1"), session(title = "y", key = "2"))
        val v = PlayerViews.resolve(single, true, l, "2") as PlayerView.Active
        assertEquals("2", v.session.key)
        assertEquals(PlayerView.NoAccess, PlayerViews.resolve(single, false, l, null))
        assertEquals(PlayerView.NoSession, PlayerViews.resolve(single, true, emptyList(), null))
    }
}

class BookTimeTest {
    @Test fun singleFileIsAbsolute() {
        val p = BookTime.toBookPosition(single, session(pos = 5_000))
        assertEquals(BookPosition(5_000, Assumption.SINGLE_FILE, 0), p)
    }

    @Test fun chapterFromFileNameAddsChapterStart() {
        val p = BookTime.toBookPosition(chapters, session(title = "Kapitel 02", pos = 60_000))
        assertEquals(BookPosition(30 * 60_000L + 60_000, Assumption.CHAPTER_FROM_METADATA, 1), p)
    }

    @Test fun chapterFromNumberInTitle() {
        assertEquals(2, BookTime.identifyChapter(chapters, "Chapter 3", null))
        assertEquals(0, BookTime.identifyChapter(chapters, "01 - Anfang", null))
        assertNull(BookTime.identifyChapter(chapters, "Chapter 9", null))
        assertNull(BookTime.identifyChapter(chapters, "Intro", "Something"))
    }

    @Test fun wholeBookDurationIsAbsolute() {
        val p = BookTime.toBookPosition(chapters, session(title = "Kapitel 02", dur = 90 * 60_000L, pos = 4_000_000))
        assertEquals(Assumption.WHOLE_BOOK_DURATION, p.assumption)
        assertEquals(4_000_000, p.bookMs)
    }

    @Test fun unknownChapterAssumesAbsolute() {
        val p = BookTime.toBookPosition(chapters, session(title = "Hoerbuch", pos = 9_000))
        assertEquals(BookPosition(9_000, Assumption.ASSUMED_ABSOLUTE, null), p)
    }

    @Test fun seekTargetInsideCurrentChapterIsRelative() {
        val mapped = BookPosition(31 * 60_000L, Assumption.CHAPTER_FROM_METADATA, 1)
        assertEquals(SeekTarget.Seek(5 * 60_000L), BookTime.seekTarget(chapters, mapped, 35 * 60_000L))
    }

    @Test fun seekTargetInOtherChapterIsReported() {
        val mapped = BookPosition(31 * 60_000L, Assumption.CHAPTER_FROM_METADATA, 1)
        assertEquals(SeekTarget.OtherChapter(2, "kapitel 03.mp3"), BookTime.seekTarget(chapters, mapped, 80 * 60_000L))
    }

    @Test fun seekTargetIsAbsoluteOtherwise() {
        val mapped = BookPosition(1, Assumption.ASSUMED_ABSOLUTE, null)
        assertEquals(SeekTarget.Seek(80 * 60_000L), BookTime.seekTarget(chapters, mapped, 80 * 60_000L))
    }
}

class TessLanguagesTest {
    private val dir = File("/data/files")

    @Test fun allowlistAndPath() {
        assertEquals(File("/data/files/tessdata/eng.traineddata").path, TessLanguages.trainedData(dir, "eng")?.path)
        assertEquals(File("/data/files/tessdata/deu.traineddata").path, TessLanguages.trainedData(dir, "deu")?.path)
    }

    @Test fun rejectsAnythingElse() {
        for (bad in listOf("fra", "../eng", "eng/../../x", "", "ENG", "eng.traineddata", "/etc/passwd", "deu\u0000"))
            assertNull(TessLanguages.trainedData(dir, bad), bad)
    }

    @Test fun languagesAndUrl() {
        assertEquals("eng", TessLanguages.forBook(Language.EN))
        assertEquals("deu", TessLanguages.forBook(Language.DE))
        assertEquals("https://github.com/tesseract-ocr/tessdata_fast/raw/main/deu.traineddata", TessLanguages.url("deu"))
        assertTrue(Language.entries.all { TessLanguages.forBook(it) in TessLanguages.ALLOWED })
    }
}

class ImagePrepTest {
    @Test fun sampleSizeNeverGoesBelowTarget() {
        assertEquals(1, ImagePrep.sampleSize(1200, 1800))
        assertEquals(1, ImagePrep.sampleSize(4000, 3000))
        assertEquals(2, ImagePrep.sampleSize(5000, 4000))
        assertEquals(4, ImagePrep.sampleSize(9600, 7200))
    }

    @Test fun scaledSizeKeepsAspect() {
        assertEquals(1200 to 1800, ImagePrep.scaledSize(1200, 1800))
        assertEquals(2400 to 1800, ImagePrep.scaledSize(4000, 3000))
        assertEquals(1800 to 2400, ImagePrep.scaledSize(3000, 4000))
    }

    @Test fun exifRotation() {
        assertEquals(90, ImagePrep.rotationDegrees(androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90))
        assertEquals(180, ImagePrep.rotationDegrees(androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180))
        assertEquals(270, ImagePrep.rotationDegrees(androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270))
        assertEquals(0, ImagePrep.rotationDegrees(androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL))
    }
}

class PageMatchingTest {
    @Test fun tesseractTsvBecomesFilteredQueryText() {
        val page = PageFilter.parseTsv(javaClass.getResource("/en_p002.ocr.tsv")!!.readText())
        val text = PageMatching.queryText(page)
        assertFalse(text.contains("PRIDE"))
        assertTrue(text.startsWith("admiration. It was generally evident,"))
        assertEquals(page.lines.size - 1, text.lines().size)
    }

    @Test fun queryTextOfEmptyPageIsEmpty() {
        assertEquals("", PageMatching.queryText(OcrPage(100, 100, listOf<OcrLine>())))
    }

    @Test fun candidatesAreRankedDedupedAndCapped() {
        val r = (1..12).map { MatchResult(it * 1000L, it / 12.0, "w1 w2") } + MatchResult(3000, 0.99, "dup")
        val c = PageMatching.candidates(r)
        assertEquals(8, c.size)
        assertEquals(listOf(12000L, 3000L), c.take(2).map { it.bookMs })
        assertEquals(0.99, c[1].score, 1e-9) // the duplicate start keeps its best score
        assertEquals(c.map { it.score }.sortedDescending(), c.map { it.score })
        assertEquals(c.size, c.map { it.bookMs }.distinct().size)
    }

    @Test fun equalScoresKeepEarlierFirstAndSnippetIsShort() {
        val long = (1..40).joinToString(" ") { "w$it" }
        val c = PageMatching.candidates(listOf(MatchResult(9000, 0.8, long), MatchResult(2000, 0.8, "a b")))
        assertEquals(listOf(2000L, 9000L), c.map { it.bookMs })
        assertTrue(c[1].snippet.endsWith("\u2026"))
        assertEquals(15, c[1].snippet.split(' ').size)
    }
}
