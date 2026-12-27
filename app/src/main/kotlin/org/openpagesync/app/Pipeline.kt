package org.openpagesync.app

import org.openpagesync.matcher.Json
import org.openpagesync.matcher.TranscriptWord

/** Parsing and bookkeeping for the transcription pipeline. No android imports. */
object VoskJson {
    /**
     * Words from a vosk result json ({"result":[{"word":..,"start":s,"end":s}],"text":..}), with times in
     * milliseconds shifted by [offsetMs] (absolute book time). Results without words give an empty list.
     */
    fun words(json: String, offsetMs: Long): List<TranscriptWord> {
        val m = Json.parse(json) as? Map<*, *> ?: return emptyList()
        val items = m["result"] as? List<*> ?: return emptyList()
        val out = ArrayList<TranscriptWord>(items.size)
        for (item in items) {
            val o = item as? Map<*, *> ?: continue
            val w = (o["word"] as? String)?.trim().orEmpty()
            val s = (o["start"] as? Number)?.toDouble() ?: continue
            val e = (o["end"] as? Number)?.toDouble() ?: continue
            if (w.isEmpty()) continue
            out.add(TranscriptWord(w, offsetMs + Math.round(s * 1000), offsetMs + Math.round(e * 1000)))
        }
        return out
    }
}

/** Where to continue transcribing. */
data class ResumePlan(
    val fileIndex: Int,
    /** Book time (ms) at which [fileIndex] starts. */
    val fileOffsetMs: Long,
    /** Position inside the file to seek to (ms). */
    val seekMs: Long,
    /** Words starting before this absolute time are already stored and must be dropped. */
    val skipBeforeMs: Long,
    val finished: Boolean,
) {
    companion object {
        /**
         * The word index is the source of truth: [lastStoredEndMs] is the end of its last word (0 if empty), so a
         * crash between writing words and writing the checkpoint can neither lose nor duplicate words.
         */
        fun compute(durationsMs: List<Long>, lastStoredEndMs: Long): ResumePlan {
            var offset = 0L
            for ((i, d) in durationsMs.withIndex()) {
                if (lastStoredEndMs < offset + d) {
                    return ResumePlan(i, offset, maxOf(0L, lastStoredEndMs - offset), lastStoredEndMs, false)
                }
                offset += d
            }
            return ResumePlan(durationsMs.size, offset, 0, lastStoredEndMs, true)
        }

        /** Drops words already stored (start before [skipBeforeMs]); keeps the rest in order. */
        fun dropStored(words: List<TranscriptWord>, skipBeforeMs: Long): List<TranscriptWord> =
            if (skipBeforeMs <= 0) words else words.filter { it.s >= skipBeforeMs }
    }
}
