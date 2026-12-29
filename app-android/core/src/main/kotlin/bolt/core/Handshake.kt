package bolt.core

/**
 * Poignée de main rejouée telle qu'observée côté téléphone sur le canal de contrôle
 * (service f8d1fbe4-…). Rien d'autre n'est jamais émis par défaut.
 */
object Handshake {
    const val CONTROL_UUID = "f8d1fbe4-7966-4334-8024-ff96c9330e15"
    const val VOICE_UUID = "81c2e72a-0591-443e-a1ff-05f988593351"

    /** Premier message, envoyé seul : (5,12) vide, soit 4 octets. Avec 3 octets, tout le flux se décale. */
    val PRELUDE = byteArrayOf(0x05, 0x0c, 0x00, 0x00)

    /**
     * Commande micro (8,6), lue dans le firmware : champ 1 = 1 pour démarrer, 0 pour arrêter.
     * Jamais observée en capture. N'est envoyée que sur action de l'utilisateur.
     */
    val MIC_START = byteArrayOf(0x08, 0x06, 0x00, 0x02, 0x08, 0x01)
    val MIC_STOP = byteArrayOf(0x08, 0x06, 0x00, 0x02, 0x08, 0x00)

    /** Six messages vides observés (groupe/commande, longueur 0). */
    private val EMPTY_MESSAGES = listOf(
        0x04 to 0x02, 0x04 to 0x04, 0x04 to 0x11, 0x04 to 0x13, 0x04 to 0x15, 0x0e to 0x04
    )

    /**
     * Construit le bloc de 55 octets : 6 messages vides, message 03/01 (protobuf : champ1=… , champ2=horodatage ms
     * modulo 2^32, champ3=fuseau), puis 09/03 vide.
     */
    fun buildBlock(unixMillis: Long, timeZone: String = "Europe/Paris"): ByteArray {
        val tz = timeZone.toByteArray(Charsets.US_ASCII)
        require(tz.size < 128) { tr("fuseau trop long", "time zone too long") }
        val ts = unixMillis and 0xFFFFFFFFL
        val body = concat(
            byteArrayOf(0x08, 0xA2.toByte(), 0x03),            // champ 1 = 418 (valeur observée)
            byteArrayOf(0x10), Proto.varint(ts),               // champ 2 = horodatage
            byteArrayOf(0x1A, tz.size.toByte()), tz            // champ 3 = fuseau horaire
        )
        val parts = ArrayList<ByteArray>()
        for ((g, c) in EMPTY_MESSAGES) parts.add(BoltMessage(g, c, ByteArray(0)).encode())
        parts.add(BoltMessage(0x03, 0x01, body).encode())
        parts.add(BoltMessage(0x09, 0x03, ByteArray(0)).encode())
        return concat(*parts.toTypedArray())
    }

    /** Séquence complète à émettre : d'abord [PRELUDE], puis le bloc. */
    fun sequence(unixMillis: Long = System.currentTimeMillis(), timeZone: String = "Europe/Paris"): List<ByteArray> =
        listOf(PRELUDE.copyOf(), buildBlock(unixMillis, timeZone))
}
