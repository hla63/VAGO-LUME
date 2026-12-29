package bolt.core

import java.io.OutputStream

enum class Channel(private val fr: String, private val en: String) {
    CONTROL("ctrl", "ctrl"), VOICE("voix", "voice");

    val label get() = tr(fr, en)
}

/**
 * Logique de protocole indépendante d'Android : reçoit les octets bruts de chaque canal, réassemble les
 * messages, décode les en-têtes de voix et le SBC, et alimente un [VoiceSink].
 *
 * @param log reçoit une ligne de texte par évènement (hexadécimal, messages décodés).
 * @param sbcOut si non nul, reçoit un flux `.sbc` (en-têtes reconstruits) lisible par ffmpeg.
 */
class BoltProtocol(
    private val sink: VoiceSink? = null,
    private val log: (String) -> Unit = {},
    private val sbcOut: OutputStream? = null,
    private val logAudioFrames: Boolean = false,
    private val onControlMessage: (BoltMessage) -> Unit = {}
) {
    private val ctrl = MessageReassembler()
    private val voice = MessageReassembler()
    private var params = VoiceParams()
    private var decoder = SbcDecoder(params.blocks, params.bitpool)
    private var voiceActive = false
    /** Vrai entre une fin de flux (1,3) et le prochain en-tête (1,2) : les trames tardives sont ignorées. */
    private var ended = false

    /** Horloge monotone (ns) de la dernière trame audio reçue. */
    @Volatile private var lastAudioNs = 0L

    var audioFrames = 0L
        private set
    var decodeErrors = 0L
        private set

    @Synchronized fun onControlBytes(data: ByteArray, off: Int = 0, n: Int = data.size - off) {
        log(tr("RX ctrl ${n} o", "RX ctrl ${n} B"))      // le contenu est journalisé une fois le message complet : le n° de série peut être à cheval sur deux lectures
        for (m in ctrl.feed(data, off, n)) {
            logMessage(Channel.CONTROL, m)
            if (m.group == VoiceMessages.GROUP_VOICE && m.command == 0x03) { endVoice(); ended = true }
            onControlMessage(m)
        }
    }

    @Synchronized fun onVoiceBytes(data: ByteArray, off: Int = 0, n: Int = data.size - off) {
        if (logAudioFrames) log(tr("RX voix ${n} o : ", "RX voice ${n} B: ") + Hex.encode(data, off, minOf(n, 64)) + if (n > 64) " …" else "")
        for (m in voice.feed(data, off, n)) onVoiceMessage(m)
    }

    /** À appeler à la déconnexion du canal voix. */
    @Synchronized fun onVoiceClosed() { endVoice() }

    /**
     * Secours après « Micro OFF » : si un flux est ouvert et qu'aucune trame n'est arrivée depuis [ms] (ni depuis
     * [sinceNs], l'instant de la demande), on le considère terminé. Renvoie vrai si aucun flux n'est ouvert au retour.
     */
    @Synchronized fun endIfSilent(ms: Long, sinceNs: Long): Boolean {
        if (!voiceActive) return true
        val last = if (lastAudioNs - sinceNs > 0) lastAudioNs else sinceNs
        if (System.nanoTime() - last < ms * 1_000_000) return false
        log(tr("VOIX : plus aucune trame depuis $ms ms, flux considéré terminé (sans message de fin)", "VOICE: no frames for $ms ms, stream considered finished (no end message)"))
        endVoice(); ended = true
        return true
    }

    private fun logMessage(ch: Channel, m: BoltMessage) {
        val p = maskSerial(m.payload.copyOf())
        val extra = if (p.isEmpty()) "" else " " + Proto.describe(p).replace(SERIAL, tr("R5360(masqué)", "R5360(hidden)")) + " | " + Hex.encode(p, 0, minOf(p.size, 64)) + if (p.size > 64) " …" else ""
        log(tr("MSG ${ch.label} ${m.tag} (${m.payload.size} o)$extra", "MSG ${ch.label} ${m.tag} (${m.payload.size} B)$extra"))
    }

    private fun onVoiceMessage(m: BoltMessage) {
        if (m.group == VoiceMessages.GROUP_VOICE && m.command == VoiceMessages.CMD_HEADER) {
            logMessage(Channel.VOICE, m)
            val p = VoiceParams.fromProto(m.payload)
            if (p != null) {
                params = p
                decoder = try { SbcDecoder(p.blocks, p.bitpool) } catch (e: IllegalArgumentException) {
                    log(tr("ERR paramètres de voix non supportés : $p", "ERR unsupported voice parameters: $p")); SbcDecoder()
                }
                voiceActive = true; ended = false
                log(tr("VOIX début : ${p.sampleRate} Hz, ${p.subbands} sous-bandes, ${p.blocks} blocs, bitpool ${p.bitpool}", "VOICE start: ${p.sampleRate} Hz, ${p.subbands} subbands, ${p.blocks} blocks, bitpool ${p.bitpool}"))
                sink?.onVoiceStart(p)
            }
            return
        }
        if (m.group == VoiceMessages.GROUP_VOICE && m.command == 0x03) {   // fin de flux annoncée par le Bolt
            logMessage(Channel.VOICE, m); endVoice(); ended = true; return
        }
        val frame = VoiceMessages.audioFrame(m)
        if (frame == null) { logMessage(Channel.VOICE, m); return }
        if (ended) return
        lastAudioNs = System.nanoTime()
        if (!voiceActive) { voiceActive = true; sink?.onVoiceStart(params) }
        audioFrames++
        if (frame.size < decoder.payloadBytes) { if (decodeErrors++ % 125 == 0L) log(tr("ERR trame audio trop courte (${frame.size} o), $decodeErrors au total", "ERR audio frame too short (${frame.size} B), $decodeErrors in total")); return }
        sbcOut?.write(SbcDecoder.withHeader(frame, params.bitpool, params.blocks))
        sink?.onPcm(decoder.decode(frame))
        if (logAudioFrames) log(tr("MSG voix 01/04 trame #$audioFrames", "MSG voice 01/04 frame #$audioFrames"))
        else if (audioFrames % 500L == 1L) log(tr("VOIX ${audioFrames} trames reçues", "VOICE ${audioFrames} frames received"))
    }

    private fun endVoice() {
        if (voiceActive) { voiceActive = false; sink?.onVoiceEnd(); log(tr("VOIX fin ($audioFrames trames)", "VOICE end ($audioFrames frames)")) }
    }

    /** Masque le numéro de série (« R5360… ») pour que le journal puisse être partagé. */
    private fun maskSerial(b: ByteArray): ByteArray {
        val tag = "R5360".toByteArray(Charsets.US_ASCII)
        for (i in 0..b.size - tag.size) if (tag.indices.all { b[i + it] == tag[it] }) {
            // « x » et non 0 : le message reste lisible, même quand le numéro est dans un champ imbriqué
            var k = i + tag.size
            while (k < b.size && (b[k].toInt().toChar().let { it in '0'..'9' || it in 'A'..'Z' || it in 'a'..'z' || it == '-' })) b[k++] = 'x'.code.toByte()
        }
        return b
    }

    private companion object { val SERIAL = Regex("R5360[A-Za-z0-9]+") }
}
