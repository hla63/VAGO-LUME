package bolt.app

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import bolt.core.tr

@Composable
internal fun SettingsScreen(opts: ConnectOptions, onOpts: (ConnectOptions) -> Unit, granted: Boolean, onGrant: () -> Unit,
                            found: Pair<List<Paired>, String>, onRefresh: () -> Unit, scroll: ScrollState,
                            missing: List<SetupStep> = emptyList(), onSetup: () -> Unit = {}) {
    val ctx = LocalContext.current
    val st by BoltEngine.state.collectAsState()
    val gem by Gemini.settings.collectAsState()
    val muted by Controls.muted.collectAsState()
    val leds by Controls.leds.collectAsState()
    val look by Appearance.mode.collectAsState()
    var auto by remember { mutableStateOf(AutoConnect.enabled(ctx)) }

    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Section(tr("Mise en route", "Setup")) {
            if (missing.isEmpty()) Text(tr("✓ L'indispensable est réglé", "✓ The essentials are set"))
            else {
                Text(stepsLeft(missing.size))
                missing.forEach { Hint("○ ${it.todo}") }
                Button(onClick = onSetup) { Text(tr("Continuer", "Continue")) }
            }
        }
        Group(tr("Indispensable", "Essential"))
        Section(tr("Connexion", "Connection")) {
            if (st.running) Hint(tr("Déconnecte le Bolt pour en choisir un autre.", "Disconnect the Bolt to choose another one."))
            else if (!granted) {
                Text(tr("Autorisation Bluetooth requise pour lister les appareils appairés.", "Bluetooth permission is required to list paired devices."))
                Button(onClick = onGrant) { Text(tr("Autoriser", "Allow")) }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(found.second, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = onRefresh) { Text(tr("Actualiser", "Refresh")) }
                }
                found.first.forEach { d ->
                    ChoiceRow(d.name, d.address, opts.selected == d.address) { onOpts(opts.copy(selected = d.address, manual = "")) }
                }
            }
            ToggleRow(tr("Se connecter dès que le Bolt s'allume", "Connect as soon as the Bolt powers on"), auto) { auto = it; AutoConnect.setEnabled(ctx, it) }
            if (auto) {
                Hint(tr("S'il ne se connecte pas tout seul : retire les restrictions de batterie de l'appli et, si ton téléphone a ce réglage, autorise son démarrage automatique.", "If it doesn't connect on its own: remove the app's battery restrictions and, if your phone has this setting, allow it to start automatically."))
                OutlinedButton(onClick = {
                    ctx.openSettings(appSettings(ctx))
                }) { Text(tr("Réglages Android de l'appli", "Android settings for the app")) }
            }
            StatusIconRow()
        }
        GeminiSection(gem, st.running)
        Group(tr("En option", "Optional"))
        if (gem.enabled && gem.hasKey) ActionsCard(gem.actions)
        CarCard()
        Group(tr("Confort", "Comfort"))
        Section(tr("Apparence", "Appearance")) { Dropdown(tr("Mode clair ou sombre", "Light or dark mode"), Appearance.choices, look) { Appearance.set(ctx, it) } }
        Section(tr("Micro, voyants et sons", "Microphone, lights and sounds")) {
            ToggleRow(tr("Micro coupé", "Microphone muted"), muted) { Controls.setMuted(it) }
            ToggleRow(tr("Voyants du Bolt", "Bolt lights"), leds) { Controls.setLeds(ctx, it) }
            ToggleRow(tr("Son quand le Bolt écoute", "Sound when the Bolt is listening"), gem.startSound) { Gemini.setSounds(ctx, it, gem.endSound) }
            ToggleRow(tr("Son quand le micro se coupe", "Sound when the microphone closes"), gem.endSound) { Gemini.setSounds(ctx, gem.startSound, it) }
        }
    }
}

/** Sépare ce qui est nécessaire de ce qui ne l'est pas. */
@Composable
private fun Group(title: String) = Text(title, Modifier.padding(start = 4.dp).semantics { heading() },
    style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

@Composable
internal fun ChoiceRow(title: String, detail: String?, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RadioButton(selected = selected, onClick = null)
        Column {
            Text(title)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun GeminiSection(gem: GeminiSettings, running: Boolean) {
    val ctx = LocalContext.current
    var keyText by remember { mutableStateOf("") }      // volontairement perdu à la rotation
    var modelText by rememberSaveable(gem.model) { mutableStateOf(gem.model) }
    Section("Gemini") {
        if (running) {
            Text(if (gem.enabled && gem.hasKey) tr("Activé · ${gem.model}", "On · ${gem.model}") else tr("Pas activé", "Not turned on"))
            Hint(tr("Déconnecte le Bolt pour changer ces réglages.", "Disconnect the Bolt to change these settings."))
            return@Section
        }
        ToggleRow(tr("Répondre avec Gemini", "Answer with Gemini"), gem.enabled) { Gemini.setEnabled(ctx, it) }
        if (gem.enabled && !gem.hasKey) {
            OutlinedTextField(value = keyText, onValueChange = { keyText = it }, label = { Text(tr("Clé d'API Google AI Studio", "Google AI Studio API key")) },
                singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            Button(enabled = keyText.isNotBlank(), onClick = { Gemini.saveKey(ctx, keyText); keyText = "" }) { Text(tr("Enregistrer la clé", "Save the key")) }
        }
        if (gem.enabled && gem.hasKey) {
            ToggleRow(tr("Recherche Google (peut être facturée)", "Google Search (may be billed)"), gem.search) { Gemini.setSearch(ctx, it) }
            OutlinedTextField(value = modelText, onValueChange = { modelText = it }, label = { Text(tr("Modèle", "Model")) },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { if (modelText.trim() != gem.model) Gemini.setModel(ctx, modelText); Gemini.test(ctx) }) { Text(tr("Vérifier", "Check")) }
                OutlinedButton(onClick = { Gemini.deleteKey(ctx) }) { Text(tr("Effacer la clé", "Delete the key")) }
            }
        }
        if (gem.test.isNotEmpty()) Hint(gem.test)
    }
}
