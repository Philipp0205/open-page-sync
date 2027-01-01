package org.openpagesync.matcher

/** One OCR text line with its bounding box in page pixels. */
data class OcrLine(
    val block: Int,
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val text: String,
) {
    val right get() = left + width
    val bottom get() = top + height
    val wordCount get() = text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
}

/** One OCR word with its bounding box in page pixels. */
data class OcrWord(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val text: String,
) {
    val right get() = left + width
    val bottom get() = top + height
}

/** [words] is in reading order; empty when the OCR engine only reports lines. */
data class OcrPage(val width: Int, val height: Int, val lines: List<OcrLine>, val words: List<OcrWord> = emptyList())

/**
 * Optional, conservative page filtering for OCR output with boxes (tesseract TSV).
 * Keeping a header is better than losing the first line of body text.
 */
object PageFilter {
    /** Parses tesseract TSV output into lines (level 4 rows are lines' parents; we rebuild lines from words). */
    fun parseTsv(tsv: String): OcrPage {
        var pw = 0
        var ph = 0
        class Acc(val block: Int, var l: Int, var t: Int, var r: Int, var b: Int, val words: MutableList<String>)
        val lines = LinkedHashMap<String, Acc>()
        for (row in tsv.lineSequence().drop(1)) {
            val c = row.split('\t')
            if (c.size < 12) continue
            val level = c[0].toIntOrNull() ?: continue
            val left = c[6].toIntOrNull() ?: continue
            val top = c[7].toIntOrNull() ?: continue
            val w = c[8].toIntOrNull() ?: continue
            val h = c[9].toIntOrNull() ?: continue
            if (level == 1) { pw = w; ph = h; continue }
            if (level != 5) continue
            val text = c.drop(11).joinToString("\t").trim()
            if (text.isEmpty()) continue
            val key = "${c[2]}/${c[3]}/${c[4]}"
            val a = lines.getOrPut(key) { Acc(c[2].toIntOrNull() ?: 0, left, top, left + w, top + h, ArrayList()) }
            a.l = minOf(a.l, left); a.t = minOf(a.t, top); a.r = maxOf(a.r, left + w); a.b = maxOf(a.b, top + h)
            a.words.add(text)
        }
        val out = lines.values.map { OcrLine(it.block, it.l, it.t, it.r - it.l, it.b - it.t, it.words.joinToString(" ")) }
        if (pw == 0) pw = out.maxOfOrNull { it.right } ?: 0
        if (ph == 0) ph = out.maxOfOrNull { it.bottom } ?: 0
        return OcrPage(pw, ph, out)
    }

    fun text(lines: List<OcrLine>): String = lines.joinToString("\n") { it.text }

    fun filter(page: OcrPage): List<OcrLine> {
        var lines = page.lines
        if (lines.size < 4 || page.width <= 0 || page.height <= 0) return lines
        lines = dropSideBlocks(lines, page.width)
        lines = dropHeader(lines, page.height)
        lines = dropFooter(lines, page.height)
        return lines
    }

    /** Main column = bounding range of the 5 largest blocks (by word count). Drop blocks clearly outside it. */
    internal fun dropSideBlocks(lines: List<OcrLine>, pageWidth: Int): List<OcrLine> {
        val byBlock = lines.groupBy { it.block }
        if (byBlock.size <= 1) return lines
        val sizes = byBlock.mapValues { e -> e.value.sumOf { it.wordCount } }
        val biggest = sizes.values.max()
        // the 5 largest blocks, ignoring tiny ones (a 2-word side note must not define the column)
        val largest = byBlock.entries
            .filter { sizes.getValue(it.key) * 4 >= biggest }
            .sortedByDescending { sizes.getValue(it.key) }
            .take(5)
        val colL = largest.minOf { e -> e.value.minOf { it.left } }
        val colR = largest.maxOf { e -> e.value.maxOf { it.right } }
        val tol = (pageWidth * 0.05).toInt()
        val drop = byBlock.filter { (_, ls) ->
            val l = ls.minOf { it.left }
            val r = ls.maxOf { it.right }
            r < colL - tol || l > colR + tol
        }.keys
        return lines.filter { it.block !in drop }
    }

    /** In the top 30%: a gap of >= 2.5x the normal line pitch drops everything above it (at most 3 lines). */
    internal fun dropHeader(lines: List<OcrLine>, pageHeight: Int): List<OcrLine> {
        val sorted = lines.sortedBy { it.top }
        if (sorted.size < 4) return lines
        val pitches = sorted.zipWithNext { a, b -> b.top - a.top }.filter { it > 0 }.sorted()
        if (pitches.isEmpty()) return lines
        val normal = pitches[pitches.size / 2]
        for (i in 1..minOf(3, sorted.size - 1)) {
            val next = sorted[i]
            if (next.top > pageHeight * 0.30) break
            val gap = next.top - sorted[i - 1].top
            if (gap >= 2.5 * normal) {
                val dropped = sorted.subList(0, i).toSet()
                return lines.filter { it !in dropped }
            }
        }
        return lines
    }

    /** Bottom 10%: short text, especially with a digit (page numbers, footers). */
    internal fun dropFooter(lines: List<OcrLine>, pageHeight: Int): List<OcrLine> {
        val sorted = lines.sortedBy { it.top }
        val pitches = sorted.zipWithNext { a, b -> b.top - a.top }.filter { it > 0 }.sorted()
        val normal = if (pitches.isEmpty()) 0 else pitches[pitches.size / 2]
        val drop = HashSet<OcrLine>()
        for ((i, l) in sorted.withIndex()) {
            if (l.top < pageHeight * 0.90) continue
            val digit = l.text.any { it.isDigit() }
            val n = l.wordCount
            val gap = if (i > 0) l.top - sorted[i - 1].top else 0
            if (digit && n <= 6) drop.add(l)
            else if (n <= 2 && normal > 0 && gap >= 2 * normal) drop.add(l)
        }
        return lines.filter { it !in drop }
    }
}
