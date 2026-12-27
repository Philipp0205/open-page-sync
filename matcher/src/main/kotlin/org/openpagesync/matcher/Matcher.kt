package org.openpagesync.matcher

data class MatchResult(val startMs: Long, val score: Double, val snippet: String)

data class ReverseResult(val positionMs: Long, val percent: Double, val snippet: String)

/** Words spoken up to a position: [startMs] is the start of the first word, [endMs] the start of the last one. */
data class Passage(val startMs: Long, val endMs: Long, val text: String, val wordCount: Int)

class Matcher(
    private val index: WordIndex,
    private val windowMs: Long = 30_000,
    private val minDistinct: Int = 4,
    private val maxCandidates: Int = 30,
    /** transcript words searched per candidate on each side of the hits, and the sliding window size. */
    private val windowWords: Int = 80,
    private val minSimilarity: Double = 0.7,
    private val minScore: Double = 0.5,
    private val topN: Int = 8,
) {
    companion object {
        /** the most transcript words one query step may skip in a chain (query words are every 2nd word or so). */
        const val MAX_STEP = 10

        /**
         * For every query word the indexes into [words] where it matches: fuzzily (levenshtein similarity), and for
         * german also across compound splits (see [Text.compoundMatch]) in both directions.
         */
        internal fun matchPositions(query: List<String>, words: List<String>, language: String, minSimilarity: Double): List<List<Int>> {
            val de = Text.isGerman(language)
            val out = query.map { q ->
                words.indices.filter { i ->
                    Text.isSimilar(q, words[i], minSimilarity) ||
                        (de && Text.compoundMatch(q, words[i])) ||
                        (de && i + 1 < words.size && q.length >= Text.COMPOUND_MIN_LEN &&
                            Text.isSimilar(q, words[i] + words[i + 1], minSimilarity))
                }.toMutableList()
            }
            if (de) for (k in 0 until query.size - 1) {
                val joined = query[k] + query[k + 1]
                if (joined.length < Text.COMPOUND_MIN_LEN) continue
                for (i in words.indices) if (Text.isSimilar(joined, words[i], minSimilarity)) {
                    if (i !in out[k]) out[k].add(i)
                    if (i !in out[k + 1]) out[k + 1].add(i)
                }
            }
            return out.map { it.sorted() }
        }
    }

    internal class Candidate(val windowStart: Long, val distinct: Int, val minPos: Int, val maxPos: Int)

    fun match(ocrText: String): List<MatchResult> =
        match(Text.selectQueryWords(ocrText, index.language))

    fun match(query: List<String>): List<MatchResult> {
        if (query.isEmpty()) return emptyList()
        val candidates = groupWindows(query, searchPrefixes(query))
        return rank(query, candidates.map { fuzzyWindow(query, it) }.filterNotNull())
    }

    /** Phase 1: prefix search per query word. Returns hits per query word index: (position, start ms). */
    internal fun searchPrefixes(query: List<String>): List<List<Pair<Int, Long>>> =
        query.map { q ->
            val hits = index.prefixHits(q)
            val stem = Text.compoundStem(q, index.language)
            if (stem == null) hits else (hits + index.prefixHits(stem)).distinctBy { it.first }
        }

    /**
     * Phase 2: group hits into 30 s windows (a new window every 15 s, so a passage is never split by a
     * boundary), score by distinct query words, keep windows with enough distinct words.
     */
    internal fun groupWindows(query: List<String>, hits: List<List<Pair<Int, Long>>>): List<Candidate> {
        val step = windowMs / 2
        class Acc { val words = HashSet<Int>(); var minPos = Int.MAX_VALUE; var maxPos = Int.MIN_VALUE }
        val windows = HashMap<Long, Acc>()
        for ((qi, list) in hits.withIndex()) for ((pos, s) in list) {
            val k = s / step
            for (w in longArrayOf(k - 1, k)) {
                if (w < 0) continue
                val a = windows.getOrPut(w) { Acc() }
                a.words.add(qi)
                a.minPos = minOf(a.minPos, pos)
                a.maxPos = maxOf(a.maxPos, pos)
            }
        }
        val need = minOf(minDistinct, query.size)
        return windows.entries
            .filter { it.value.words.size >= need }
            .sortedWith(compareByDescending<Map.Entry<Long, Acc>> { it.value.words.size }.thenBy { it.key })
            .take(maxCandidates)
            .map { Candidate(it.key * step, it.value.words.size, it.value.minPos, it.value.maxPos) }
    }

    /** Phase 3: slide a window over the surrounding transcript; score = fraction of query words matched fuzzily. */
    internal fun fuzzyWindow(query: List<String>, c: Candidate): MatchResult? {
        val words = index.range(c.minPos - windowWords, c.maxPos + windowWords)
        if (words.isEmpty()) return null
        // matchPos[q] = indexes (into words) where query word q matches with similarity >= threshold
        val matchPos = matchPositions(query, words.map { it.w }, index.language, minSimilarity)
        var bestScore = 0.0
        val last = maxOf(0, words.size - windowWords)
        for (a in 0..last) {
            var n = 0
            for (m in matchPos) if (m.any { it >= a && it < a + windowWords }) n++
            val score = n.toDouble() / query.size
            if (score > bestScore) bestScore = score
        }
        if (bestScore < minScore) return null
        // the start is where the chain of matches in page order begins, not the first stray match of any word
        val first = chainStart(matchPos) ?: return null
        val snippet = words.subList(first, minOf(words.size, first + 30)).joinToString(" ") { it.w }
        return MatchResult(words[first].s, bestScore, snippet)
    }

    /**
     * Early-position fix. Query words are in page order, so the true matches form a chain of non-decreasing
     * transcript positions with small gaps. Stray matches of common or similar words far before the page would
     * otherwise pull the start earlier (and equal-score windows kept the earliest one). Finds the longest such
     * chain (ties: the most compact one) and returns the position of its first match.
     */
    internal fun chainStart(matchPos: List<List<Int>>): Int? {
        class Node(val q: Int, val pos: Int) { var len = 1; var first = pos; var best = this }
        val nodes = ArrayList<Node>()
        for ((q, ps) in matchPos.withIndex()) for (p in ps) nodes.add(Node(q, p))
        if (nodes.isEmpty()) return null
        nodes.sortWith(compareBy<Node> { it.q }.thenBy { it.pos })
        var top = nodes[0]
        for ((i, n) in nodes.withIndex()) {
            for (j in 0 until i) {
                val p = nodes[j]
                if (p.q >= n.q) break
                if (n.pos < p.pos || n.pos - p.pos > MAX_STEP * (n.q - p.q)) continue
                val len = p.len + 1
                val better = len > n.len || (len == n.len && n.pos - p.first < n.pos - n.first)
                if (better) { n.len = len; n.first = p.first }
            }
            if (n.len > top.len || (n.len == top.len && n.pos - n.first < top.pos - top.first)) top = n
        }
        return top.first
    }

    /** Dedupe within 30 s (best score wins), return top N. */
    internal fun rank(query: List<String>, results: List<MatchResult>): List<MatchResult> {
        val kept = ArrayList<MatchResult>()
        for (r in results.sortedWith(compareByDescending<MatchResult> { it.score }.thenBy { it.startMs })) {
            if (kept.none { kotlin.math.abs(it.startMs - r.startMs) < windowMs }) kept.add(r)
            if (kept.size == topN) break
        }
        return kept
    }

    /** Audio to page: transcript around a playback position and the position as percent of the book. */
    fun reverse(positionMs: Long, snippetWords: Int = 60): ReverseResult {
        val pos = index.positionAt(positionMs)
        val half = snippetWords / 2
        val words = index.range(pos - half, pos + half - 1)
        val total = index.audioSeconds * 1000.0
        val pct = if (total > 0) (positionMs / total * 100.0).coerceIn(0.0, 100.0) else 0.0
        return ReverseResult(positionMs, pct, words.joinToString(" ") { it.w })
    }

    /**
     * Audio to page, "what is being said now": the words spoken in the [lookbackMs] up to and including the word at
     * [positionMs] (the passage ends at the current word, it is not centered on it). At most [maxWords] words. Empty
     * text when the index is empty or [positionMs] is before the first word.
     */
    fun passageEndingAt(positionMs: Long, lookbackMs: Long = 30_000, maxWords: Int = 150): Passage {
        if (index.wordCount == 0) return Passage(positionMs, positionMs, "", 0)
        val end = index.positionAt(positionMs)
        val last = index.range(end, end).firstOrNull()
        if (last == null || last.s > positionMs) return Passage(positionMs, positionMs, "", 0)
        val from = positionMs - lookbackMs
        val words = index.range(end - maxWords + 1, end).filter { it.s >= from }.ifEmpty { listOf(last) }
        return Passage(words.first().s, last.s, words.joinToString(" ") { it.w }, words.size)
    }
}
