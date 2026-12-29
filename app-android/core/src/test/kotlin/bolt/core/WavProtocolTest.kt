package bolt.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class WavProtocolTest {
    private fun res(n: String) = javaClass.getResourceAsStream("/$n")!!.readBytes()

    @Test fun wavHeader() {
        val w = Wav.encode(shortArrayOf(1, -2, 3), 16000)
        assertEquals(44 + 6, w.size)
        assertEquals("RIFF", String(w, 0, 4)); assertEquals("WAVE", String(w, 8, 4))
        assertEquals(16000, java.nio.ByteBuffer.wrap(w, 24, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int)
        assertEquals(6, java.nio.ByteBuffer.wrap(w, 40, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int)
    }

    @Test fun streamingWavPatchesHeader() {
        val f = File.createTempFile("bolt", ".wav")
        try {
            StreamingWav(f, 16000).use { it.write(ShortArray(100) { i -> i.toShort() }); it.write(ShortArray(28)) }
            val b = f.readBytes()
            assertEquals(44 + 256, b.size)
            assertEquals(256, java.nio.ByteBuffer.wrap(b, 40, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int)
            assertEquals(36 + 256, java.nio.ByteBuffer.wrap(b, 4, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int)
        } finally { f.delete() }
    }

    private class Collect : VoiceSink {
        var started = 0; var ended = 0; val pcm = ArrayList<ShortArray>()
        override fun onVoiceStart(params: VoiceParams) { started++ }
        override fun onPcm(samples: ShortArray) { pcm.add(samples) }
        override fun onVoiceEnd() { ended++ }
    }

    @Test fun protocolDecodesVoiceStreamEndToEnd() {
        val frames = res("frames_52.bin")
        val ref = java.nio.ByteBuffer.wrap(res("ref_pcm16le.raw")).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val stream = java.io.ByteArrayOutputStream()
        stream.write(Hex.decode("01 02 00 15 08 00 10 02 18 00 20 80 7d 28 08 30 10 38 18 40 00 48 00 50 01"))
        for (i in 0 until 100) stream.write(BoltMessage(1, 4, concat(byteArrayOf(0x0a, 0x34), frames.copyOfRange(i * 52, i * 52 + 52))).encode())
        val sink = Collect(); val lines = ArrayList<String>(); val sbc = java.io.ByteArrayOutputStream()
        val proto = BoltProtocol(sink, { lines.add(it) }, sbc)
        val all = stream.toByteArray()
        var p = 0
        while (p < all.size) { val n = minOf(97, all.size - p); proto.onVoiceBytes(all, p, n); p += n }
        proto.onVoiceClosed()
        assertEquals(100, sink.pcm.size); assertEquals(1, sink.started); assertEquals(1, sink.ended)
        assertEquals(100L * 56, sbc.size().toLong())
        var maxErr = 0
        for (i in 0 until 100) for (j in 0 until 128) maxErr = maxOf(maxErr, kotlin.math.abs(sink.pcm[i][j] - ref.getShort((i * 128 + j) * 2)))
        assertTrue("erreur max $maxErr", maxErr <= 4)
        assertTrue(lines.any { it.startsWith("VOIX début") })
    }

    @Test fun controlMessagesAreLogged() {
        val lines = ArrayList<String>()
        BoltProtocol(null, { lines.add(it) }).onControlBytes(Hex.decode("09 02 00 02 08 00"))
        assertTrue(lines.any { it.contains("09/02") && it.contains("1=0") })
    }
}
