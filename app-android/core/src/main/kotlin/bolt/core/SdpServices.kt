package bolt.core

import java.util.UUID

/** Noms en clair des services Bluetooth classiques, et conclusion lisible sur ceux du Bolt. */
object SdpServices {
    private val SHORT get() = mapOf(
        0x1101 to tr("Port série (SPP)", "Serial port (SPP)"),
        0x1108 to tr("Casque (HSP)", "Headset (HSP)"), 0x1131 to tr("Casque (HSP, côté casque)", "Headset (HSP, headset side)"), 0x1112 to tr("Casque, passerelle (HSP AG)", "Headset, gateway (HSP AG)"),
        0x111E to tr("Mains-libres (HFP)", "Hands-free (HFP)"), 0x111F to tr("Mains-libres, passerelle (HFP AG)", "Hands-free, gateway (HFP AG)"),
        0x110A to tr("Musique, source (A2DP)", "Music, source (A2DP)"), 0x110B to tr("Musique, réception (A2DP)", "Music, sink (A2DP)"), 0x110D to tr("Musique (A2DP)", "Music (A2DP)"),
        0x110C to tr("Télécommande, cible (AVRCP)", "Remote control, target (AVRCP)"), 0x110E to tr("Télécommande (AVRCP)", "Remote control (AVRCP)"), 0x110F to tr("Télécommande, contrôleur (AVRCP)", "Remote control, controller (AVRCP)"),
        0x112E to tr("Répertoire, client (PBAP)", "Phone book, client (PBAP)"), 0x112F to tr("Répertoire, serveur (PBAP)", "Phone book, server (PBAP)"), 0x1130 to tr("Répertoire (PBAP)", "Phone book (PBAP)"),
        0x1200 to "Identification (PnP)", 0x1203 to tr("Audio générique", "Generic audio"),
        0x1800 to tr("Accès générique (GAP)", "Generic access (GAP)"), 0x1801 to tr("Attributs génériques (GATT)", "Generic attributes (GATT)")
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
        if (u == CONTROL || reversed(u) == CONTROL) return tr("AudioWear (contrôle)", "AudioWear (control)")
        if (u == VOICE || reversed(u) == VOICE) return tr("AudioWear Voice (voix)", "AudioWear Voice (voice)")
        val id = shortId(u) ?: return tr("inconnu", "unknown")
        return SHORT[id] ?: "service 0x%04X".format(id)
    }

    /** Une ligne par UUID : « 111e  Mains-libres (HFP) » ou l'UUID complet s'il est propriétaire. */
    fun lines(uuids: Collection<UUID>): List<String> =
        uuids.distinct().map { u -> (shortId(u)?.let { "%04x".format(it) } ?: u.toString()) + "  " + name(u) }

    /** Conclusion à n'établir que sur une réponse fraîche du Bolt, pas sur le cache d'Android. */
    fun conclusion(uuids: Collection<UUID>): List<String> {
        val ids = uuids.mapNotNull { shortId(it) }.toSet()
        fun l(label: String, vararg id: Int) = tr("$label : ", "$label: ") + if (id.any { it in ids }) tr("ANNONCÉ", "ADVERTISED") else tr("non annoncé", "not advertised")
        return listOf(
            l(tr("Mains-libres (HFP)", "Hands-free (HFP)"), 0x111E), l(tr("Casque (HSP)", "Headset (HSP)"), 0x1108, 0x1131),
            l(tr("Réception de musique (A2DP)", "Music reception (A2DP)"), 0x110B), l(tr("Répertoire (PBAP)", "Phone book (PBAP)"), 0x112E, 0x112F, 0x1130)
        )
    }
}
