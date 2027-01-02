package bolt.core

/** Vérifie sur le téléphone ce qui a été dit : l'avis de Gemini ne suffit pas. Le français et l'anglais sont toujours compris. */
object Consent {
    enum class Answer { YES, NO, UNCLEAR }

    private val NO = setOf("non", "pas", "annule", "annuler", "annulez", "arrete", "arreter", "stop", "attends", "attend", "jamais", "laisse", "no",
        "mais", "plutot", "change", "changer", "ajoute", "ajouter", "corrige", "corriger", "remplace", "modifie", "modifier",
        "not", "nope", "cancel", "wait", "never", "but", "rather", "instead", "leave", "add", "replace", "edit", "fix")
    private val YES = listOf("oui", "ouais", "ouai", "ok", "okay", "envoie", "envoies", "envoi", "envoyer", "envoyez", "envoye", "vas y", "d accord",
        "c est bon", "parfait", "confirme", "je confirme", "valide",
        "yes", "yeah", "yep", "sure", "go ahead", "do it", "confirm", "that s right", "sounds good")

    /** [also] : mots qui valent accord pour cette action, comme « ajoute » pour un rendez-vous. */
    fun of(heard: String, also: Set<String> = emptySet()): Answer {
        val t = " " + ContactMatch.normalize(heard).replace(Regex("\\b(ok|okay|hey|dis) google\\b"), " ").replace(Regex("\\b(pas de (probleme|souci)s?|no (problem|worries))\\b"), " ").replace(Regex("\\b(do not|don t|dont)\\b"), "not")
            .replace(Regex(" +"), " ").trim() + " "
        return when {
            t.trim().split(' ').any { it in NO && it !in also } -> Answer.NO
            (YES + also).any { " $it " in t } -> Answer.YES
            else -> Answer.UNCLEAR
        }
    }
}

/**
 * Action en attente d'accord : un rendez-vous à ajouter, par exemple. Une seule à la fois. L'accord ne compte que s'il est donné dans une prise de parole
 * commencée après une relecture entendue jusqu'au bout ; il ne sert qu'une fois et se périme.
 */
class PendingAction<T>(private val lifeMs: Long = 120_000, private val clock: () -> Long) {
    enum class Step { NONE, NEW, READING, READ, ASKED, INTERRUPTED }

    private var value: T? = null
    private var step = Step.NONE
    private var since = 0L

    @Synchronized fun step(): Step { if (step != Step.NONE && clock() - since > lifeMs) clear(); return step }
    @Synchronized fun propose(v: T) { value = v; step = Step.NEW; since = clock() }
    /** Les étapes d'un brouillon remplacé entre-temps sont sans effet. */
    @Synchronized fun reading(v: T): Boolean { if (step() == Step.NONE || value !== v) return false; step = Step.READING; return true }
    @Synchronized fun read(v: T): Boolean { if (step() != Step.READING || value !== v) return false; step = Step.READ; since = clock(); return true }
    @Synchronized fun voiceStarted() { when (step()) {
        Step.READ -> step = Step.ASKED
        Step.NEW, Step.READING -> step = Step.INTERRUPTED
        else -> {}
    } }
    @Synchronized fun current(): T? { step(); return value }
    /** Retire l'action pour l'exécuter ; null si l'accord n'est pas valable. */
    @Synchronized fun take(v: T): T? { if (step() != Step.ASKED || value !== v) return null; clear(); return v }
    @Synchronized fun drop(v: T): Boolean { if (step() == Step.NONE || value !== v) return false; clear(); return true }
    @Synchronized fun clear() { value = null; step = Step.NONE }
}
