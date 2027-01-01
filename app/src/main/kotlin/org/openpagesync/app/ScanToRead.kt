package org.openpagesync.app

import org.openpagesync.matcher.Matcher
import org.openpagesync.matcher.OcrWord
import org.openpagesync.matcher.Text
import org.openpagesync.matcher.WordIndex
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/* Scan to read: pure logic (no android). The player position is only ever read here, never changed. */

enum class FlipDirection { FORWARD, BACK }

/** A box in pixels of the OCR image. */
data class PixelRect(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** A box in the preview viewport, each side 0..1 (fraction of the viewport width / height). */
data class HighlightRect(val left: Float, val top: Float, val right: Float, val bottom: Float)

sealed interface ScanGuidance {
    data object Scanning : ScanGuidance
    data class FlipForward(val pages: Int, val scannedProgress: Float, val targetProgress: Float) : ScanGuidance
    data class FlipBack(val pages: Int, val scannedProgress: Float, val targetProgress: Float) : ScanGuidance
    data class AlmostThere(val direction: FlipDirection, val scannedProgress: Float, val targetProgress: Float) : ScanGuidance
    data class Matched(val highlights: List<HighlightRect>, val matchedSnippet: String, val targetProgress: Float) : ScanGuidance
    data object NoMatch : ScanGuidance
}

/** Where the audio is, in words of the transcript. [passageWords] are the last words heard, normalized. */
data class ScanTarget(val targetWordPos: Int, val totalWords: Int, val passageWords: List<String>) {
    companion object {
        const val SENTENCE_WORDS = 12

        fun build(index: WordIndex, matcher: Matcher, targetBookMs: Long): ScanTarget {
            val passage = matcher.passageEndingAt(targetBookMs)
            return ScanTarget(index.positionAt(targetBookMs), index.wordCount, Text.words(passage.text).takeLast(SENTENCE_WORDS))
        }
    }
}

/** Everything the tracker needs to know about one analysed frame. The OCR image is upright (already rotated). */
class FrameInput(
    /** transcript word position of the best match, null when nothing matched. */
    val scannedWordPos: Int?,
    /** words in the page body after filtering */
    val bodyWordCount: Int,
    val words: List<OcrWord>,
    val imageWidth: Int,
    val imageHeight: Int,
    /** clockwise degrees the image must be rotated to be upright; 0 when it already is */
    val rotationDegrees: Int,
    val viewWidth: Int,
    val viewHeight: Int,
)

object PageDelta {
    const val MIN_WORDS_PER_PAGE = 80.0
    const val MAX_WORDS_PER_PAGE = 800.0
    /** fewer OCR body words than this means the frame is not a usable measure of a page. */
    const val MIN_USABLE_OCR_WORDS = 30
    const val DEFAULT_WORDS_PER_PAGE = 300.0

    /** Words on one page: the OCR body count (clamped) if usable, else total / pageCount, else null. */
    fun wordsPerPage(ocrBodyWords: Int, totalWords: Int, pageCount: Int?): Double? {
        if (ocrBodyWords >= MIN_USABLE_OCR_WORDS) {
            return ocrBodyWords.toDouble().coerceIn(MIN_WORDS_PER_PAGE, MAX_WORDS_PER_PAGE)
        }
        if (pageCount != null && pageCount > 0 && totalWords > 0) return totalWords.toDouble() / pageCount
        return null
    }

    /** Signed pages from the scanned page to the target: positive = turn forward. */
    fun pages(targetWordPos: Int, scannedWordPos: Int, wordsPerPage: Double): Double =
        (targetWordPos - scannedWordPos) / wordsPerPage

    fun median(values: Collection<Double>): Double {
        require(values.isNotEmpty())
        val s = values.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2
    }
}

/** Rate limit for the live OCR: one run at a time, at least [minIntervalMs] between starts. */
class FrameThrottle(private val minIntervalMs: Long = 1000) {
    private var busy = false
    private var lastStart = Long.MIN_VALUE

    @Synchronized
    fun tryStart(nowMs: Long): Boolean {
        if (busy) return false
        if (lastStart != Long.MIN_VALUE && nowMs - lastStart < minIntervalMs) return false
        busy = true
        lastStart = nowMs
        return true
    }

    @Synchronized
    fun finish() { busy = false }
}

/** Frame by frame: smooths the page estimate and decides what to tell the reader. */
class ScanTracker(
    private val target: ScanTarget,
    private val bookPageCount: Int?,
    private val windowSize: Int = 5,
    private val noMatchAfter: Int = 3,
) {
    /** within this many pages of the target the reader only has to turn one page (or is on the right one). */
    private val nearPages = 1.5
    private val pageWindow = ArrayDeque<Double>()
    private val wppWindow = ArrayDeque<Double>()
    private var misses = 0

    var guidance: ScanGuidance = ScanGuidance.Scanning
        private set

    private fun push(w: ArrayDeque<Double>, v: Double) {
        w.addLast(v)
        while (w.size > windowSize) w.removeFirst()
    }

    fun onFrame(f: FrameInput): ScanGuidance {
        val scanned = f.scannedWordPos
        if (scanned == null) {
            misses++
            if (misses >= noMatchAfter) guidance = ScanGuidance.NoMatch
            return guidance
        }
        misses = 0
        val wpp = PageDelta.wordsPerPage(f.bodyWordCount, target.totalWords, bookPageCount) ?: PageDelta.DEFAULT_WORDS_PER_PAGE
        push(wppWindow, wpp)
        val smoothWpp = PageDelta.median(wppWindow)
        val raw = PageDelta.pages(target.targetWordPos, scanned, smoothWpp)
        push(pageWindow, raw)
        val smooth = PageDelta.median(pageWindow)

        val total = max(1, target.totalWords).toFloat()
        val sp = (scanned / total).coerceIn(0f, 1f)
        val tp = (target.targetWordPos / total).coerceIn(0f, 1f)

        if (abs(raw) < nearPages) {
            val boxes = TargetSentence.find(target.passageWords, f.words)
            if (boxes.isNotEmpty()) {
                val lines = TargetSentence.groupLines(boxes)
                val mapped = lines.mapNotNull {
                    ImageToPreview.map(it, f.imageWidth, f.imageHeight, f.rotationDegrees, f.viewWidth, f.viewHeight)
                }
                guidance = ScanGuidance.Matched(mapped, boxes.joinToString(" ") { it.text }, tp)
                return guidance
            }
        }
        val dir = if (smooth >= 0) FlipDirection.FORWARD else FlipDirection.BACK
        guidance = if (abs(smooth) < nearPages) {
            ScanGuidance.AlmostThere(dir, sp, tp)
        } else {
            val n = abs(smooth).roundToInt().coerceAtLeast(2)
            if (dir == FlipDirection.FORWARD) ScanGuidance.FlipForward(n, sp, tp) else ScanGuidance.FlipBack(n, sp, tp)
        }
        return guidance
    }
}

object TargetSentence {
    private const val MIN_SIMILARITY = 0.75
    private const val MIN_COVERAGE = 0.6

    /**
     * The OCR words (reading order) that best line up with [target]: the window of the page where most target words
     * appear, cut back to its first and last matching word. Empty when fewer than 60% of the target words are found.
     */
    fun find(target: List<String>, words: List<OcrWord>): List<OcrWord> {
        if (target.size < 3 || words.isEmpty()) return emptyList()
        val toks = ArrayList<Pair<String, Int>>()
        words.forEachIndexed { i, w -> Text.words(w.text).forEach { toks.add(it to i) } }
        if (toks.isEmpty()) return emptyList()
        val win = target.size + 3

        fun matchedIn(a: Int): List<Int> {
            val end = min(toks.size, a + win)
            val used = BooleanArray(end - a)
            val hits = ArrayList<Int>()
            for (t in target) {
                val j = (0 until end - a).firstOrNull { !used[it] && Text.isSimilar(t, toks[a + it].first, MIN_SIMILARITY) }
                if (j != null) { used[j] = true; hits.add(a + j) }
            }
            return hits
        }

        var bestHits: List<Int> = emptyList()
        for (a in 0..max(0, toks.size - win)) {
            val hits = matchedIn(a)
            if (hits.size > bestHits.size) bestHits = hits
        }
        if (bestHits.size < target.size * MIN_COVERAGE) return emptyList()
        // a short word (the, of, im) that matched far from the others is a stray hit: trim such ends
        val hits = ArrayDeque(bestHits.sorted())
        while (hits.size > 1 && toks[hits.first()].first.length < 3 && hits[1] - hits.first() > 2) hits.removeFirst()
        while (hits.size > 1 && toks[hits.last()].first.length < 3 && hits.last() - hits[hits.size - 2] > 2) hits.removeLast()
        val firstWord = toks[hits.first()].second
        val lastWord = toks[hits.last()].second
        return words.subList(firstWord, lastWord + 1)
    }

    /** Merges consecutive words on the same text line into one box per line. */
    fun groupLines(words: List<OcrWord>): List<PixelRect> {
        val out = ArrayList<PixelRect>()
        var cur: PixelRect? = null
        var curH = 0
        for (w in words) {
            val c = cur
            val sameLine = c != null && run {
                val overlap = min(c.bottom, w.bottom.toFloat()) - max(c.top, w.top.toFloat())
                val h = min(curH, w.height).coerceAtLeast(1)
                overlap > 0.5f * h && w.left >= c.left && w.left - c.right <= 3f * max(curH, w.height)
            }
            if (c != null && sameLine) {
                cur = PixelRect(c.left, min(c.top, w.top.toFloat()), max(c.right, w.right.toFloat()), max(c.bottom, w.bottom.toFloat()))
                curH = max(curH, w.height)
            } else {
                if (c != null) out.add(c)
                cur = PixelRect(w.left.toFloat(), w.top.toFloat(), w.right.toFloat(), w.bottom.toFloat())
                curH = w.height
            }
        }
        cur?.let(out::add)
        return out
    }
}

/**
 * Image pixels to preview viewport. The image is [imageWidth] x [imageHeight] as delivered, and [rotationDegrees]
 * is the clockwise rotation (0/90/180/270) that makes it upright. The preview shows the upright image scaled to
 * fill the viewport and center-cropped (PreviewView FILL_CENTER). Output is normalized to the viewport.
 */
object ImageToPreview {
    fun uprightSize(imageWidth: Int, imageHeight: Int, rotationDegrees: Int): Pair<Int, Int> =
        if (normalize(rotationDegrees) % 180 == 90) imageHeight to imageWidth else imageWidth to imageHeight

    private fun normalize(deg: Int): Int {
        val d = ((deg % 360) + 360) % 360
        require(d % 90 == 0) { "rotation must be a multiple of 90" }
        return d
    }

    /** a point of the delivered image -> the same point in the upright image */
    fun upright(x: Float, y: Float, imageWidth: Int, imageHeight: Int, rotationDegrees: Int): Pair<Float, Float> =
        when (normalize(rotationDegrees)) {
            90 -> (imageHeight - y) to x
            180 -> (imageWidth - x) to (imageHeight - y)
            270 -> y to (imageWidth - x)
            else -> x to y
        }

    /** A viewport point (0..1) of an image point; not clamped. */
    fun point(x: Float, y: Float, imageWidth: Int, imageHeight: Int, rotationDegrees: Int, viewWidth: Int, viewHeight: Int): Pair<Float, Float> {
        val (uw, uh) = uprightSize(imageWidth, imageHeight, rotationDegrees)
        val (ux, uy) = upright(x, y, imageWidth, imageHeight, rotationDegrees)
        val scale = max(viewWidth.toFloat() / uw, viewHeight.toFloat() / uh)
        val offX = (viewWidth - uw * scale) / 2f
        val offY = (viewHeight - uh * scale) / 2f
        return ((ux * scale + offX) / viewWidth) to ((uy * scale + offY) / viewHeight)
    }

    /** The rectangle in the viewport, clamped to it; null if it lies fully outside (cropped away) or sizes are unknown. */
    fun map(r: PixelRect, imageWidth: Int, imageHeight: Int, rotationDegrees: Int, viewWidth: Int, viewHeight: Int): HighlightRect? {
        if (imageWidth <= 0 || imageHeight <= 0 || viewWidth <= 0 || viewHeight <= 0) return null
        val (x1, y1) = point(r.left, r.top, imageWidth, imageHeight, rotationDegrees, viewWidth, viewHeight)
        val (x2, y2) = point(r.right, r.bottom, imageWidth, imageHeight, rotationDegrees, viewWidth, viewHeight)
        val l = min(x1, x2).coerceIn(0f, 1f)
        val rr = max(x1, x2).coerceIn(0f, 1f)
        val t = min(y1, y2).coerceIn(0f, 1f)
        val b = max(y1, y2).coerceIn(0f, 1f)
        if (rr <= l || b <= t) return null
        return HighlightRect(l, t, rr, b)
    }
}
