package org.openpagesync.matcher

/** Minimal JSON reader/writer, enough for transcripts and CLI output. Keeps the dependency list short. */
object Json {
    fun parse(s: String): Any? {
        val p = Parser(s)
        val v = p.value()
        p.ws()
        require(p.i == s.length) { "trailing data at ${p.i}" }
        return v
    }

    fun quote(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) when {
            c == '"' -> sb.append("\\\"")
            c == '\\' -> sb.append("\\\\")
            c == '\n' -> sb.append("\\n")
            c == '\r' -> sb.append("\\r")
            c == '\t' -> sb.append("\\t")
            c < ' ' -> sb.append("\\u%04x".format(c.code))
            else -> sb.append(c)
        }
        return sb.append('"').toString()
    }

    fun write(v: Any?): String = when (v) {
        null -> "null"
        is String -> quote(v)
        is Double -> if (v.isNaN() || v.isInfinite()) "null" else v.toString()
        is Number, is Boolean -> v.toString()
        is Map<*, *> -> v.entries.joinToString(",", "{", "}") { quote(it.key.toString()) + ":" + write(it.value) }
        is List<*> -> v.joinToString(",", "[", "]") { write(it) }
        else -> quote(v.toString())
    }

    private class Parser(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            ws()
            require(i < s.length) { "unexpected end" }
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c.isDigit()) num() else error("bad char '$c' at $i")
            }
        }
        fun lit(t: String, v: Any?): Any? { require(s.startsWith(t, i)); i += t.length; return v }
        fun num(): Any {
            val st = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            val t = s.substring(st, i)
            return t.toLongOrNull() ?: t.toDouble()
        }
        fun str(): String {
            i++
            val sb = StringBuilder()
            while (s[i] != '"') {
                val c = s[i++]
                if (c != '\\') { sb.append(c); continue }
                when (val e = s[i++]) {
                    'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r')
                    'b' -> sb.append('\b'); 'f' -> sb.append('\u000c')
                    'u' -> { sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                    else -> sb.append(e)
                }
            }
            i++
            return sb.toString()
        }
        fun arr(): List<Any?> {
            i++
            val out = ArrayList<Any?>()
            ws()
            if (s[i] == ']') { i++; return out }
            while (true) {
                out.add(value()); ws()
                if (s[i++] == ']') return out
            }
        }
        fun obj(): Map<String, Any?> {
            i++
            val out = LinkedHashMap<String, Any?>()
            ws()
            if (s[i] == '}') { i++; return out }
            while (true) {
                ws()
                val k = str(); ws()
                require(s[i++] == ':')
                out[k] = value(); ws()
                if (s[i++] == '}') return out
            }
        }
    }
}

data class TranscriptWord(val w: String, val s: Long, val e: Long)

data class Transcript(val language: String, val audioSeconds: Double, val words: List<TranscriptWord>) {
    companion object {
        fun parse(json: String): Transcript {
            @Suppress("UNCHECKED_CAST")
            val m = Json.parse(json) as Map<String, Any?>
            @Suppress("UNCHECKED_CAST")
            val ws = (m["words"] as List<Map<String, Any?>>).map {
                TranscriptWord(it["w"] as String, (it["s"] as Number).toLong(), (it["e"] as Number).toLong())
            }
            val audio = (m["audio_seconds"] as? Number)?.toDouble() ?: ((ws.lastOrNull()?.e ?: 0L) / 1000.0)
            return Transcript(m["language"] as? String ?: "en", audio, ws)
        }
    }
}
