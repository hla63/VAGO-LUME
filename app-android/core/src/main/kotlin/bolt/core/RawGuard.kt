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

    private val FORBIDDEN get() = mapOf(
        (0x08 to 0x01) to tr("écrit un texte dans l'appareil (nom probable)", "writes text to the device (probably its name)"),
        (0x08 to 0x05) to tr("action système (extinction ou appairage probable)", "system action (probably power-off or pairing)"),
        (0x08 to 0x0b) to tr("assistant du téléphone, à lancer avec son bouton d'essai", "phone assistant, to be started with its own test button"),
        (0x09 to 0x04) to tr("écrit un réglage permanent puis redémarre le Bolt", "writes a permanent setting, then restarts the Bolt"),
        (0x0b to 0x02) to tr("déclenche un événement interne quelconque", "triggers an arbitrary internal event"),
        (0x01 to 0x07) to tr("modifie les réglages d'écoute", "changes the listening settings"),
        (0x05 to 0x06) to tr("trace interne qui peut écrire au mauvais endroit de la mémoire du Bolt", "internal trace that may write to the wrong place in the Bolt's memory"),
        (0x05 to 0x07) to tr("trace interne qui peut écrire au mauvais endroit de la mémoire du Bolt", "internal trace that may write to the wrong place in the Bolt's memory")
    )

    /** Renvoie null si [bytes] peut être envoyé, sinon la raison du refus. */
    fun refusal(bytes: ByteArray): String? {
        if (bytes.isEmpty()) return tr("rien à envoyer", "nothing to send")
        var p = 0
        while (p < bytes.size) {
            if (bytes[p].toInt() and 0xFF == GROUP_FIRMWARE_UPDATE)
                return tr("message du groupe 2 (mise à jour du firmware) interdit, octet ${p + 1}", "group 2 message (firmware update) not allowed, byte ${p + 1}")
            if (bytes.size - p < 4) return tr("message incomplet : 4 octets d'en-tête attendus, octet ${p + 1}", "incomplete message: 4 header bytes expected, byte ${p + 1}")
            val g = bytes[p].toInt() and 0xFF; val c = bytes[p + 1].toInt() and 0xFF
            FORBIDDEN[g to c]?.let { return tr("message ($g,$c) interdit : $it", "message ($g,$c) not allowed: $it") }
            val n = ((bytes[p + 2].toInt() and 0xFF) shl 8) or (bytes[p + 3].toInt() and 0xFF)
            if (n > bytes.size - p - 4) return tr("message incomplet : $n octets annoncés, ${bytes.size - p - 4} présents", "incomplete message: $n bytes announced, ${bytes.size - p - 4} present")
            p += 4 + n
        }
        return null
    }
}
