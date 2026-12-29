package bolt.core

/**
 * Garde-fou de la saisie hexadécimale. Tout ce qui est envoyé à la main doit être une suite de messages
 * complets, dont aucun n'appartient au groupe 2 (mise à jour du firmware du Bolt) ni à [FORBIDDEN]
 * (réglages persistants ou actions système d'après l'analyse du firmware).
 *
 * Un message tronqué est refusé aussi : ses octets manquants seraient pris dans l'envoi suivant, ce qui
 * permettrait de former un message du groupe 2 en deux fois et décalerait de toute façon le flux.
 */
object RawGuard {
    const val GROUP_FIRMWARE_UPDATE = 0x02

    private val FORBIDDEN = mapOf(
        (0x08 to 0x01) to "écrit un texte dans l'appareil (nom probable)",
        (0x08 to 0x05) to "action système (extinction ou appairage probable)",
        (0x08 to 0x0b) to "assistant du téléphone, à lancer avec son bouton d'essai",
        (0x09 to 0x04) to "écrit un réglage permanent puis redémarre le Bolt",
        (0x0b to 0x02) to "déclenche un événement interne quelconque",
        (0x01 to 0x07) to "modifie les réglages d'écoute",
        (0x05 to 0x06) to "trace interne qui peut écrire au mauvais endroit de la mémoire du Bolt",
        (0x05 to 0x07) to "trace interne qui peut écrire au mauvais endroit de la mémoire du Bolt"
    )

    /** Renvoie null si [bytes] peut être envoyé, sinon la raison du refus. */
    fun refusal(bytes: ByteArray): String? {
        if (bytes.isEmpty()) return "rien à envoyer"
        var p = 0
        while (p < bytes.size) {
            if (bytes[p].toInt() and 0xFF == GROUP_FIRMWARE_UPDATE)
                return "message du groupe 2 (mise à jour du firmware) interdit, octet ${p + 1}"
            if (bytes.size - p < 4) return "message incomplet : 4 octets d'en-tête attendus, octet ${p + 1}"
            val g = bytes[p].toInt() and 0xFF; val c = bytes[p + 1].toInt() and 0xFF
            FORBIDDEN[g to c]?.let { return "message ($g,$c) interdit : $it" }
            val n = ((bytes[p + 2].toInt() and 0xFF) shl 8) or (bytes[p + 3].toInt() and 0xFF)
            if (n > bytes.size - p - 4) return "message incomplet : $n octets annoncés, ${bytes.size - p - 4} présents"
            p += 4 + n
        }
        return null
    }
}
