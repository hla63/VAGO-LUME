package bolt.core

/**
 * Décodeur SBC (A2DP) mono, 8 sous-bandes, écrit pour ce projet d'après l'algorithme de synthèse de la
 * spécification A2DP (bit allocation, déquantification, matriçage, fenêtrage).
 *
 * Limites : mono uniquement, 8 sous-bandes, blocs 4/8/12/16, allocation loudness ou SNR.
 *
 * Fenêtre de synthèse [WINDOW] : les 80 coefficients n'ont pas été recopiés d'une bibliothèque ; ils ont été
 * mesurés par sondage de la réponse impulsionnelle d'un décodeur de référence (ffmpeg/libavcodec) puis
 * symétrisés (précision ~1e-5). Ils correspondent à la table D de la spécification (échelle ×8, signe inclus).
 * Les coefficients des positions 8k+4 (k pair) sont multipliés par un zéro exact dans le matriçage et valent
 * donc la valeur miroir sans conséquence.
 */
class SbcDecoder(
    val blocks: Int = 16,
    val bitpool: Int = 24,
    val loudness: Boolean = true,
    val sampleRateIndex: Int = 0 // 0 = 16 kHz, 1 = 32 kHz, 2 = 44,1 kHz, 3 = 48 kHz
) {
    init {
        require(blocks in intArrayOf(4, 8, 12, 16)) { tr("blocs non supportés", "unsupported blocks") }
        require(bitpool in 2..250)
    }

    private val v = DoubleArray(160)
    private val sf = IntArray(SUBBANDS)

    /** Longueur d'une trame SANS l'en-tête de 4 octets, en octets. */
    val payloadBytes: Int get() = (SUBBANDS * 4 + blocks * bitpool + 7) / 8

    /** Nombre d'échantillons PCM par trame. */
    val samplesPerFrame: Int get() = blocks * SUBBANDS

    /** Remet à zéro la mémoire du filtre (début d'un nouvel enregistrement). */
    fun reset() { v.fill(0.0) }

    /** Dernière allocation de bits calculée (pour le diagnostic). */
    val lastBits = IntArray(SUBBANDS)

    /** Décode une trame sans en-tête SBC ; renvoie [samplesPerFrame] échantillons. */
    fun decode(frame: ByteArray, off: Int = 0, len: Int = frame.size - off): ShortArray {
        require(len >= payloadBytes) { tr("trame trop courte : $len < $payloadBytes", "frame too short: $len < $payloadBytes") }
        val br = BitReader(frame, off)
        for (sb in 0 until SUBBANDS) sf[sb] = br.read(4)
        val bits = allocate(sf, bitpool, loudness, sampleRateIndex)
        bits.copyInto(lastBits)
        val out = ShortArray(samplesPerFrame)
        val s = DoubleArray(SUBBANDS)
        val u = DoubleArray(80)
        for (blk in 0 until blocks) {
            for (sb in 0 until SUBBANDS) {
                val b = bits[sb]
                s[sb] = if (b == 0) 0.0 else {
                    val levels = (1 shl b) - 1
                    val a = br.read(b)
                    ((a * 2 + 1).toDouble() / levels - 1.0) * (1 shl (sf[sb] + 1)).toDouble()
                }
            }
            System.arraycopy(v, 0, v, 16, 144)
            for (i in 0 until 16) {
                var acc = 0.0
                val row = MATRIX[i]
                for (k in 0 until SUBBANDS) acc += row[k] * s[k]
                v[i] = acc
            }
            for (i in 0 until 5) {
                for (j in 0 until 8) {
                    u[i * 16 + j] = v[i * 32 + j]
                    u[i * 16 + 8 + j] = v[i * 32 + 24 + j]
                }
            }
            for (j in 0 until 8) {
                var acc = 0.0
                for (i in 0 until 10) acc += u[j + 8 * i] * WINDOW[j + 8 * i]
                val r = Math.round(acc)
                out[blk * 8 + j] = (if (r > 32767) 32767 else if (r < -32768) -32768 else r.toInt()).toShort()
            }
        }
        return out
    }

    private class BitReader(val d: ByteArray, val base: Int) {
        var pos = 0
        fun read(n: Int): Int {
            var r = 0
            for (i in 0 until n) {
                val byte = d[base + (pos ushr 3)].toInt()
                r = (r shl 1) or ((byte ushr (7 - (pos and 7))) and 1)
                pos++
            }
            return r
        }
    }

    companion object {
        const val SUBBANDS = 8

        private val OFFSET8 = arrayOf(
            intArrayOf(-2, 0, 0, 0, 0, 0, 0, 1),
            intArrayOf(-3, 0, 0, 0, 0, 0, 1, 2),
            intArrayOf(-4, 0, 0, 0, 0, 0, 1, 2),
            intArrayOf(-4, 0, 0, 0, 0, 0, 1, 2)
        )

        private val MATRIX: Array<DoubleArray> = Array(16) { i ->
            DoubleArray(SUBBANDS) { k -> Math.cos((i + 4) * (2 * k + 1) * Math.PI / 16.0) }
        }

        /** Allocation de bits (mono) de la spécification A2DP. */
        fun allocate(scale: IntArray, bitpool: Int, loudness: Boolean, freqIndex: Int = 0): IntArray {
            val n = SUBBANDS
            val need = IntArray(n)
            for (sb in 0 until n) {
                need[sb] = if (loudness) {
                    if (scale[sb] == 0) -5 else {
                        val l = scale[sb] - OFFSET8[freqIndex][sb]
                        if (l > 0) l / 2 else l
                    }
                } else scale[sb]
            }
            val maxNeed = need.max()
            var bitcount = 0
            var slicecount = 0
            var bitslice = maxNeed + 1
            do {
                bitslice--
                bitcount += slicecount
                slicecount = 0
                for (sb in 0 until n) {
                    if (need[sb] > bitslice + 1 && need[sb] < bitslice + 16) slicecount++
                    else if (need[sb] == bitslice + 1) slicecount += 2
                }
            } while (bitcount + slicecount < bitpool)
            if (bitcount + slicecount == bitpool) { bitcount += slicecount; bitslice-- }
            val bits = IntArray(n) { sb -> if (need[sb] < bitslice + 2) 0 else minOf(need[sb] - bitslice, 16) }
            var sb = 0
            while (bitcount < bitpool && sb < n) {
                if (bits[sb] in 2..15) { bits[sb]++; bitcount++ }
                else if (need[sb] == bitslice + 1 && bitpool > bitcount + 1) { bits[sb] = 2; bitcount += 2 }
                sb++
            }
            sb = 0
            while (bitcount < bitpool && sb < n) {
                if (bits[sb] < 16) { bits[sb]++; bitcount++ }
                sb++
            }
            return bits
        }

        /** CRC-8 SBC (polynôme 0x1D, init 0x0F). */
        fun crc8(data: ByteArray, off: Int = 0, len: Int = data.size - off): Int {
            var crc = 0x0F
            for (i in off until off + len) {
                crc = crc xor (data[i].toInt() and 0xFF)
                repeat(8) { crc = if (crc and 0x80 != 0) ((crc shl 1) xor 0x1D) and 0xFF else (crc shl 1) and 0xFF }
            }
            return crc
        }

        private fun blocksCode(b: Int) = when (b) { 4 -> 0; 8 -> 1; 12 -> 2; else -> 3 }

        /**
         * Reconstruit l'en-tête SBC de 4 octets (mono, 8 sous-bandes) devant une trame sans en-tête :
         * 0x9C, octet de configuration, bitpool, CRC-8 sur [config, bitpool, 4 octets de facteurs d'échelle].
         */
        fun header(frame: ByteArray, bitpool: Int = 24, blocks: Int = 16, loudness: Boolean = true,
                   freqIndex: Int = 0, off: Int = 0): ByteArray {
            val cfg = (freqIndex shl 6) or (blocksCode(blocks) shl 4) or ((if (loudness) 0 else 1) shl 1) or 1
            val crcIn = byteArrayOf(cfg.toByte(), bitpool.toByte(), frame[off], frame[off + 1], frame[off + 2], frame[off + 3])
            return byteArrayOf(0x9C.toByte(), cfg.toByte(), bitpool.toByte(), crc8(crcIn).toByte())
        }

        /** Trame SBC complète (en-tête + charge) lisible par `ffmpeg -f sbc`. */
        fun withHeader(frame: ByteArray, bitpool: Int = 24, blocks: Int = 16, loudness: Boolean = true): ByteArray =
            concat(header(frame, bitpool, blocks, loudness), frame)

        /** Coefficients de la fenêtre de synthèse (80). Voir la note de la classe. */
        val WINDOW = doubleArrayOf(
        0.0000000, -0.0012815, -0.0027468, -0.0044557, -0.0065912, -0.0091245, -0.0118406, -0.0142821,
        -0.0161129, -0.0168452, -0.0159605, -0.0129399, -0.0072316, 0.0014033, 0.0131839, 0.0279535,
        -0.0452725, -0.0642405, -0.0836785, -0.1019911, -0.1172478, -0.1272593, -0.1297898, -0.1225592,
        -0.1035131, -0.0708616, -0.0234064, 0.0393067, 0.1170967, 0.2088645, 0.3125892, 0.4254802,
        -0.5439836, -0.6638891, -0.7805880, -0.8896127, -0.9861462, -1.0661604, -1.1259858, -1.1631783,
        -1.1756224, -1.1631783, -1.1259858, -1.0661604, -0.9861462, -0.8896127, -0.7805880, -0.6638891,
        0.5439836, 0.4254802, 0.3125892, 0.2088645, 0.1170967, 0.0393067, -0.0234064, -0.0708616,
        -0.1035131, -0.1225592, -0.1297898, -0.1272593, -0.1172478, -0.1019911, -0.0836785, -0.0642405,
        0.0452725, 0.0279535, 0.0131839, 0.0014033, -0.0072316, -0.0129399, -0.0159605, -0.0168452,
        -0.0161129, -0.0142821, -0.0118406, -0.0091245, -0.0065912, -0.0044557, -0.0027468, -0.0012815
        )
    }
}
