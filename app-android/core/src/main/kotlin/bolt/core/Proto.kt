package bolt.core

/** Champ protobuf décodé. [wireType] : 0 = varint, 1 = 64 bits, 2 = longueur+octets, 5 = 32 bits. */
data class ProtoField(val number: Int, val wireType: Int, val varint: Long = 0, val bytes: ByteArray? = null) {
    /** Texte si les octets sont de l'ASCII imprimable, sinon null. */
    fun asText(): String? = bytes?.takeIf { b -> b.isNotEmpty() && b.all { it in 32..126 } }?.let { String(it, Charsets.US_ASCII) }

    override fun toString(): String = when (wireType) {
        0 -> "$number=$varint"
        2 -> "$number=" + (asText()?.let { "\"$it\"" } ?: "[" + Hex.encode(bytes!!) + "]")
        else -> "$number=(type $wireType)"
    }
    override fun equals(other: Any?) = other is ProtoField && number == other.number &&
        wireType == other.wireType && varint == other.varint && java.util.Arrays.equals(bytes, other.bytes)
    override fun hashCode() = number * 31 + wireType + varint.hashCode()
}

/** Lecteur protobuf minimal (lecture seule, sans schéma). */
object Proto {
    /** Décode [data] ; renvoie null si le contenu n'est pas du protobuf valide. */
    fun parse(data: ByteArray): List<ProtoField>? {
        val out = ArrayList<ProtoField>()
        var p = 0
        while (p < data.size) {
            val (key, p1) = readVarint(data, p) ?: return null
            p = p1
            val num = (key ushr 3).toInt()
            val wt = (key and 7).toInt()
            if (num == 0) return null
            when (wt) {
                0 -> { val (v, p2) = readVarint(data, p) ?: return null; p = p2; out.add(ProtoField(num, 0, v)) }
                1 -> { if (p + 8 > data.size) return null; out.add(ProtoField(num, 1, 0, data.copyOfRange(p, p + 8))); p += 8 }
                5 -> { if (p + 4 > data.size) return null; out.add(ProtoField(num, 5, 0, data.copyOfRange(p, p + 4))); p += 4 }
                2 -> {
                    val (l, p2) = readVarint(data, p) ?: return null
                    if (l < 0 || l > data.size - p2) return null   // forme sans débordement
                    out.add(ProtoField(num, 2, 0, data.copyOfRange(p2, p2 + l.toInt()))); p = p2 + l.toInt()
                }
                else -> return null
            }
        }
        return out
    }

    fun readVarint(d: ByteArray, start: Int): Pair<Long, Int>? {
        var v = 0L; var shift = 0; var p = start
        while (p < d.size && shift < 64) {
            val b = d[p++].toInt() and 0xFF
            v = v or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return v to p
            shift += 7
        }
        return null
    }

    fun varint(value: Long): ByteArray {
        var v = value
        val o = java.io.ByteArrayOutputStream()
        while (true) {
            val b = (v and 0x7F).toInt()
            v = v ushr 7
            if (v == 0L) { o.write(b); break } else o.write(b or 0x80)
        }
        return o.toByteArray()
    }

    fun describe(data: ByteArray): String = parse(data)?.joinToString(" ") ?: "(non protobuf)"
}
