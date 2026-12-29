package bolt.core

/** Utilitaires hexadécimaux. */
object Hex {
    private val DIGITS = "0123456789abcdef".toCharArray()

    fun encode(b: ByteArray, off: Int = 0, len: Int = b.size - off, sep: String = " "): String {
        val sb = StringBuilder(len * 3)
        for (i in off until off + len) {
            if (sb.isNotEmpty()) sb.append(sep)
            val v = b[i].toInt() and 0xFF
            sb.append(DIGITS[v ushr 4]).append(DIGITS[v and 15])
        }
        return sb.toString()
    }

    /** Accepte des espaces, des ':' et des préfixes "0x". Lève IllegalArgumentException si invalide. */
    fun decode(s: String): ByteArray {
        val clean = s.replace("0x", "", ignoreCase = true).filter { !it.isWhitespace() && it != ':' && it != ',' }
        require(clean.length % 2 == 0) { tr("nombre impair de chiffres hexadécimaux", "odd number of hexadecimal digits") }
        return ByteArray(clean.length / 2) { i ->
            val hi = Character.digit(clean[2 * i], 16)
            val lo = Character.digit(clean[2 * i + 1], 16)
            require(hi >= 0 && lo >= 0) { tr("caractère non hexadécimal", "not a hexadecimal character") }
            ((hi shl 4) or lo).toByte()
        }
    }
}
