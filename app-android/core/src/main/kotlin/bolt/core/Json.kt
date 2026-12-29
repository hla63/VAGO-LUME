package bolt.core

/** Lecture et écriture JSON minimales : Map, List, String, Double, Boolean, null. Évite toute dépendance. */
object Json {
    fun parse(s: String): Any? {
        val r = Reader(s)
        val v = r.value(0)
        r.ws()
        require(r.p == s.length) { tr("JSON : reste inattendu", "JSON: unexpected trailing data") }
        return v
    }

    fun write(v: Any?): String = StringBuilder().also { put(it, v) }.toString()

    private fun put(o: StringBuilder, v: Any?) {
        when (v) {
            null -> o.append("null")
            is String -> quote(o, v)
            is Number, is Boolean -> o.append(v)
            is Map<*, *> -> {
                o.append('{'); var first = true
                for ((k, x) in v) { if (!first) o.append(','); first = false; quote(o, k as String); o.append(':'); put(o, x) }
                o.append('}')
            }
            is List<*> -> { o.append('['); v.forEachIndexed { i, x -> if (i > 0) o.append(','); put(o, x) }; o.append(']') }
            else -> throw IllegalArgumentException(tr("type JSON non géré", "unsupported JSON type"))
        }
    }

    private fun quote(o: StringBuilder, s: String) {
        o.append('"')
        for (c in s) when {
            c == '"' || c == '\\' -> o.append('\\').append(c)
            c == '\n' -> o.append("\\n")
            c < ' ' || c == '\u2028' || c == '\u2029' -> o.append("\\u%04x".format(c.code))
            else -> o.append(c)
        }
        o.append('"')
    }

    private class Reader(val s: String) {
        var p = 0
        fun ws() { while (p < s.length && s[p] in " \t\r\n") p++ }
        fun peek(): Char { require(p < s.length) { tr("JSON tronqué", "truncated JSON") }; return s[p] }
        fun eat(c: Char) { require(peek() == c) { tr("JSON : $c attendu", "JSON: $c expected") }; p++ }
        fun word(w: String) { require(s.startsWith(w, p)) { tr("JSON invalide", "invalid JSON") }; p += w.length }

        fun value(depth: Int): Any? {
            require(depth < 64) { tr("JSON trop profond", "JSON nested too deeply") }
            ws()
            return when (peek()) {
                '{' -> {
                    p++; val m = LinkedHashMap<String, Any?>(); ws()
                    if (peek() == '}') { p++; return m }
                    while (true) {
                        ws(); val k = string(); ws(); eat(':'); m[k] = value(depth + 1); ws()
                        if (peek() == ',') p++ else { eat('}'); return m }
                    }
                    @Suppress("UNREACHABLE_CODE") m
                }
                '[' -> {
                    p++; val l = ArrayList<Any?>(); ws()
                    if (peek() == ']') { p++; return l }
                    while (true) { l.add(value(depth + 1)); ws(); if (peek() == ',') p++ else { eat(']'); return l } }
                    @Suppress("UNREACHABLE_CODE") l
                }
                '"' -> string()
                't' -> { word("true"); true }
                'f' -> { word("false"); false }
                'n' -> { word("null"); null }
                else -> {
                    val i = p
                    while (p < s.length && (s[p].isDigit() || s[p] in "+-.eE")) p++
                    s.substring(i, p).toDoubleOrNull() ?: throw IllegalArgumentException(tr("JSON : nombre invalide", "JSON: invalid number"))
                }
            }
        }

        fun string(): String {
            eat('"')
            val start = p
            // Cas courant, dont le son en base64 : aucune séquence d'échappement
            while (peek() != '"' && s[p] != '\\') p++
            if (s[p] == '"') return s.substring(start, p++)
            val o = StringBuilder(s.substring(start, p))
            while (true) {
                val c = peek(); p++
                if (c == '"') return o.toString()
                if (c != '\\') { o.append(c); continue }
                val e = peek(); p++
                when (e) {
                    'n' -> o.append('\n'); 't' -> o.append('\t'); 'r' -> o.append('\r'); 'b' -> o.append('\b'); 'f' -> o.append('\u000c')
                    'u' -> { require(p + 4 <= s.length) { tr("JSON tronqué", "truncated JSON") }; o.append(s.substring(p, p + 4).toInt(16).toChar()); p += 4 }
                    else -> o.append(e)
                }
            }
        }
    }
}
