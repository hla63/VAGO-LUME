package bolt.app

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import bolt.core.tr

/** Onglet Aide : les gestes du bouton et des exemples de phrases. Aucun réglage ici. */
@Composable
internal fun HelpScreen(onSetup: () -> Unit = {}) {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Section(tr("Mise en route", "Setup")) {
            Hint(tr("Autorisations, choix du Bolt, clé Gemini et fonctions en option, une étape à la fois.", "Permissions, choosing the Bolt, Gemini key and optional features, one step at a time."))
            OutlinedButton(onSetup) { Text(tr("Revoir la mise en route", "Go through setup again")) }
        }
        Section(tr("Bouton du Bolt", "Bolt button")) {
            Line(tr("Maintenir 0,5 s", "Hold 0.5 s"), tr("Parler à Gemini", "Talk to Gemini"))
            Line(tr("Un appui", "One press"), tr("Le faire taire", "Silence it"))
            Line(tr("Deux appuis", "Two presses"), tr("Couper ou rétablir le micro", "Mute or unmute the microphone"))
            Line(tr("En appel", "During a call"), tr("Un appui décroche ou raccroche, maintenir 0,5 s refuse", "One press answers or hangs up, holding for 0.5 s declines"))
            Line(tr("12 s, à éviter", "12 s, avoid"), tr("Réinitialise le Bolt et efface la sortie jack", "Resets the Bolt and turns off the jack output"))
        }
        Section(tr("Ce que tu peux dire", "What you can say")) {
            Hint(tr("Commence par « OK Google », ou maintiens le bouton 0,5 s.", "Start with “OK Google”, or hold the button for 0.5 s."))
            Line(tr("Trajet", "Directions"), tr("« Emmène-moi à la maison »", "“Take me home”"))
            Line(tr("Musique", "Music"), tr("« Mets la musique », « Suivant », « Plus fort »", "“Play music”, “Next”, “Louder”"))
            Line(tr("Appel", "Call"), tr("« Appelle Marie »", "“Call Mary”"))
            Line(tr("Agenda", "Calendar"), tr("« Qu'ai-je demain ? », « Ajoute dentiste mardi à 14 h 30 »", "“What do I have tomorrow?”, “Add dentist on Tuesday at 2:30 PM”"))
            Line(tr("Position", "Location"), tr("« Où suis-je ? »", "“Where am I?”"))
            Line(tr("Heure et date", "Time and date"), tr("« Quelle heure est-il ? »", "“What time is it?”"))
            Line("Question", tr("« Quelle est la hauteur de la tour Eiffel ? »", "“How tall is the Eiffel Tower?”"))
            Line(tr("Calcul", "Calculation"), tr("« Combien font 12 fois 8 ? »", "“What is 12 times 8?”"))
            Line(tr("Traduction", "Translation"), tr("« Comment dit-on bonjour en portugais ? »", "“How do you say hello in Portuguese?”"))
            Hint(tr("Après une réponse, tu peux poser une question de suite pendant 90 secondes.", "After an answer, you can ask a follow-up question for 90 seconds."))
        }
        Section(tr("En cas de problème", "If something goes wrong")) {
            Hint(tr("Le test guidé vérifie chaque fonction et prépare un bilan à envoyer. Il est dans Développement > Diagnostic.", "The guided test checks each feature and prepares a report to send. It is in Developer > Diagnostics."))
        }
        Section(tr("À propos", "About")) {
            Hint("Roav Bolt Next ${BuildConfig.VERSION_NAME}. " + tr("Logiciel libre sous licence GNU GPL v3, fourni sans aucune garantie.", "Free software under the GNU GPL v3 license, provided without any warranty."))
            OutlinedButton({ ctx.openSettings(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/hla63/roav-bolt-next"))) }) { Text(tr("Code source et licence", "Source code and license")) }
        }
    }
}

@Composable
private fun Line(what: String, does: String) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(what, Modifier.weight(0.4f), style = MaterialTheme.typography.titleSmall)
    Text(does, Modifier.weight(0.6f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
