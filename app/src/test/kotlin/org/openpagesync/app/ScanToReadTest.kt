package org.openpagesync.app

import org.openpagesync.matcher.OcrWord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScanToReadTest {
    private val total = 90_000
    private fun target(pos: Int, words: List<String> = listOf("one", "two", "three")) = ScanTarget(pos, total, words)

    private fun frame(scanned: Int?, body: Int = 300, words: List<OcrWord> = emptyList()) =
        FrameInput(scanned, body, words, 1000, 2000, 0, 500, 1000)

    // ---- page delta ----

    @Test fun ocrWordsPerPageIsClamped() {
        assertEquals(250.0, PageDelta.wordsPerPage(250, total, null))
        assertEquals(800.0, PageDelta.wordsPerPage(2000, total, 100))
        assertEquals(80.0, PageDelta.wordsPerPage(40, total, null)) // 40 is usable, clamped up to 80
    }

    @Test fun pageCountIsOnlyTheFallback() {
        assertEquals(300.0, PageDelta.wordsPerPage(5, 90_000, 300))
        assertEquals(250.0, PageDelta.wordsPerPage(250, 90_000, 300)) // ocr wins over the page count
        assertNull(PageDelta.wordsPerPage(5, 90_000, null))
        assertNull(PageDelta.wordsPerPage(5, 90_000, 0))
        assertNull(PageDelta.wordsPerPage(5, 0, 300))
    }

    @Test fun pagesAreSigned() {
        assertEquals(3.0, PageDelta.pages(1000, 100, 300.0))
        assertEquals(-2.0, PageDelta.pages(100, 700, 300.0))
    }

    @Test fun medianOddAndEven() {
        assertEquals(3.0, PageDelta.median(listOf(9.0, 1.0, 3.0)))
        assertEquals(2.5, PageDelta.median(listOf(1.0, 2.0, 3.0, 4.0)))
    }

    // ---- throttle ----

    @Test fun throttleAllowsOneRunAtATimeAndSpacesThem() {
        val t = FrameThrottle(1000)
        assertTrue(t.tryStart(0))
        assertFalse(t.tryStart(5000)) // still busy
        t.finish()
        assertFalse(t.tryStart(500)) // too soon
        assertTrue(t.tryStart(1000))
    }

    // ---- state machine ----

    @Test fun startsScanning() {
        assertEquals(ScanGuidance.Scanning, ScanTracker(target(1000), null).guidance)
    }

    @Test fun flipForwardWhenBehind() {
        val g = ScanTracker(target(1500), null).onFrame(frame(300, body = 300))
        assertEquals(ScanGuidance.FlipForward(4, 300f / total, 1500f / total), g)
    }

    @Test fun flipBackWhenAhead() {
        val g = ScanTracker(target(300), null).onFrame(frame(1500, body = 300))
        assertEquals(ScanGuidance.FlipBack(4, 1500f / total, 300f / total), g)
    }

    @Test fun almostThereWithinOnePage() {
        val fwd = ScanTracker(target(1400), null).onFrame(frame(1000))
        assertIs<ScanGuidance.AlmostThere>(fwd)
        assertEquals(FlipDirection.FORWARD, fwd.direction)
        val back = ScanTracker(target(1000), null).onFrame(frame(1400))
        assertEquals(FlipDirection.BACK, (back as ScanGuidance.AlmostThere).direction)
    }

    @Test fun flipPagesNeverBelowTwoOutsideAlmostThere() {
        val g = ScanTracker(target(1000 + 460), null).onFrame(frame(1000, body = 300)) // 1.53 pages
        assertEquals(2, (g as ScanGuidance.FlipForward).pages)
    }

    @Test fun pageCountFallbackWhenOcrUnusable() {
        // 90000 words / 300 pages = 300 per page; 1200 words ahead = 4 pages
        val g = ScanTracker(target(1500), 300).onFrame(frame(300, body = 3))
        assertEquals(4, (g as ScanGuidance.FlipForward).pages)
    }

    @Test fun defaultWordsPerPageWithoutAnyInfo() {
        val g = ScanTracker(target(1500), null).onFrame(frame(300, body = 3))
        assertEquals(4, (g as ScanGuidance.FlipForward).pages) // default 300
    }

    @Test fun smoothingMedianAcrossFrames() {
        val t = ScanTracker(target(3000), null)
        t.onFrame(frame(0))   // 10 pages
        t.onFrame(frame(0))   // 10
        t.onFrame(frame(0))   // 10
        val g = t.onFrame(frame(2100)) // one jittery frame: raw 3 pages, median still 10
        assertEquals(10, (g as ScanGuidance.FlipForward).pages)
    }

    @Test fun windowKeepsOnlyRecentFrames() {
        val t = ScanTracker(target(3000), null, windowSize = 3)
        repeat(3) { t.onFrame(frame(0)) } // 10 pages
        var g: ScanGuidance = ScanGuidance.Scanning
        repeat(3) { g = t.onFrame(frame(1800)) } // 4 pages, old frames pushed out
        assertEquals(4, (g as ScanGuidance.FlipForward).pages)
    }

    @Test fun noMatchAfterThreeConsecutiveFailures() {
        val t = ScanTracker(target(1000), null)
        assertEquals(ScanGuidance.Scanning, t.onFrame(frame(null)))
        assertEquals(ScanGuidance.Scanning, t.onFrame(frame(null)))
        assertEquals(ScanGuidance.NoMatch, t.onFrame(frame(null)))
        assertIs<ScanGuidance.FlipForward>(t.onFrame(frame(0))) // a match recovers
    }

    @Test fun aFailureAmongMatchesKeepsTheLastGuidanceAndResetsTheCount() {
        val t = ScanTracker(target(3000), null)
        val first = t.onFrame(frame(0))
        assertEquals(first, t.onFrame(frame(null)))
        assertEquals(first, t.onFrame(frame(null)))
        t.onFrame(frame(0))
        assertEquals(first, t.onFrame(frame(null))) // count restarted
    }

    // ---- matched + highlights ----

    private fun w(text: String, left: Int, top: Int, width: Int = 60, height: Int = 20) = OcrWord(left, top, width, height, text)

    private val lineOne = listOf(w("Alles", 10, 100), w("war", 80, 100), w("still", 150, 100), w("im", 220, 100))
    private val lineTwo = listOf(w("Haus,", 10, 130), w("als", 80, 130), w("Effi", 150, 130), w("kam.", 220, 130))

    @Test fun matchedWhenTargetSentenceIsOnThePage() {
        val tr = target(1000, listOf("alles", "war", "still", "im", "haus", "als", "effi", "kam"))
        val g = ScanTracker(tr, null).onFrame(FrameInput(1000, 300, lineOne + lineTwo, 400, 800, 0, 400, 800))
        assertIs<ScanGuidance.Matched>(g)
        assertEquals(2, g.highlights.size)
        assertEquals(10f / 400, g.highlights[0].left)
        assertEquals(280f / 400, g.highlights[0].right)
        assertEquals(100f / 800, g.highlights[0].top)
        assertEquals("Alles war still im Haus, als Effi kam.", g.matchedSnippet)
        assertEquals(1000f / total, g.targetProgress)
    }

    @Test fun notMatchedWhenSentenceIsMissingButPageIsNear() {
        val tr = target(1100, listOf("completely", "different", "words", "on", "this", "other", "page"))
        val g = ScanTracker(tr, null).onFrame(FrameInput(1000, 300, lineOne + lineTwo, 400, 800, 0, 400, 800))
        assertIs<ScanGuidance.AlmostThere>(g)
    }

    @Test fun sentenceWordsFarAwayDoNotMatch() {
        val tr = target(5000, listOf("alles", "war", "still", "im", "haus", "als", "effi", "kam"))
        val g = ScanTracker(tr, null).onFrame(FrameInput(1000, 300, lineOne + lineTwo, 400, 800, 0, 400, 800))
        assertIs<ScanGuidance.FlipForward>(g)
    }

    @Test fun findToleratesOcrTyposAndExtraWords() {
        val words = listOf(w("Kapitel", 10, 50), w("Alles", 10, 100), w("warr", 80, 100), w("stil", 150, 100), w("im", 220, 100),
            w("Haus", 10, 130), w("als", 80, 130), w("Effi", 150, 130), w("kam", 220, 130), w("Danach", 10, 160))
        val found = TargetSentence.find(listOf("alles", "war", "still", "im", "haus", "als", "effi", "kam"), words)
        assertEquals("Alles", found.first().text)
        assertEquals("kam", found.last().text)
        assertEquals(8, found.size)
    }

    @Test fun findReturnsNothingBelowCoverage() {
        assertTrue(TargetSentence.find(listOf("alpha", "beta", "gamma", "delta", "omega"), lineOne + lineTwo).isEmpty())
        assertTrue(TargetSentence.find(listOf("a", "b"), lineOne).isEmpty()) // too short to trust
        assertTrue(TargetSentence.find(listOf("alles", "war", "still"), emptyList()).isEmpty())
    }

    @Test fun groupLinesMergesWordsPerLine() {
        val rects = TargetSentence.groupLines(lineOne + lineTwo)
        assertEquals(listOf(PixelRect(10f, 100f, 280f, 120f), PixelRect(10f, 130f, 280f, 150f)), rects)
    }

    @Test fun groupLinesSplitsOnLargeGapAndSlightlyUnevenBoxes() {
        val words = listOf(w("a", 10, 100), w("b", 80, 103, height = 18), w("far", 900, 100), w("next", 10, 140))
        val rects = TargetSentence.groupLines(words)
        assertEquals(3, rects.size)
        assertEquals(PixelRect(10f, 100f, 140f, 121f), rects[0])
    }

    // ---- coordinate mapping ----

    private fun assertRect(expected: HighlightRect, actual: HighlightRect?) {
        assertNotNull(actual)
        fun near(a: Float, b: Float) = assertTrue(kotlin.math.abs(a - b) < 1e-4f, "expected $expected got $actual")
        near(expected.left, actual.left); near(expected.top, actual.top)
        near(expected.right, actual.right); near(expected.bottom, actual.bottom)
    }

    // image 400x200 as delivered; view has the same aspect as the upright image so there is no crop
    private val box = PixelRect(40f, 20f, 120f, 60f)

    @Test fun mapRotation0() =
        assertRect(HighlightRect(0.1f, 0.1f, 0.3f, 0.3f), ImageToPreview.map(box, 400, 200, 0, 800, 400))

    @Test fun mapRotation90() {
        // upright is 200x400: (x,y) -> (200 - y, x)
        assertRect(HighlightRect(140f / 200, 40f / 400, 180f / 200, 120f / 400), ImageToPreview.map(box, 400, 200, 90, 200, 400))
    }

    @Test fun mapRotation180() =
        assertRect(HighlightRect(280f / 400, 140f / 200, 360f / 400, 180f / 200), ImageToPreview.map(box, 400, 200, 180, 400, 200))

    @Test fun mapRotation270() {
        // upright 200x400: (x,y) -> (y, 400 - x)
        assertRect(HighlightRect(20f / 200, 280f / 400, 60f / 200, 360f / 400), ImageToPreview.map(box, 400, 200, 270, 200, 400))
    }

    @Test fun rotationIsModulo360() =
        assertEquals(ImageToPreview.map(box, 400, 200, 90, 200, 400), ImageToPreview.map(box, 400, 200, -270, 200, 400))

    @Test fun uprightSizeSwapsFor90And270() {
        assertEquals(400 to 200, ImageToPreview.uprightSize(400, 200, 0))
        assertEquals(200 to 400, ImageToPreview.uprightSize(400, 200, 90))
        assertEquals(400 to 200, ImageToPreview.uprightSize(400, 200, 180))
        assertEquals(200 to 400, ImageToPreview.uprightSize(400, 200, 270))
    }

    @Test fun centerCropWhenViewIsNarrowerThanImage() {
        // image 400x200 shown in a 200x200 view: scale 1, 100px cropped off each side
        assertRect(HighlightRect(0f, 0f, 0.5f, 0.5f), ImageToPreview.map(PixelRect(100f, 0f, 200f, 100f), 400, 200, 0, 200, 200))
        // a box inside the visible middle
        assertRect(HighlightRect(0.25f, 0.25f, 0.75f, 0.5f), ImageToPreview.map(PixelRect(150f, 50f, 250f, 100f), 400, 200, 0, 200, 200))
    }

    @Test fun centerCropWhenViewIsTallerThanImage() {
        // image 200x200 in a 100x200 view: scale 1, 50px cropped off left and right
        assertRect(HighlightRect(0.1f, 0f, 0.6f, 0.5f), ImageToPreview.map(PixelRect(60f, 0f, 110f, 100f), 200, 200, 0, 100, 200))
        // a box that straddles the cropped edge is clamped to the viewport
        assertRect(HighlightRect(0f, 0f, 0.5f, 0.5f), ImageToPreview.map(PixelRect(0f, 0f, 100f, 100f), 200, 200, 0, 100, 200))
    }

    @Test fun scaleUpWithCrop() {
        // image 100x100 in a 200x100 view: scale 2 (width), vertical crop of 50px each side in view px... (100*2-100)/2 = 50
        val r = ImageToPreview.map(PixelRect(0f, 25f, 100f, 75f), 100, 100, 0, 200, 100)
        assertRect(HighlightRect(0f, 0f, 1f, 1f), r) // y: 25*2-50=0 .. 75*2-50=100
    }

    @Test fun rectOutsideTheViewportIsDropped() {
        assertNull(ImageToPreview.map(PixelRect(0f, 0f, 50f, 50f), 400, 200, 0, 200, 200))
        assertNull(ImageToPreview.map(box, 0, 200, 0, 200, 200))
    }

    @Test fun rotatedFrameHighlightsUseRotation() {
        val tr = target(1000, listOf("alles", "war", "still", "im"))
        // delivered 800x400 image turned 90 clockwise -> upright 400x800 shown in a 400x800 view
        val g = ScanTracker(tr, null).onFrame(FrameInput(1000, 300, lineOne, 800, 400, 90, 400, 800)) as ScanGuidance.Matched
        assertRect(HighlightRect((400f - 120f) / 400, 10f / 800, (400f - 100f) / 400, 280f / 800), g.highlights.single())
    }
}
