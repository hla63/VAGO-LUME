package bolt.core

/**
 * Voyants : message (8,12), champ 1 = 2, champ 2 = [action, animation, couleur], lu dans le firmware.
 * Actions : 0 = afficher, 7 = éteindre, 8 = jouer une fois. Les états reprennent la page 7 du manuel.
 * Aucun réglage n'est modifié ; le Bolt garde la priorité pour ses propres états (appel en vert, appairage en bleu).
 */
enum class Led(private val body: ByteArray, /** Animation à relancer, en ms ; 0 = tient toute seule. */ val repeatMs: Long = 0) {
    OFF(byteArrayOf(7)),
    /** Impulsions blanches. */
    LISTENING(byteArrayOf(0, 4, 0), 1400),
    /** Blanc tamisé qui tourne. */
    THINKING(byteArrayOf(0, 5, 1)),
    /** Impulsions blanches lentes. */
    SPEAKING(byteArrayOf(0, 2, 0), 2000),
    /** Clignotement blanc : pas de réponse. */
    ERROR(byteArrayOf(0, 3, 0)),
    /** Orange tamisé fixe. */
    MUTED(byteArrayOf(0, 1, 4));

    val message: ByteArray get() = byteArrayOf(8, 12, 0, (4 + body.size).toByte(), 8, 2, 0x12, body.size.toByte()) + body
}

/** Ce que fait l'appli au moment d'un geste. */
data class Activity(val muted: Boolean = false, val listening: Boolean = false, val assistantBusy: Boolean = false)

enum class Action { NONE, TALK, STOP, MUTE, UNMUTE }

/**
 * Gestes de la page 6 du manuel. Pendant un appel, le Bolt décroche, raccroche ou refuse lui-même et ne transmet rien,
 * sauf le double appui (lu dans le firmware) : l'appli l'ignore alors, sinon « OK Google » resterait coupé après l'appel.
 */
object Gestures {
    /** Le double appui qui raccroche peut arriver juste après la fin de l'appel. */
    const val AFTER_CALL_MS = 2000L

    /** [callEndedAt] : fin du dernier appel, sur la même horloge que [now] ; null = aucun. */
    fun duringCall(inCall: Boolean, callEndedAt: Long?, now: Long) = inCall || (callEndedAt != null && now - callEndedAt < AFTER_CALL_MS)

    fun action(k: BoltEvents.Kind, a: Activity, inCall: Boolean = false): Action = when (k) {
        BoltEvents.Kind.LONG -> if (a.muted || a.listening) Action.NONE else Action.TALK
        BoltEvents.Kind.SHORT -> if (a.listening || a.assistantBusy) Action.STOP else Action.NONE
        BoltEvents.Kind.DOUBLE -> if (inCall) Action.NONE else if (a.muted) Action.UNMUTE else Action.MUTE
        else -> Action.NONE
    }

    fun led(a: Activity, thinking: Boolean, error: Boolean): Led = when {
        a.muted -> Led.MUTED
        a.listening -> Led.LISTENING
        thinking -> Led.THINKING
        a.assistantBusy -> Led.SPEAKING
        error -> Led.ERROR
        else -> Led.OFF
    }
}
