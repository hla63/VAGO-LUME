package bolt.core

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SbcTest {
    private fun res(n: String) = javaClass.getResourceAsStream("/$n")!!.readBytes()

    @Test fun headerCrcMatchesIndependentComputation() {
        val frames = res("frames_52.bin")
        // son de synthèse encodé par ffmpeg : en-têtes tels que ffmpeg les a écrits
        assertEquals("9c 31 18 9d", Hex.encode(SbcDecoder.header(frames, off = 0)))
        assertEquals("9c 31 18 03", Hex.encode(SbcDecoder.header(frames, off = 52)))
        assertEquals("9c 31 18 13", Hex.encode(SbcDecoder.header(frames, off = 1999 * 52)))
    }

    @Test fun payloadSizeIs52() {
        assertEquals(52, SbcDecoder(16, 24).payloadBytes)
        assertEquals(128, SbcDecoder(16, 24).samplesPerFrame)
    }

    @Test fun bitAllocationUsesWholeBitpoolOnAllFrames() {
        val frames = res("frames_52.bin")
        val dec = SbcDecoder()
        for (i in 0 until 2000) {
            dec.decode(frames, i * 52, 52)
            assertEquals("trame $i", 24, dec.lastBits.sum())
        }
    }

    @Test fun decodedAudioMatchesFfmpegReference() {
        val frames = res("frames_52.bin")
        val ref = ByteBuffer.wrap(res("ref_pcm16le.raw")).order(ByteOrder.LITTLE_ENDIAN)
        val n = 2000
        val dec = SbcDecoder()
        var sumSq = 0.0; var maxErr = 0; var count = 0; var peak = 0
        for (i in 0 until n) {
            val pcm = dec.decode(frames, i * 52, 52)
            for (j in pcm.indices) {
                val r = ref.getShort((i * 128 + j) * 2).toInt()
                val e = pcm[j] - r
                sumSq += e.toDouble() * e; maxErr = maxOf(maxErr, kotlin.math.abs(e)); count++
                peak = maxOf(peak, kotlin.math.abs(r))
            }
        }
        val rms = Math.sqrt(sumSq / count)
        println("SBC vs ffmpeg : rms=$rms max=$maxErr crête=$peak échantillons=$count")
        assertTrue("signal non nul", peak > 500)
        assertTrue("erreur RMS $rms", rms < 1.2)
        assertTrue("erreur max $maxErr", maxErr <= 4)
    }

    @Test fun zeroFrameDecodesToNearSilence() {
        // facteurs d'échelle nuls : amplitude très faible, pas d'exception
        val pcm = SbcDecoder().decode(ByteArray(52))
        assertEquals(128, pcm.size)
        assertTrue(pcm.all { kotlin.math.abs(it.toInt()) <= 100 })
    }
}
