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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect

@Composable
internal fun SettingsScreen(opts: ConnectOptions, onOpts: (ConnectOptions) -> Unit, granted: Boolean, onGrant: () -> Unit,
                            found: Pair<List<Paired>, String>, onRefresh: () -> Unit, scroll: ScrollState) {
    val ctx = LocalContext.current
    val st by BoltEngine.state.collectAsState()
    val gem by Gemini.settings.collectAsState()
    val muted by Controls.muted.collectAsState()
    val leds by Controls.leds.collectAsState()
    var auto by remember { mutableStateOf(AutoConnect.enabled(ctx)) }

    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Section("Connexion") {
            if (st.running) Hint("Déconnecte le Bolt pour en choisir un autre.")
            else if (!granted) {
                Text("Autorisation Bluetooth requise pour lister les appareils appairés.")
                Button(onClick = onGrant) { Text("Autoriser") }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(found.second, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = onRefresh) { Text("Actualiser") }
                }
                found.first.forEach { d ->
                    ChoiceRow(d.name, d.address, opts.selected == d.address) { onOpts(opts.copy(selected = d.address, manual = "")) }
                }
            }
            ToggleRow("Se connecter dès que le Bolt s'allume", auto) { auto = it; AutoConnect.setEnabled(ctx, it) }
            if (auto) {
                Hint("S'il ne se connecte pas tout seul : retire les restrictions de batterie de l'appli et, si ton téléphone a ce réglage, autorise son démarrage automatique.")
                OutlinedButton(onClick = {
                    ctx.openSettings(appSettings(ctx))
                }) { Text("Réglages Android de l'appli") }
            }
            StatusIconRow()
        }
        GeminiSection(gem, st.running)
        Section("Micro, voyants et sons") {
            ToggleRow("Micro coupé", muted) { Controls.setMuted(it) }
            ToggleRow("Voyants du Bolt", leds) { Controls.setLeds(ctx, it) }
            ToggleRow("Son quand le Bolt écoute", gem.startSound) { Gemini.setSounds(ctx, it, gem.endSound) }
            ToggleRow("Son quand le micro se coupe", gem.endSound) { Gemini.setSounds(ctx, gem.startSound, it) }
        }
    }
}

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
            Text(if (gem.enabled && gem.hasKey) "Activé · ${gem.model}" else "Pas activé")
            Hint("Déconnecte le Bolt pour changer ces réglages.")
            return@Section
        }
        ToggleRow("Répondre avec Gemini", gem.enabled) { Gemini.setEnabled(ctx, it) }
        if (gem.enabled && !gem.hasKey) {
            OutlinedTextField(value = keyText, onValueChange = { keyText = it }, label = { Text("Clé d'API Google AI Studio") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            Button(enabled = keyText.isNotBlank(), onClick = { Gemini.saveKey(ctx, keyText); keyText = "" }) { Text("Enregistrer la clé") }
        }
        if (gem.enabled && gem.hasKey) {
            ToggleRow("Recherche Google (peut être facturée)", gem.search) { Gemini.setSearch(ctx, it) }
            OutlinedTextField(value = modelText, onValueChange = { modelText = it }, label = { Text("Modèle") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { if (modelText.trim() != gem.model) Gemini.setModel(ctx, modelText); Gemini.test(ctx) }) { Text("Vérifier") }
                OutlinedButton(onClick = { Gemini.deleteKey(ctx) }) { Text("Effacer la clé") }
            }
        }
        if (gem.test.isNotEmpty()) Hint(gem.test)
    }
}
