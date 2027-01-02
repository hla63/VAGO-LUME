package bolt.core

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class LangTest {
    private val before = Locale.getDefault()
    @After fun restore() = Locale.setDefault(before)

    /** Descriptions des fonctions, à tous les niveaux. */
    private fun texts(x: Any?): List<String> = (x as? Map<*, *>)?.flatMap { (k, v) -> if (k == "description" && v is String) listOf(v) else texts(v) } ?: emptyList()

    private fun texts() = TestStep.entries.map { it.title } + Verdict.entries.map { it.label } + BoltEvents.Kind.entries.map { it.label } +
        GeminiMessages.instruction(true) + GeminiMessages.instruction(false) + PhoneTools.declarations.flatMap { texts(it) } + listOf(401, 429, 404, 0, 1011).map { GeminiMessages.explain(it, "") } +
        RawGuard.refusal(byteArrayOf(2, 0, 0, 0))!! + RawGuard.refusal(byteArrayOf(9, 4, 0, 0))!! +
        SdpServices.conclusion(emptyList()) + GeminiState().status + TestReport.summary(emptyMap())

    @Test fun frenchOnlyOnFrenchPhones() {
        Locale.setDefault(Locale.CANADA_FRENCH); assertEquals("Prêt", GeminiState().status)
        for (l in listOf(Locale.UK, Locale.GERMANY, Locale("es"))) { Locale.setDefault(l); assertEquals("Ready", GeminiState().status) }
        assertEquals(Locale.US, appLocale())
    }

    @Test fun everyTextIsTranslated() {
        Locale.setDefault(Locale.FRANCE); val fr = texts()
        Locale.setDefault(Locale.US); val en = texts()
        fr.zip(en).forEach { (f, e) -> assertNotEquals(f, e) }
        en.forEach { assertFalse(it, it.any { c -> c in "àâçéèêëîïôùûœÀÉÈ«»" }) }
    }

    /** Le refus de la clé ne doit pas relancer la connexion, quelle que soit la langue. */
    @Test fun badKeyDoesNotDependOnLanguage() {
        for (l in listOf(Locale.FRANCE, Locale.US)) { Locale.setDefault(l)
            assertTrue(GeminiMessages.badKey(1008, "API key not valid")); assertFalse(GeminiMessages.badKey(1007, "Invalid JSON payload")) }
    }
}
