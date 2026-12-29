package bolt.core

/** Paramètres annoncés dans l'en-tête de voix (message 01/02 sur le canal voix). Interprétation = hypothèse validée par l'écoute. */
data class VoiceParams(
    val sampleRate: Int = 16000,
    val subbands: Int = 8,
    val blocks: Int = 16,
    val bitpool: Int = 24,
    val raw: List<ProtoField> = emptyList()
) {
    /** Champ 10 = 1 quand le flux est déclenché par « OK Google », 0 quand c'est le téléphone qui l'a demandé. */
    val hotword: Boolean get() = raw.any { it.number == 10 && it.wireType == 0 && it.varint == 1L }

    companion object {
        /** Champs observés : 4 = fréquence, 5 = sous-bandes, 6 = blocs, 7 = bitpool. */
        fun fromProto(payload: ByteArray): VoiceParams? {
            val f = Proto.parse(payload) ?: return null
            fun v(n: Int) = f.firstOrNull { it.number == n && it.wireType == 0 }?.varint?.toInt()
            return VoiceParams(v(4) ?: 16000, v(5) ?: 8, v(6) ?: 16, v(7) ?: 24, f)
        }
    }
}

/** Extraction des trames SBC (52 octets, sans en-tête SBC) des messages audio 01/04 (`0a 34 <52 octets>`). */
object VoiceMessages {
    const val GROUP_VOICE = 0x01
    const val CMD_HEADER = 0x02
    const val CMD_AUDIO = 0x04

    fun audioFrame(m: BoltMessage): ByteArray? {
        if (m.group != GROUP_VOICE || m.command != CMD_AUDIO) return null
        val p = m.payload
        if (p.size < 2 || p[0] != 0x0A.toByte()) return null
        val n = p[1].toInt() and 0xFF
        if (n + 2 > p.size) return null
        return p.copyOfRange(2, 2 + n)
    }
}

/** Destination du son décodé. Aucune implémentation Gemini n'est fournie : brancher ici plus tard. */
interface VoiceSink {
    fun onVoiceStart(params: VoiceParams) {}
    /** PCM 16 bits mono, [params].sampleRate Hz. */
    fun onPcm(samples: ShortArray) {}
    fun onVoiceEnd() {}
}
