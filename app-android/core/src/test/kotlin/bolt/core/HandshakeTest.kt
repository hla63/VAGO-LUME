package bolt.core

import org.junit.Assert.*
import org.junit.Test

class HandshakeTest {
    private fun res(n: String) = javaClass.getResourceAsStream("/$n")!!.readBytes()

    @Test fun blockMatchesCapturedPhoneHandshake() {
        val captured = res("handshake_capture.bin")
        assertEquals(55, captured.size)
        // horodatage de la capture = varint du champ 2 du message 03/01
        val msgs = MessageReassembler().feed(captured)
        assertEquals(8, msgs.size)
        val body = msgs[6].payload
        val ts = Proto.parse(body)!!.first { it.number == 2 }.varint
        val rebuilt = Handshake.buildBlock(ts, "Europe/Paris")
        assertArrayEquals(captured, rebuilt)
    }

    @Test fun timestampIsMillisModulo32Bits() {
        val a = Handshake.buildBlock(0x1_0000_0005L)
        val b = Handshake.buildBlock(5L)
        assertArrayEquals(a, b)
    }

    @Test fun sequenceStartsWithPrelude() {
        val s = Handshake.sequence(1L)
        assertEquals("05 0c 00 00", Hex.encode(s[0]))
        assertEquals(51, s[1].size) // varint d'1 octet au lieu de 5
    }

    /** Vu par le récepteur, le flux complet doit se découper en 9 messages, sans reste. */
    @Test fun wholeSequenceParsesAsNineMessages() {
        val all = Handshake.sequence().fold(ByteArray(0)) { a, b -> a + b }
        val tags = MessageReassembler().feed(all).map { it.tag }
        assertEquals(listOf("05/0c","04/02","04/04","04/11","04/13","04/15","0e/04","03/01","09/03"), tags)
        assertEquals("aucun octet perdu", 59, all.size)
    }

    @Test fun micCommandsAreWellFormed() {
        val m = MessageReassembler().feed(Handshake.MIC_START + Handshake.MIC_STOP)
        assertEquals(listOf("08/06", "08/06"), m.map { it.tag })
        assertEquals(1L, Proto.parse(m[0].payload)!!.single().varint)
        assertEquals(0L, Proto.parse(m[1].payload)!!.single().varint)
    }

    /** Démarrage, trame, fin (1,3), trame tardive ignorée, nouveau démarrage ; série masquée dans le journal. */
    @Test fun voiceStartsStopsAndRestarts() {
        val ev = ArrayList<String>(); val logs = ArrayList<String>()
        val sink = object : VoiceSink {
            override fun onVoiceStart(params: VoiceParams) { ev.add("start") }
            override fun onPcm(samples: ShortArray) { ev.add("pcm") }
            override fun onVoiceEnd() { ev.add("end") }
        }
        val p = BoltProtocol(sink, { logs.add(it) })
        val head = Hex.decode("01 02 00 15 08 00 10 02 18 00 20 80 7d 28 08 30 10 38 18 40 00 48 00 50 01")
        val audio = Hex.decode("01 04 00 36 0a 34") + res("frames_52.bin").copyOfRange(0, 52)
        val end = byteArrayOf(1, 3, 0, 0)
        p.onVoiceBytes(head + audio); p.onControlBytes(end); p.onVoiceBytes(audio); p.onVoiceBytes(head + audio)
        assertEquals(listOf("start", "pcm", "end", "start", "pcm"), ev)
        val id = "R5360ABCDEF12345".toByteArray()
        p.onControlBytes(byteArrayOf(3, 2, 0, 18, 0x2a, 16) + id)
        assertFalse(logs.any { it.contains("ABCDEF") || it.contains("41 42 43 44 45 46") })
    }
}
