package bolt.core

/**
 * Résultat d'une fonction demandée par Gemini : [response] repart chez Gemini, [after] s'exécute quand il a fini de parler.
 * Cette version de l'appli ne propose aucune fonction ; le pont ([GeminiBridge]) sait en gérer si on lui en donne.
 */
class ToolResult(val response: Map<String, Any?>, val after: (() -> Unit)? = null,
    /** Renseignement à chercher : exécuté sur un autre fil, il remplace [response]. Doit finir en moins de 10 s. */ val lookup: (() -> Map<String, Any?>)? = null) {
    companion object {
        fun error(why: String) = ToolResult(mapOf(tr("erreur", "error") to why))
        /** Gemini attend le résultat pour répondre ; la même fonction peut resservir pendant la question. */
        fun info(lookup: () -> Map<String, Any?>) = ToolResult(emptyMap(), null, lookup)
        fun ok(what: String, after: (() -> Unit)? = null) = ToolResult(mapOf("resultat" to what), after)
    }
}
