package bolt.core

import org.junit.Assert.*
import org.junit.Test

class ProtoHexTest {
    @Test fun parsesHandshakeBody() {
        val body = Hex.decode("08 a2 03 10 d1 fe 9d bd 0a 1a 0c 45 75 72 6f 70 65 2f 50 61 72 69 73")
        val f = Proto.parse(body)!!
        assertEquals(3, f.size)
        assertEquals(418L, f[0].varint)
        assertEquals("d1 fe 9d bd 0a", Hex.encode(Proto.varint(f[1].varint)))
        assertEquals("Europe/Paris", f[2].asText())
    }

    @Test fun varintRoundTrip() {
        for (v in longArrayOf(0, 1, 127, 128, 300, 0xFFFFFFFFL)) {
            val b = Proto.varint(v)
            assertEquals(v, Proto.readVarint(b, 0)!!.first)
        }
    }

    @Test fun rejectsTruncated() {
        assertNull(Proto.parse(byteArrayOf(0x1a, 0x05, 1, 2)))
    }

    @Test fun hexRoundTrip() {
        assertEquals("de ad be ef", Hex.encode(Hex.decode("0xDE:AD BE,EF")))
        assertThrows(IllegalArgumentException::class.java) { Hex.decode("abc") }
    }

    private fun assertThrows(c: Class<out Throwable>, r: () -> Unit) {
        try { r() } catch (e: Throwable) { if (c.isInstance(e)) return; throw e }
        fail("exception attendue")
    }
}
