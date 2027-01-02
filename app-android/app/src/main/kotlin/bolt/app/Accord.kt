package bolt.app

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import bolt.core.Consent
import bolt.core.PendingAction
import bolt.core.ToolResult
import bolt.core.tr

/**
 * Relit une action à voix haute, écoute la réponse, et ne l'exécute qu'après un accord.
 * Une seule action en attente. Son contenu n'est jamais écrit dans le journal.
 */
object Accord {
    /** [nothing] : dit quand l'action est abandonnée, par exemple « Rien n'est ajouté. » */
    class Item(val log: String, val parts: List<String>, val nothing: String, /** Mots qui valent « oui » en plus des mots habituels. */ val yes: Set<String> = emptySet(), val run: () -> Unit) { var asks = 0 }

    /** Sans un mot pendant ce délai, l'action est abandonnée et la musique reprend. */
    private const val SILENCE_MS = 12_000L
    private val main = Handler(Looper.getMainLooper())
    private val waiting = PendingAction<Item> { SystemClock.elapsedRealtime() }

    /** Une prise de parole commence. */
    fun onVoice() = waiting.voiceStarted()
    /** Un appui sur le Bolt abandonne l'action. */
    fun cancel() { waiting.current()?.let { if (waiting.drop(it)) BoltEngine.log(tr("${it.log} : abandonné", "${it.log}: canceled")) } }

    fun propose(i: Item): ToolResult {
        waiting.propose(i)
        return ToolResult.ok(tr("le téléphone va relire et demander l'accord. Dis seulement « D'accord ». Rien n'est fait pour l'instant.", "the phone will read it back and ask for approval. Only say “OK”. Nothing has been done yet.")) { readBack(i) }
    }

    /** Décision rapportée par Gemini. */
    fun decide(decision: String?): ToolResult {
        val i = waiting.current() ?: return ToolResult.error(tr("rien n'est en attente d'accord, rien n'a été fait", "nothing is waiting for approval, nothing was done"))
        if (decision == "cancel") { cancel(); return ToolResult.ok(tr("abandonné, rien n'est fait", "canceled, nothing is done")) }
        if (decision != "accept") return ToolResult.error(tr("décision inconnue", "unknown decision"))
        return when (waiting.step()) {
            PendingAction.Step.ASKED -> ToolResult.ok(tr("le téléphone vérifie l'accord, puis annonce lui-même le résultat. Dis seulement « D'accord ».", "the phone checks the approval, then announces the result itself. Only say “OK”.")) { conclude(i, Consent.of(Gemini.state.value.heard, i.yes)) }
            PendingAction.Step.INTERRUPTED -> ToolResult.ok(tr("la relecture a été coupée ; le téléphone la recommence. Dis seulement « D'accord ».", "the read-back was interrupted; the phone is starting it again. Only say “OK”.")) { readBack(i) }
            else -> ToolResult.error(tr("pas encore d'accord : attends que la personne réponde après la relecture", "not approved yet: wait for the person to answer after the read-back"))
        }
    }

    private fun readBack(i: Item) { if (waiting.reading(i)) { BoltEngine.log(tr("${i.log} : relecture, accord demandé", "${i.log}: read back, approval requested")); Speaker.say(i.parts.joinToString(" ")) { ask(i) } } }

    /** Ouvre le micro pour entendre l'accord, sans « OK Google » ni bouton. */
    private fun ask(i: Item) {
        if (!waiting.read(i)) return
        val n = ++i.asks
        if (!Controls.listen()) { waiting.drop(i); main.post { Speaker.say(tr("Le micro n'est pas disponible. ", "The microphone is not available. ") + i.nothing) }; return }
        main.postDelayed({
            val s = waiting.step()
            if (i.asks == n && (s == PendingAction.Step.READ || s == PendingAction.Step.ASKED && Gemini.state.value.heard.isBlank()) && waiting.drop(i)) {
                BoltEngine.log(tr("${i.log} : aucun accord entendu, abandonné", "${i.log}: no approval heard, canceled"))
                Gemini.silence()
                Speaker.say(tr("Je n'ai rien entendu. ", "I didn't hear anything. ") + i.nothing)
            }
        }, SILENCE_MS)
    }

    private fun conclude(i: Item, answer: Consent.Answer) {
        when (answer) {
            Consent.Answer.YES -> if (waiting.take(i) != null) main.post { i.run() }
            Consent.Answer.NO -> if (waiting.drop(i)) { BoltEngine.log(tr("${i.log} : accord non confirmé, abandonné", "${i.log}: not approved, canceled")); Speaker.say(i.nothing) }
            Consent.Answer.UNCLEAR -> {
                BoltEngine.log(tr("${i.log} : accord non reconnu", "${i.log}: approval not understood"))
                if (i.asks < 2 && waiting.reading(i)) Speaker.say(tr("Je n'ai pas compris. Dis oui pour accepter, ou non.", "I didn't understand. Say yes to accept, or no.")) { ask(i) }
                else if (waiting.drop(i)) Speaker.say(tr("Je n'ai pas compris. ", "I didn't understand. ") + i.nothing)
            }
        }
    }
}
