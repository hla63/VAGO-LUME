package bolt.core

import java.util.Locale

/**
 * Textes de l'appli : français si le téléphone (ou le réglage de langue de l'appli) est en français, anglais sinon.
 * La langue est relue à chaque appel : ne pas garder le résultat dans une constante ni s'en servir pour une comparaison.
 */
fun tr(fr: String, en: String): String = if (Locale.getDefault().language == "fr") fr else en

/** Pour les nombres, les dates et la voix : la variante du téléphone si sa langue est prise en charge, sinon l'anglais. */
fun appLocale(): Locale = Locale.getDefault().takeIf { it.language == "fr" || it.language == "en" } ?: Locale.US
