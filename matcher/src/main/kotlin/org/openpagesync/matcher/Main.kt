package org.openpagesync.matcher

import java.io.File
import kotlin.system.exitProcess

private const val USAGE = """usage:
  build <transcript.json> <index.db>             build a word index from a vosk word-timestamp transcript
  match <index.db> [--filter] <file>...          match OCR text (.txt) or tesseract TSV (.tsv); --filter applies page filtering to TSV
  reverse <index.db> <positionMs>...             transcript snippet and book percent for playback positions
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
        else -> { System.err.println(USAGE); exitProcess(2) }
    }
}
