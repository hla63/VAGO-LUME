package bolt.core

/** Sens des messages que le Bolt envoie de lui-même (analyse du firmware, recoupée avec les journaux). */
object BoltEvents {
    enum class Kind(private val fr: String, private val en: String) {
        PRESS("bouton : appui", "button: press"),
        SHORT("bouton : appui court", "button: short press"),
        LONG("bouton : appui maintenu (0,5 s ou plus)", "button: held (0.5 s or more)"),
        DOUBLE("bouton : double appui", "button: double press"),
        OTHER("bouton : geste non répertorié", "button: unlisted gesture"),
        HOTWORD("mot-clé « OK Google » détecté", "“OK Google” wake word detected");

        val label get() = tr(fr, en)
    }

    private val PRESS = byteArrayOf(0x01, 0x02)
    private val SHORT = byteArrayOf(0x06, 0x07, 0x08, 0x0b, 0x17, 0x19, 0x1c)
    private val LONG = byteArrayOf(0x18, 0x19, 0x1b)
    private val DOUBLE = byteArrayOf(0x1d, 0x1e)            // constaté sur l'appareil les 24 et 25/12/2026

    /** (8,13) : sons enregistrés dans le Bolt (mic-open et mic-close). Ne modifie aucun réglage. */
    val SOUND_START = byteArrayOf(0x08, 0x0d, 0x00, 0x02, 0x08, 0x01)
    val SOUND_END = byteArrayOf(0x08, 0x0d, 0x00, 0x02, 0x08, 0x02)

    /** Renvoie null si le message n'est ni un geste du bouton (1,9) ni le mot-clé (1,10). */
    fun kind(m: BoltMessage): Kind? {
        if (m.group != 0x01) return null
        if (m.command == 0x0a) return Kind.HOTWORD
        if (m.command != 0x09) return null
        val b = Proto.parse(m.payload)?.firstOrNull { it.number == 1 && it.wireType == 2 }?.bytes ?: return Kind.OTHER
        return when {
            b.contentEquals(PRESS) -> Kind.PRESS
            b.contentEquals(SHORT) -> Kind.SHORT
            b.contentEquals(LONG) -> Kind.LONG
            b.contentEquals(DOUBLE) -> Kind.DOUBLE
            else -> Kind.OTHER
        }
    }

    /**
     * (8,11) vide : demande au téléphone d'ouvrir son assistant par le mains-libres (AT+BVRA) ; un second envoi annule.
     * N'écrit rien dans le Bolt. D'après la sauvegarde, la reconnaissance vocale n'est pas activée dans ses réglages
     * mains-libres (PSKEY_USR13, bit 3) : la commande AT ne devrait donc pas partir. Pas essayé sur l'appareil.
     */
    val PHONE_ASSISTANT = byteArrayOf(0x08, 0x0b, 0x00, 0x00)

    /**
     * Temps écoulé depuis le démarrage du Bolt, en ms, joint à certains messages :
     * champ 1 du mot-clé (1,10), champ 1.2 du diagnostic audio (5,4). Null si le message n'en contient pas.
     */
    fun uptimeMs(m: BoltMessage): Long? {
        fun number(p: ByteArray, n: Int) = Proto.parse(p)?.firstOrNull { it.number == n && it.wireType == 0 }?.varint
        return when {
            m.group == 0x01 && m.command == 0x0a -> number(m.payload, 1)
            m.group == 0x05 && m.command == 0x04 ->
                Proto.parse(m.payload)?.firstOrNull { it.number == 1 && it.wireType == 2 }?.bytes?.let { number(it, 2) }
            else -> null
        }
    }

    /** Texte du plantage de la puce qui reconnaît « OK Google », tel qu'il est écrit dans le firmware. */
    private const val HOTWORD_CHIP_CRASH = "CONEXANT DSP CRASH"

    /** (5,2) : panne signalée par le Bolt, en clair. Null pour tout autre message. */
    fun failure(m: BoltMessage): String? {
        if (m.group != 0x05 || m.command != 0x02) return null
        // Le texte peut être suivi d'un octet nul
        val text = Proto.parse(m.payload)?.firstOrNull { it.number == 1 && it.wireType == 2 }?.bytes
            ?.takeWhile { it != 0.toByte() }?.filter { it in 32..126 }?.toByteArray()?.let { String(it, Charsets.US_ASCII) }.orEmpty()
        return when {
            HOTWORD_CHIP_CRASH in text -> tr("la puce qui reconnaît « OK Google » a planté", "the chip that recognizes “OK Google” crashed")
            text.isEmpty() -> tr("sans précision", "no details")
            else -> text
        }
    }

    /** Lecture seule des profils audio : (9,5) vide. Le Bolt répond (9,4) avec deux booléens. */
    val READ_AUDIO_PROFILES = byteArrayOf(0x09, 0x05, 0x00, 0x00)

    /**
     * (9,4) : ÉCRIT un réglage permanent dans le Bolt (champ 1 = A2DP, champ 2 = mains-libres), qui redémarre ensuite.
     * Lu dans le firmware. À n'envoyer qu'après confirmation à l'écran.
     */
    fun writeAudioProfiles(on: Boolean): ByteArray {
        val v: Byte = if (on) 1 else 0
        return byteArrayOf(0x09, 0x04, 0x00, 0x04, 0x08, v, 0x10, v)
    }

    /** Réponse (9,4) décodée : champ 1 = musique (A2DP), champ 2 = mains-libres (HFP). Un champ absent vaut 0. */
    data class AudioProfiles(val a2dp: Boolean, val handsFree: Boolean)

    fun audioProfiles(m: BoltMessage): AudioProfiles? {
        if (m.group != 0x09 || m.command != 0x04) return null
        val f = Proto.parse(m.payload) ?: return null
        fun on(n: Int) = f.any { it.number == n && it.wireType == 0 && it.varint != 0L }
        return AudioProfiles(on(1), on(2))
    }
}
