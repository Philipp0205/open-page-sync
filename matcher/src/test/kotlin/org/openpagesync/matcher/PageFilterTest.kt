package org.openpagesync.matcher

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PageFilterTest {
    private val w = 1000
    private val h = 1600

    private fun body(n: Int, startTop: Int = 400, pitch: Int = 40): List<OcrLine> =
        (0 until n).map { OcrLine(1, 150, startTop + it * pitch, 700, 30, "body line number $it of the text") }

    @Test fun dropsFarSideBlockBleedThrough() {
        val side = OcrLine(9, 930, 500, 60, 300, "bleed through")
        val kept = PageFilter.filter(OcrPage(w, h, body(10) + side))
        assertTrue(kept.none { it.block == 9 })
        assertEquals(10, kept.size)
    }

    @Test fun keepsBlocksInsideColumn() {
        val second = (0 until 4).map { OcrLine(2, 160, 820 + it * 40, 680, 30, "second paragraph $it") }
        val kept = PageFilter.filter(OcrPage(w, h, body(8) + second))
        assertEquals(12, kept.size)
    }

    @Test fun dropsRunningHeaderAboveBigGap() {
        val header = OcrLine(0, 400, 80, 200, 30, "PRIDE AND PREJUDICE")
        val lines = listOf(header) + body(12, startTop = 300)
        val kept = PageFilter.filter(OcrPage(w, h, lines))
        assertTrue(header !in kept)
        assertEquals(12, kept.size)
    }

    @Test fun keepsFirstBodyLineWhenNoGap() {
        // header-like line at normal spacing: conservative, keep it
        val lines = body(12, startTop = 100)
        assertEquals(12, PageFilter.filter(OcrPage(w, h, lines)).size)
    }

    @Test fun dropsFooterPageNumberButKeepsLongBottomText() {
        val pageNo = OcrLine(5, 480, 1500, 40, 30, "42")
        val lastBody = OcrLine(1, 150, 1460, 700, 30, "body line near the bottom still has many words in it")
        val kept = PageFilter.filter(OcrPage(w, h, body(10, startTop = 300) + lastBody + pageNo))
        assertTrue(pageNo !in kept)
        assertTrue(lastBody in kept)
    }

    @Test fun keepsShortLinesInMiddleOfPage() {
        val lines = body(10) + OcrLine(1, 150, 820, 100, 30, "7")
        assertTrue(PageFilter.filter(OcrPage(w, h, lines)).any { it.text == "7" })
    }

    @Test fun parsesTesseractTsv() {
        val tsv = buildString {
            append("level\tpage_num\tblock_num\tpar_num\tline_num\tword_num\tleft\ttop\twidth\theight\tconf\ttext\n")
            append("1\t1\t0\t0\t0\t0\t0\t0\t1000\t1600\t-1\t\n")
            append("5\t1\t1\t1\t1\t1\t100\t200\t50\t20\t96\tHello\n")
            append("5\t1\t1\t1\t1\t2\t160\t200\t60\t20\t95\tworld\n")
            append("5\t1\t1\t1\t2\t1\t100\t240\t80\t20\t90\tNext\n")
        }
        val page = PageFilter.parseTsv(tsv)
        assertEquals(1000, page.width)
        assertEquals(1600, page.height)
        assertEquals(listOf("Hello world", "Next"), page.lines.map { it.text })
        assertEquals(100, page.lines[0].left)
        assertEquals(120, page.lines[0].width)
    }
}
