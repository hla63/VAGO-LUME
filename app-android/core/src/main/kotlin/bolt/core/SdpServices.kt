package bolt.core

import java.util.UUID

/** Noms en clair des services Bluetooth classiques, et conclusion lisible sur ceux du Bolt. */
object SdpServices {
    private val SHORT = mapOf(
        0x1101 to "Port série (SPP)",
        0x1108 to "Casque (HSP)", 0x1131 to "Casque (HSP, côté casque)", 0x1112 to "Casque, passerelle (HSP AG)",
        0x111E to "Mains-libres (HFP)", 0x111F to "Mains-libres, passerelle (HFP AG)",
        0x110A to "Musique, source (A2DP)", 0x110B to "Musique, réception (A2DP)", 0x110D to "Musique (A2DP)",
        0x110C to "Télécommande, cible (AVRCP)", 0x110E to "Télécommande (AVRCP)", 0x110F to "Télécommande, contrôleur (AVRCP)",
        0x112E to "Répertoire, client (PBAP)", 0x112F to "Répertoire, serveur (PBAP)", 0x1130 to "Répertoire (PBAP)",
        0x1200 to "Identification (PnP)", 0x1203 to "Audio générique",
        0x1800 to "Accès générique (GAP)", 0x1801 to "Attributs génériques (GATT)"
    )
    private val CONTROL = UUID.fromString(Handshake.CONTROL_UUID)
    private val VOICE = UUID.fromString(Handshake.VOICE_UUID)
    private const val BASE_LSB = 0x800000805F9B34FBuL

    /** Numéro court (16 bits) si [u] dérive de l'UUID de base Bluetooth, sinon null. */
    fun shortId(u: UUID): Int? {
        val msb = u.mostSignificantBits
        if (u.leastSignificantBits != BASE_LSB.toLong() || (msb and 0xFFFFFFFFL) != 0x1000L) return null
        val id = msb ushr 32
        return if (id <= 0xFFFF) id.toInt() else null
    }

    /** Certaines versions d'Android rendent les UUID 128 bits à l'envers. */
    private fun reversed(u: UUID) =
        UUID(java.lang.Long.reverseBytes(u.leastSignificantBits), java.lang.Long.reverseBytes(u.mostSignificantBits))

    fun name(u: UUID): String {
        if (u == CONTROL || reversed(u) == CONTROL) return "AudioWear (contrôle)"
        if (u == VOICE || reversed(u) == VOICE) return "AudioWear Voice (voix)"
        val id = shortId(u) ?: return "inconnu"
        return SHORT[id] ?: "service 0x%04X".format(id)
    }

    /** Une ligne par UUID : « 111e  Mains-libres (HFP) » ou l'UUID complet s'il est propriétaire. */
    fun lines(uuids: Collection<UUID>): List<String> =
        uuids.distinct().map { u -> (shortId(u)?.let { "%04x".format(it) } ?: u.toString()) + "  " + name(u) }

    /** Conclusion à n'établir que sur une réponse fraîche du Bolt, pas sur le cache d'Android. */
    fun conclusion(uuids: Collection<UUID>): List<String> {
        val ids = uuids.mapNotNull { shortId(it) }.toSet()
        fun l(label: String, vararg id: Int) = "$label : " + if (id.any { it in ids }) "ANNONCÉ" else "non annoncé"
        return listOf(
            l("Mains-libres (HFP)", 0x111E), l("Casque (HSP)", 0x1108, 0x1131),
            l("Réception de musique (A2DP)", 0x110B), l("Répertoire (PBAP)", 0x112E, 0x112F, 0x1130)
        )
    }
}
