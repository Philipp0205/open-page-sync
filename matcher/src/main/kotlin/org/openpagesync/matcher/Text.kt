package org.openpagesync.matcher

/** Plain text helpers: normalization, stopwords, query-word selection, levenshtein. */
object Text {
    /** lowercase, strip punctuation (apostrophes vanish, other symbols become spaces), collapse whitespace. */
    fun normalize(text: String): String {
        val sb = StringBuilder(text.length)
        var pendingSpace = false
        for (ch in text.lowercase()) {
            when {
                ch.isLetterOrDigit() -> {
                    if (pendingSpace && sb.isNotEmpty()) sb.append(' ')
                    pendingSpace = false
                    sb.append(ch)
                }
                ch == '\'' || ch == '\u2019' || ch == '\u2018' || ch == '`' -> {} // don't -> dont
                else -> pendingSpace = true
            }
        }
        return sb.toString()
    }

    fun words(text: String): List<String> {
        val n = normalize(text)
        return if (n.isEmpty()) emptyList() else n.split(' ')
    }

    val STOPWORDS_EN: Set<String> = setOf(
        "about", "above", "after", "again", "against", "all", "also", "and", "any", "are", "because", "been",
        "before", "being", "below", "between", "both", "but", "can", "cannot", "could", "did", "does", "doing",
        "down", "during", "each", "even", "few", "for", "from", "further", "had", "has", "have", "having", "her",
        "here", "hers", "herself", "him", "himself", "his", "how", "into", "its", "itself", "just", "may", "might",
        "more", "most", "much", "must", "myself", "nor", "not", "now", "off", "once", "only", "other", "ought",
        "our", "ours", "ourselves", "out", "over", "own", "said", "same", "shall", "she", "should", "some",
        "such", "than", "that", "the", "their", "theirs", "them", "themselves", "then", "there", "these", "they",
        "this", "those", "through", "too", "under", "until", "upon", "very", "was", "were", "what", "when",
        "where", "which", "while", "who", "whom", "why", "will", "with", "would", "you", "your", "yours",
        "yourself", "yourselves", "dont", "didnt", "doesnt", "isnt", "wasnt", "havent", "hadnt", "wont",
        "wouldnt", "couldnt", "shouldnt", "thats", "theres", "theyre", "youre", "been", "come", "came", "went",
        "make", "made", "know", "knew", "think", "thought", "like", "well", "still", "never", "ever", "every",
    )

    val STOPWORDS_DE: Set<String> = setOf(
        "aber", "alle", "allem", "allen", "aller", "alles", "als", "also", "auch", "auf", "aus", "bei", "beim",
        "bin", "bis", "bist", "dabei", "dafür", "dagegen", "daher", "dann", "dass", "dein", "deine", "dem",
        "den", "denn", "der", "des", "dessen", "die", "dies", "diese", "diesem", "diesen", "dieser", "dieses",
        "doch", "dort", "durch", "ein", "eine", "einem", "einen", "einer", "eines", "einmal", "euch", "euer",
        "für", "gegen", "hab", "habe", "haben", "hat", "hatte", "hatten", "hier", "hin", "hinter", "ich", "ihm",
        "ihn", "ihnen", "ihr", "ihre", "ihrem", "ihren", "ihrer", "immer", "indem", "ins", "ist", "jede",
        "jedem", "jeden", "jeder", "jedes", "jetzt", "kann", "kein", "keine", "keinen", "können", "könnte", "konnte",
        "machen", "man", "manche", "mein", "meine", "mich", "mir", "mit", "muss", "musste", "nach", "nicht",
        "noch", "nun", "nur", "oder", "ohne", "sehr", "sein", "seine", "seinem", "seinen", "seiner", "seit",
        "sich", "sie", "sind", "soll", "sollte", "sondern", "sonst", "um", "und", "uns", "unser", "unter",
        "vom", "von", "vor", "war", "wäre", "waren", "wären", "warst", "was", "weil", "weiter", "welche", "wenn", "wer",
        "werde", "werden", "wie", "wieder", "will", "wir", "wird", "wirst", "wo", "wollte", "wurde", "wurden",
        "zu", "zum", "zur", "zwar", "zwischen", "über", "ganz", "schon", "mehr", "dieser", "damit", "darauf",
        "dazu", "doch", "gewesen", "etwas", "dass", "wohl", "eben", "sagte",
    )

    fun stopwordsFor(language: String): Set<String> = when (language.lowercase().take(2)) {
        "de" -> STOPWORDS_DE
        else -> STOPWORDS_EN
    }

    const val MAX_QUERY_WORDS = 20
    const val MIN_WORD_LEN = 4

    /** words below this many strong words get topped up with fallbacks. */
    const val MIN_STRONG_WORDS = 8

    /**
     * Picks up to [max] distinct query words, in page order: first the words of at least 4 chars that are not
     * stopwords. Only if fewer than [MIN_STRONG_WORDS] such words exist, shorter words and stopwords (>= 2 chars)
     * are appended as fallbacks, ranked last. Taking the first words in page order keeps the query local to the
     * top of the page, so the matched passage start is close to the page start.
     */
    fun selectQueryWords(text: String, language: String, max: Int = MAX_QUERY_WORDS): List<String> {
        val stop = stopwordsFor(language)
        val seen = HashSet<String>()
        val strong = ArrayList<String>()
        val fallback = ArrayList<String>()
        for (w in words(text)) {
            if (w.any { it.isDigit() } && w.length < MIN_WORD_LEN) continue
            if (!seen.add(w)) continue
            if (w.length >= MIN_WORD_LEN && w !in stop) strong.add(w)
            else if (w.length >= 2) fallback.add(w)
        }
        val out = ArrayList<String>(strong.take(max))
        if (out.size < MIN_STRONG_WORDS) {
            for (w in fallback) {
                if (out.size >= max || out.size >= MIN_STRONG_WORDS) break
                out.add(w)
            }
        }
        return out
    }

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    fun isGerman(language: String): Boolean = language.lowercase().take(2) == "de"

    /** words from this length on take part in german compound handling. */
    const val COMPOUND_MIN_LEN = 8

    /**
     * german compounds: vosk and the printed text often split or join them differently. A long word (>= 8 chars)
     * matches a shorter one (>= 4 chars) that is its prefix or suffix, if the shorter one is at least half as long
     * (the ratio guard keeps "haus" from matching "hausmeisterei").
     */
    fun compoundMatch(a: String, b: String): Boolean {
        val long = if (a.length >= b.length) a else b
        val short = if (a.length >= b.length) b else a
        if (long.length < COMPOUND_MIN_LEN || short.length < 4 || short == long) return false
        if (short.length * 2 < long.length) return false
        return long.startsWith(short) || long.endsWith(short)
    }

    /** prefix to search in addition to the whole word for a long german word, so a split compound still gets hits. */
    fun compoundStem(word: String, language: String): String? {
        if (!isGerman(language) || word.length < COMPOUND_MIN_LEN || !word.all { it.isLetterOrDigit() }) return null
        return word.take((word.length + 1) / 2)
    }

    /** 1 - dist / maxLen, in 0..1. */
    fun similarity(a: String, b: String): Double {
        val m = maxOf(a.length, b.length)
        if (m == 0) return 1.0
        return 1.0 - levenshtein(a, b).toDouble() / m
    }

    /** similarity(a, b) >= min, with a cheap length check first (the length difference is a lower bound on the distance). */
    fun isSimilar(a: String, b: String, min: Double): Boolean {
        val m = maxOf(a.length, b.length)
        if (m == 0) return true
        if (kotlin.math.abs(a.length - b.length).toDouble() / m > 1.0 - min + 1e-9) return false
        return similarity(a, b) >= min - 1e-9
    }
}
