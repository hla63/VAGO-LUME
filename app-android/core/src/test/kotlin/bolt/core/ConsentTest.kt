package bolt.core

import org.junit.Assert.*
import org.junit.Test

class ConsentTest {
    @Test fun consent() {
        for (s in listOf("Oui.", " Ouais, vas-y !", "OK Google, envoie", "C'est bon", "d'accord", "Oui, pas de problème", "ok")) assertEquals(s, Consent.Answer.YES, Consent.of(s))
        for (s in listOf("Non", "N'envoie pas", "oui mais ajoute merci", "Annule", "attends", "OK Google, non")) assertEquals(s, Consent.Answer.NO, Consent.of(s))
        for (s in listOf("", "OK Google", "hum", "quelle heure est-il", "Ouille")) assertEquals(s, Consent.Answer.UNCLEAR, Consent.of(s))
    }

    @Test fun draftNeedsFullReadingThenNewVoice() {
        var now = 0L; val d = PendingAction<String>(1000) { now }; val a = String(charArrayOf('a')); val b = String(charArrayOf('a'))
        d.propose(a); assertNull("même question", d.take(a)); d.reading(a); assertNull(d.take(a)); assertTrue(d.read(a)); assertNull("pas encore de parole", d.take(a))
        d.voiceStarted(); assertSame(a, d.take(a)); assertNull("une seule fois", d.take(a))
        // relecture coupée par la voix
        d.propose(a); d.reading(a); d.voiceStarted(); assertEquals(PendingAction.Step.INTERRUPTED, d.step()); assertFalse(d.read(a)); assertNull(d.take(a))
        // brouillon remplacé : l'ancien ne peut plus rien
        d.propose(b); assertFalse(d.reading(a)); assertFalse(d.drop(a)); d.reading(b); d.read(b); d.voiceStarted(); assertNull(d.take(a))
        now = 1001; assertNull("périmé", d.take(b)); assertNull(d.current())
    }

    @Test fun english() {
        for (s in listOf("Yes.", "Yeah, go ahead", "Yes, no problem", "OK Google, sure", "okay")) assertEquals(s, Consent.Answer.YES, Consent.of(s))
        for (s in listOf("No", "Don't", "do not add it", "yes but change the time", "Cancel", "not sure", "wait")) assertEquals(s, Consent.Answer.NO, Consent.of(s, setOf("add")))
        assertEquals(Consent.Answer.YES, Consent.of("Add it", setOf("add"))); assertEquals(Consent.Answer.UNCLEAR, Consent.of("what time is it"))
    }
}
