package bolt.core

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class GuardAndSdpTest {
    private fun no(hex: String) = RawGuard.refusal(Hex.decode(hex))

    @Test fun acceptsWholeHarmlessMessages() {
        assertNull(no("09 03 00 00"))
        assertNull(no("08 06 00 02 08 01"))
        assertNull(no("09 03 00 00 08 06 00 02 08 00"))
        for (b in Handshake.sequence()) assertNull(RawGuard.refusal(b))
        assertNull(RawGuard.refusal(Handshake.MIC_START)); assertNull(RawGuard.refusal(Handshake.MIC_STOP))
    }

    /** Un 02 à l'intérieur d'une charge utile n'est pas un en-tête. */
    @Test fun payloadBytesAreNotHeaders() { assertNull(no("08 06 00 04 02 05 00 00")) }

    @Test fun refusesFirmwareUpdateGroupAnywhere() {
        for (h in listOf("02 05 00 00", "02", "09 03 00 00 02 05 00 00", "08 06 00 02 08 01 02 01 00 01 00",
            "09 03 00 00 09 03 00 00 02")) {
            val r = no(h); assertNotNull(h, r); assertTrue(r!!, r.contains("groupe 2"))
        }
    }

    @Test fun refusesPersistentOrSystemCommands() {
        for (h in listOf("08 01 00 00", "08 05 00 02 08 00", "08 0b 00 00", "09 04 00 04 08 01 10 01", "0b 02 00 02 08 01",
            "01 07 00 00", "05 06 00 00", "05 07 00 00", "09 03 00 00 05 07 00 02 08 01", "09 05 00 00 09 04 00 04 08 01 10 01")) {
            val r = no(h); assertNotNull(h, r); assertTrue(r!!, r.contains("interdit"))
        }
        assertNull(RawGuard.refusal(BoltEvents.READ_AUDIO_PROFILES))
    }

    private fun msg(hex: String) = MessageReassembler().feed(Hex.decode(hex)).single()

    @Test fun buttonAndHotwordKinds() {
        assertEquals(BoltEvents.Kind.PRESS, BoltEvents.kind(msg("01 09 00 04 0a 02 01 02")))
        assertEquals(BoltEvents.Kind.SHORT, BoltEvents.kind(msg("01 09 00 09 0a 07 06 07 08 0b 17 19 1c")))
        assertEquals(BoltEvents.Kind.LONG, BoltEvents.kind(msg("01 09 00 05 0a 03 18 19 1b")))
        assertEquals(BoltEvents.Kind.OTHER, BoltEvents.kind(msg("01 09 00 03 0a 01 05")))
        assertEquals(BoltEvents.Kind.HOTWORD, BoltEvents.kind(msg("01 0a 00 06 08 84 a3 1d 10 01")))
        assertNull(BoltEvents.kind(msg("09 02 00 02 08 00")))
    }

    /** Messages (5,4) et (1,10) tirés du bilan du 27/12/2026 sur le vrai Bolt. */
    @Test fun readsUptime() {
        assertEquals(92827L, BoltEvents.uptimeMs(msg("05 04 00 08 0a 06 08 06 10 9b d5 05")))
        assertEquals(11904L, BoltEvents.uptimeMs(msg("05 04 00 07 0a 05 08 06 10 80 5d")))
        assertEquals(113196L, BoltEvents.uptimeMs(msg("01 0a 00 06 08 ac f4 06 10 01")))
        assertNull(BoltEvents.uptimeMs(msg("05 04 00 00")))
        assertNull(BoltEvents.uptimeMs(msg("01 09 00 04 0a 02 01 02")))
    }

    /** Compteurs et heures du même bilan : un seul redémarrage, entre 17:17:58 et 17:18:47. */
    @Test fun seesRestartOnce() {
        val u = BoltUptime()
        fun at(s: Double, up: Long) = u.restarted(up, 1_000_000 + (s * 1000).toLong())
        assertFalse(at(16.452, 92827))
        assertFalse(at(36.827, 113196)); assertFalse(at(37.628, 114000)); assertFalse(at(58.360, 134730))
        assertTrue(at(107.844, 11219))
        assertFalse(at(108.518, 11904)); assertFalse(at(112.233, 15619))
        // Longue absence : le compteur dépasse l'ancien, mais pas autant que le temps passé
        assertTrue(at(1112.0, 400_000))
        // Message retardé de quelques secondes : pas un redémarrage
        assertFalse(at(1125.0, 410_000))
    }

    @Test fun readsFailures() {
        val crash = "CONEXANT DSP CRASH".toByteArray()
        fun m(text: ByteArray) = BoltMessage(5, 2, byteArrayOf(0x0a, text.size.toByte()) + text)
        assertTrue(BoltEvents.failure(m(crash))!!.contains("OK Google"))
        assertTrue(BoltEvents.failure(m(crash + 0))!!.contains("OK Google"))
        assertEquals("AUTRE", BoltEvents.failure(m("AUTRE".toByteArray())))
        assertEquals("sans précision", BoltEvents.failure(BoltMessage(5, 2, ByteArray(0))))
        assertNull(BoltEvents.failure(BoltMessage(5, 4, ByteArray(0))))
    }

    @Test fun readsAudioProfiles() {
        assertEquals(BoltEvents.AudioProfiles(false, false), BoltEvents.audioProfiles(msg("09 04 00 04 08 00 10 00")))
        assertEquals(BoltEvents.AudioProfiles(true, false), BoltEvents.audioProfiles(msg("09 04 00 02 08 01")))
        assertEquals(BoltEvents.AudioProfiles(false, true), BoltEvents.audioProfiles(msg("09 04 00 04 08 00 10 01")))
        assertNull(BoltEvents.audioProfiles(msg("09 02 00 02 08 00")))
    }

    @Test fun silenceEndsStreamOnlyWhenQuiet() {
        val ev = ArrayList<String>()
        val p = BoltProtocol(object : VoiceSink {
            override fun onVoiceStart(params: VoiceParams) { ev.add("start") }
            override fun onVoiceEnd() { ev.add("end") }
        })
        val t0 = System.nanoTime()
        assertTrue(p.endIfSilent(50, t0))                              // rien d'ouvert
        p.onVoiceBytes(Hex.decode("01 02 00 15 08 00 10 02 18 00 20 80 7d 28 08 30 10 38 18 40 00 48 00 50 01"))
        p.onVoiceBytes(Hex.decode("01 04 00 36 0a 34") + ByteArray(52) { 0x55 })
        assertFalse(p.endIfSilent(50, System.nanoTime()))
        Thread.sleep(70)
        assertTrue(p.endIfSilent(50, t0)); assertEquals(listOf("start", "end"), ev)
    }

    /** Le numéro de série n'apparaît jamais, ni en texte ni en hexadécimal, même imbriqué ou coupé entre deux lectures. */
    @Test fun serialIsAlwaysMasked() {
        val serial = "R5360ABCD1234567".toByteArray()
        val inner = byteArrayOf(0x0a, serial.size.toByte()) + serial + byteArrayOf(0x10, 1)
        for (body in listOf(inner, byteArrayOf(0x12, inner.size.toByte()) + inner)) for (cut in 1 until body.size + 4) {
            val logs = ArrayList<String>()
            val p = BoltProtocol(null, { logs.add(it) })
            val b = BoltMessage(3, 2, body).encode()
            p.onControlBytes(b, 0, cut); p.onControlBytes(b, cut, b.size - cut)
            val all = logs.joinToString("\n")
            assertTrue(all, all.contains("MSG"))
            assertFalse(all, all.contains("ABCD") || all.replace(" ", "").contains("41424344", true) || all.replace(" ", "").contains("34353637"))
        }
    }

    @Test fun refusesTruncatedMessages() {
        for (h in listOf("", "05 0c 00", "09 03 00 04 00", "09 03 00 00 08", "09 03 ff ff 00")) assertNotNull(h, no(h))
    }

    /** Propriété : si l'envoi est accepté, le découpage vu par le Bolt ne contient aucun message du groupe 2. */
    @Test fun acceptedInputNeverContainsGroup2() {
        val rnd = java.util.Random(7); var ok = 0
        repeat(200_000) {
            val b = ByteArray(rnd.nextInt(24)) { rnd.nextInt(6).toByte() }
            if (RawGuard.refusal(b) == null) {
                ok++
                val r = MessageReassembler(); assertTrue(r.feed(b).none { m -> m.group == 2 }); assertEquals(0, r.pendingBytes)
            }
        }
        assertTrue(ok > 100)
    }

    private fun short(id: Int) = UUID.fromString("0000%04x-0000-1000-8000-00805f9b34fb".format(id))

    @Test fun namesServices() {
        assertEquals("Mains-libres (HFP)", SdpServices.name(short(0x111e)))
        assertEquals("Casque (HSP)", SdpServices.name(short(0x1108)))
        assertEquals("AudioWear (contrôle)", SdpServices.name(UUID.fromString(Handshake.CONTROL_UUID)))
        assertEquals("AudioWear Voice (voix)", SdpServices.name(UUID.fromString("51335988-f905-ffa1-3e44-91052ae7c281")))
        assertEquals("inconnu", SdpServices.name(UUID.fromString("12345678-0000-1000-8000-00805f9b34fc")))
        assertEquals("110b  Musique, réception (A2DP)", SdpServices.lines(listOf(short(0x110b), short(0x110b))).single())
    }

    @Test fun concludes() {
        val only = listOf(UUID.fromString(Handshake.CONTROL_UUID), UUID.fromString(Handshake.VOICE_UUID))
        assertTrue(SdpServices.conclusion(only).all { it.endsWith("non annoncé") })
        val c = SdpServices.conclusion(only + short(0x111e))
        assertEquals("Mains-libres (HFP) : ANNONCÉ", c[0]); assertTrue(c[2].endsWith("non annoncé"))
    }

    /** Longueur protobuf énorme : doit être rejetée, sans exception. */
    @Test fun hugeProtobufLengthIsRejected() {
        assertNull(Proto.parse(byteArrayOf(0x0a) + Proto.varint(Long.MAX_VALUE)))
    }

    /** Octets exacts du réglage permanent, relus par notre propre décodeur ; toujours refusés dans l'envoi libre. */
    @Test fun audioProfileWriteBytes() {
        assertEquals("09 04 00 04 08 01 10 01", Hex.encode(BoltEvents.writeAudioProfiles(true)))
        assertEquals("09 04 00 04 08 00 10 00", Hex.encode(BoltEvents.writeAudioProfiles(false)))
        for (on in listOf(true, false)) {
            val b = BoltEvents.writeAudioProfiles(on)
            assertEquals(BoltEvents.AudioProfiles(on, on), BoltEvents.audioProfiles(MessageReassembler().feed(b).single()))
            assertNotNull(RawGuard.refusal(b))
        }
    }
}
