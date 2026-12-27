package org.openpagesync.matcher

import java.io.File
import kotlin.system.exitProcess

private const val USAGE = """usage:
  build <transcript.json> <index.db>             build a word index from a vosk word-timestamp transcript
  match <index.db> [--filter] <file>...          match OCR text (.txt) or tesseract TSV (.tsv); --filter applies page filtering to TSV
  reverse <index.db> <positionMs>...             transcript snippet and book percent for playback positions
  eval <index.db> <results.json> <en|de> [--filter]   spike hit rates (needs spike/work)
output is JSON on stdout."""

fun main(args: Array<String>) {
    if (args.isEmpty()) { System.err.println(USAGE); exitProcess(2) }
    when (args[0]) {
        "build" -> {
            if (args.size != 3) { System.err.println(USAGE); exitProcess(2) }
            val t = Transcript.parse(File(args[1]).readText())
            WordIndex.build(t, args[2]).use { println(Json.write(mapOf("words" to it.wordCount, "language" to it.language))) }
        }
        "match" -> {
            val rest = args.drop(2)
            val filter = "--filter" in rest
            val files = rest.filter { it != "--filter" }
            WordIndex.open(args[1]).use { idx ->
                val matcher = Matcher(idx)
                val out = files.map { f ->
                    val raw = File(f).readText()
                    val t0 = System.nanoTime()
                    val text = if (f.endsWith(".tsv")) {
                        val page = PageFilter.parseTsv(raw)
                        PageFilter.text(if (filter) PageFilter.filter(page) else page.lines)
                    } else raw
                    val query = Text.selectQueryWords(text, idx.language)
                    val results = matcher.match(query)
                    val ms = (System.nanoTime() - t0) / 1e6
                    mapOf(
                        "file" to f,
                        "latencyMs" to ms,
                        "queryWords" to query,
                        "results" to results.map { mapOf("startMs" to it.startMs, "score" to it.score, "snippet" to it.snippet) },
                    )
                }
                println(Json.write(out))
            }
        }
        "reverse" -> {
            WordIndex.open(args[1]).use { idx ->
                val m = Matcher(idx)
                val out = args.drop(2).map {
                    val r = m.reverse(it.toLong())
                    mapOf("positionMs" to r.positionMs, "percent" to r.percent, "snippet" to r.snippet)
                }
                println(Json.write(out))
            }
        }
        "eval" -> {
            if (args.size < 4) { System.err.println(USAGE); exitProcess(2) }
            eval(args[1], File(args[2]), args[3], "--filter" in args)
        }
        else -> { System.err.println(USAGE); exitProcess(2) }
    }
}

/** Spike evaluation: hit = within 15 s of the true time. Reads the spike results json and the work dir's page tsv files. */
private fun eval(db: String, results: File, lang: String, filter: Boolean) {
    val root = Json.parse(results.readText()) as Map<*, *>
    val pages = ((root["languages"] as Map<*, *>)[lang] as Map<*, *>)["pages"] as List<*>
    val pagesDir = File(results.parentFile, "work/$lang/pages")
    val tol = 15_000L
    var n = 0; var s1 = 0; var s5 = 0; var p1 = 0; var p5 = 0
    var signedSum = 0L
    WordIndex.open(db).use { idx ->
        val matcher = Matcher(idx)
        for (p in pages) {
            p as Map<*, *>
            val name = p["name"] as String
            val page = PageFilter.parseTsv(File(pagesDir, "$name.ocr.tsv").readText())
            val text = PageFilter.text(if (filter) PageFilter.filter(page) else page.lines)
            val starts = matcher.match(text).map { it.startMs }
            val truth = (p["true_ms"] as Number).toLong()
            val pageStart = (p["true_page_start_ms"] as Number).toLong()
            n++
            if (starts.take(1).any { kotlin.math.abs(it - truth) <= tol }) s1++
            if (starts.any { kotlin.math.abs(it - truth) <= tol }) s5++
            if (starts.take(1).any { kotlin.math.abs(it - pageStart) <= tol }) p1++
            if (starts.any { kotlin.math.abs(it - pageStart) <= tol }) p5++
            val top = starts.firstOrNull()
            if (top != null) signedSum += top - truth
            println("$name truth=$truth top=${starts.take(8)}")
        }
    }
    println("pages=$n sentence top1=$s1 top5+=$s5 pagestart top1=$p1 top5+=$p5 meanSignedErrMs=${signedSum / maxOf(1, n)}")
}
