package org.openpagesync.app

import org.openpagesync.matcher.TranscriptWord
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NaturalSortTest {
    private fun sorted(vararg s: String) = s.sortedWith(NaturalSort)

    @Test
    fun digitRunsCompareByValue() {
        assertEquals(
            listOf("chapter 1.mp3", "chapter 2.mp3", "chapter 10.mp3", "chapter 11.mp3"),
            sorted("chapter 10.mp3", "chapter 2.mp3", "chapter 11.mp3", "chapter 1.mp3"),
        )
    }

    @Test
    fun ignoresCaseAndHandlesLeadingZeros() {
        assertEquals(listOf("a2", "A10", "a010x"), sorted("a010x", "A10", "a2"))
        assertEquals(listOf("01 intro", "02 one", "10 ten"), sorted("10 ten", "01 intro", "02 one"))
    }

    @Test
    fun prefixSortsFirstAndOrderIsTotal() {
        assertEquals(listOf("book", "book 1", "book 1a"), sorted("book 1a", "book", "book 1"))
        assertEquals(0, NaturalSort.compare("same", "same"))
        assertTrue(NaturalSort.compare("x01", "x1") != 0)
    }
}

class VoskJsonTest {
    @Test
    fun parsesWordsAndShiftsByOffset() {
        val json = """{"result":[{"conf":1.0,"end":1.5,"start":0.5,"word":"hello"},
            {"conf":0.9,"end":2.004,"start":1.6,"word":"world"}],"text":"hello world"}"""
        assertEquals(
            listOf(TranscriptWord("hello", 10_500, 11_500), TranscriptWord("world", 11_600, 12_004)),
            VoskJson.words(json, 10_000),
        )
    }

    @Test
    fun resultsWithoutWordsGiveNothing() {
        assertEquals(emptyList(), VoskJson.words("""{"text":""}""", 0))
        assertEquals(emptyList(), VoskJson.words("""{"partial":"x"}""", 0))
        assertEquals(emptyList(), VoskJson.words("""{"result":[],"text":""}""", 5))
    }

    @Test
    fun skipsMalformedEntries() {
        val json = """{"result":[{"word":"ok","start":1,"end":2},{"word":"","start":2,"end":3},{"start":3,"end":4}]}"""
        assertEquals(listOf(TranscriptWord("ok", 1000, 2000)), VoskJson.words(json, 0))
    }
}

class ResumePlanTest {
    private val durations = listOf(60_000L, 120_000L, 30_000L) // offsets 0, 60k, 180k; total 210k

    @Test
    fun emptyIndexStartsAtTheBeginning() {
        val p = ResumePlan.compute(durations, 0)
        assertEquals(ResumePlan(0, 0, 0, 0, false), p)
    }

    @Test
    fun resumesInsideTheRightFile() {
        val p = ResumePlan.compute(durations, 100_000)
        assertEquals(1, p.fileIndex)
        assertEquals(60_000, p.fileOffsetMs)
        assertEquals(40_000, p.seekMs)
        assertEquals(100_000, p.skipBeforeMs)
        assertFalse(p.finished)
    }

    @Test
    fun fileBoundaryGoesToTheNextFile() {
        val p = ResumePlan.compute(durations, 60_000)
        assertEquals(1, p.fileIndex)
        assertEquals(0, p.seekMs)
    }

    @Test
    fun everythingStoredIsFinished() {
        assertTrue(ResumePlan.compute(durations, 210_000).finished)
    }

    @Test
    fun resumeDoesNotDuplicateWords() {
        // run 1 stored words up to 5.4 s, then the app was killed. the checkpoint is gone, the index is not.
        val stored = mutableListOf(
            TranscriptWord("one", 1000, 1400), TranscriptWord("two", 1500, 2000), TranscriptWord("three", 4800, 5400),
        )
        val plan = ResumePlan.compute(durations, stored.last().e)
        // run 2 seeks to 5.4 s, lands on a frame a bit earlier and re-recognizes the tail of "three"
        val recognized = listOf(
            TranscriptWord("three", 4800, 5400), TranscriptWord("four", 5600, 6000), TranscriptWord("five", 6100, 6500),
        )
        stored += ResumePlan.dropStored(recognized, plan.skipBeforeMs)
        assertEquals(listOf("one", "two", "three", "four", "five"), stored.map { it.w })
        assertEquals(stored.sortedBy { it.s }, stored)
    }

    @Test
    fun noSkipOnFreshRun() {
        val words = listOf(TranscriptWord("a", 0, 100))
        assertEquals(words, ResumePlan.dropStored(words, 0))
    }
}

class LanguageTest {
    @Test
    fun germanLocaleDefaultsToGerman() {
        assertEquals(Language.DE, Language.defaultFor("de"))
        assertEquals(Language.DE, Language.defaultFor("de-AT"))
        assertEquals(Language.DE, Language.defaultFor("DE_CH"))
    }

    @Test
    fun everythingElseDefaultsToEnglish() {
        assertEquals(Language.EN, Language.defaultFor("en"))
        assertEquals(Language.EN, Language.defaultFor("fr"))
        assertEquals(Language.EN, Language.defaultFor(""))
        assertEquals(Language.EN, Language.defaultFor(null))
    }

    @Test
    fun modelUrlsPointAtTheVoskSite() {
        assertEquals("https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip", Language.EN.modelUrl)
        assertEquals("https://alphacephei.com/vosk/models/vosk-model-small-de-0.15.zip", Language.DE.modelUrl)
    }
}

class LibraryJsonTest {
    @Test
    fun roundTrip() {
        val books = listOf(
            Book(
                "id1", "A \"quoted\" title", Language.DE,
                listOf(BookFile("content://x/1", "01.mp3", 60_000), BookFile("content://x/2", "02.mp3", 90_000)),
                TranscriptionStatus.FAILED, 61_000, 1, 1000, 40, "download failed", "content://x",
            ),
            Book("id2", "Plain", Language.EN, emptyList()),
        )
        assertEquals(books, LibraryJson.read(LibraryJson.write(books)))
    }

    @Test
    fun statusLabels() {
        val files = listOf(BookFile("u", "f", 100_000))
        val b = Book("i", "t", Language.EN, files)
        assertEquals("Not started", b.statusLabel)
        assertEquals("Waiting for model", b.copy(status = TranscriptionStatus.WAITING_FOR_MODEL).statusLabel)
        assertEquals("Waiting for model (42%)", b.copy(status = TranscriptionStatus.WAITING_FOR_MODEL, modelPercent = 42).statusLabel)
        assertEquals("Transcribing 25%", b.copy(status = TranscriptionStatus.TRANSCRIBING, processedMs = 25_000).statusLabel)
        assertEquals("Paused at 50%", b.copy(status = TranscriptionStatus.PAUSED, processedMs = 50_000).statusLabel)
        assertEquals("Done", b.copy(status = TranscriptionStatus.DONE).statusLabel)
        assertEquals("Failed: no space", b.copy(status = TranscriptionStatus.FAILED, failReason = "no space").statusLabel)
    }
}

class ZipSlipTest {
    @Test
    fun rejectsEscapingEntries() {
        val dir = File(System.getProperty("java.io.tmpdir"), "zip-slip-test").apply { mkdirs() }
        assertNull(safeZipTarget(dir, "../evil.txt"))
        assertNull(safeZipTarget(dir, "a/../../evil.txt"))
        // an absolute-looking name is appended below the target, so it cannot escape either
        assertTrue(safeZipTarget(dir, "/etc/passwd")!!.path.startsWith(dir.canonicalPath))
        assertNotNull(safeZipTarget(dir, "model/am/final.mdl"))
        assertNotNull(safeZipTarget(dir, "model/"))
    }
}
