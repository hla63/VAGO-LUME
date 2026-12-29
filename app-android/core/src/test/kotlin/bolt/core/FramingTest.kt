package bolt.core

import org.junit.Assert.*
import org.junit.Test
import java.util.Random

class FramingTest {
    private fun res(n: String) = javaClass.getResourceAsStream("/$n")!!.readBytes()

    @Test fun encodeDecodeRoundTrip() {
        val m = BoltMessage(1, 4, byteArrayOf(0x0a, 0x34, 1, 2, 3))
        assertEquals("01 04 00 05 0a 34 01 02 03", Hex.encode(m.encode()))
        assertEquals(listOf(m), MessageReassembler().feed(m.encode()))
    }

    @Test fun reassemblesVoiceStreamSplitInRandomChunks() {
        val frames = res("frames_52.bin")
        val header = Hex.decode("01 02 00 15 08 00 10 02 18 00 20 80 7d 28 08 30 10 38 18 40 00 48 00 50 01")
        val stream = java.io.ByteArrayOutputStream()
        stream.write(header)
        for (i in 0 until 300) {
            stream.write(BoltMessage(1, 4, concat(byteArrayOf(0x0a, 0x34), frames.copyOfRange(i * 52, i * 52 + 52))).encode())
        }
        val all = stream.toByteArray()
        val r = MessageReassembler()
        val rnd = Random(42)
        val got = ArrayList<BoltMessage>()
        var p = 0
        while (p < all.size) {
            val n = minOf(1 + rnd.nextInt(130), all.size - p)
            got.addAll(r.feed(all, p, n)); p += n
        }
        assertEquals(301, got.size)
        assertEquals(0, r.pendingBytes)
        assertEquals(0, r.resets)
        assertEquals("01/02", got[0].tag)
        for (i in 0 until 300) assertArrayEquals(frames.copyOfRange(i * 52, i * 52 + 52), VoiceMessages.audioFrame(got[i + 1]))
    }

    @Test fun voiceHeaderParams() {
        val p = Hex.decode("08 00 10 02 18 00 20 80 7d 28 08 30 10 38 18 40 00 48 00 50 01")
        val vp = VoiceParams.fromProto(p)!!
        assertEquals(16000, vp.sampleRate); assertEquals(8, vp.subbands); assertEquals(16, vp.blocks); assertEquals(24, vp.bitpool)
    }

    @Test fun garbageHeaderResetsInsteadOfHanging() {
        val r = MessageReassembler(maxPayload = 100)
        val out = r.feed(byteArrayOf(1, 4, 0x7f, 0x7f, 1, 2, 3))
        assertTrue(out.isEmpty()); assertEquals(1, r.resets); assertEquals(0, r.pendingBytes)
    }
}
