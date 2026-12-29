package bolt.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Onglet Aide : les gestes du bouton et des exemples de phrases. Aucun réglage ici. */
@Composable
internal fun HelpScreen() {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Section("Bouton du Bolt") {
            Line("Maintenir 0,5 s", "Parler à Gemini")
            Line("Un appui", "Le faire taire")
            Line("Deux appuis", "Couper ou rétablir le micro")
            Line("En appel", "Un appui décroche ou raccroche, maintenir 0,5 s refuse")
            Line("12 s, à éviter", "Réinitialise le Bolt et efface la sortie jack")
        }
        Section("Ce que tu peux dire") {
            Hint("Commence par « OK Google », ou maintiens le bouton 0,5 s.")
            Line("Heure et date", "« Quelle heure est-il ? »")
            Line("Question", "« Quelle est la hauteur de la tour Eiffel ? »")
            Line("Calcul", "« Combien font 12 fois 8 ? »")
            Line("Traduction", "« Comment dit-on bonjour en portugais ? »")
            Hint("Après une réponse, tu peux poser une question de suite pendant 90 secondes.")
        }
        Section("En cas de problème") {
            Hint("Le test guidé vérifie chaque fonction et prépare un bilan à envoyer. Il est dans Développement > Diagnostic.")
        }
    }
}

@Composable
private fun Line(what: String, does: String) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(what, Modifier.weight(0.4f), style = MaterialTheme.typography.titleSmall)
    Text(does, Modifier.weight(0.6f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
