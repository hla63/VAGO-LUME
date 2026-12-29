package bolt.core

/**
 * Repère les redémarrages du Bolt grâce au temps écoulé qu'il joint à certains messages ([BoltEvents.uptimeMs]).
 * Le Bolt ne prévient pas lui-même : le redémarrage n'est vu qu'au premier message daté qui le suit.
 */
class BoltUptime {
    private var lastUptime = -1L
    private var lastSeen = 0L

    /**
     * [uptime] reçu à l'instant [now] (horloge du téléphone qui ne recule jamais, en ms).
     * Vrai si le Bolt a redémarré depuis le message daté précédent.
     */
    @Synchronized fun restarted(uptime: Long, now: Long): Boolean {
        val expected = lastUptime + (now - lastSeen)
        // Sans redémarrage, le compteur avance comme l'horloge du téléphone, au retard de transmission près
        val restarted = lastUptime >= 0 && uptime < expected - MARGIN_MS
        lastUptime = uptime
        lastSeen = now
        return restarted
    }

    private companion object { const val MARGIN_MS = 5000L }
}
