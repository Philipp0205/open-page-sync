package org.openpagesync.matcher

data class MatchResult(val startMs: Long, val score: Double, val snippet: String)

data class ReverseResult(val positionMs: Long, val percent: Double, val snippet: String)

class Matcher(
    private val index: WordIndex,
    private val windowMs: Long = 30_000,
    private val minDistinct: Int = 4,
    private val maxCandidates: Int = 30,
    /** transcript words searched per candidate on each side of the hits, and the sliding window size. */
    private val windowWords: Int = 80,
    private val minSimilarity: Double = 0.7,
    private val minScore: Double = 0.5,
    private val topN: Int = 5,
) {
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
        query.map { index.prefixHits(it) }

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
        val matchPos = query.map { q ->
            words.indices.filter { Text.isSimilar(q, words[it].w, minSimilarity) }
        }
        var bestScore = 0.0
        var bestStart = 0
        val last = maxOf(0, words.size - windowWords)
        for (a in 0..last) {
            var n = 0
            for (m in matchPos) if (m.any { it >= a && it < a + windowWords }) n++
            val score = n.toDouble() / query.size
            if (score > bestScore) { bestScore = score; bestStart = a }
        }
        if (bestScore < minScore) return null
        val first = matchPos.mapNotNull { m -> m.firstOrNull { it >= bestStart && it < bestStart + windowWords } }.min()
        val snippet = words.subList(first, minOf(words.size, first + 30)).joinToString(" ") { it.w }
        return MatchResult(words[first].s, bestScore, snippet)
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
}
