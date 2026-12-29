package bolt.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import bolt.core.BoltEvents
import bolt.core.Hex
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Onglet Développement : le journal d'un côté, le diagnostic et les enregistrements de l'autre. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DevScreen(opts: ConnectOptions, onOpts: (ConnectOptions) -> Unit, granted: Boolean, log: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val st by BoltEngine.state.collectAsState()
    var page by rememberSaveable { mutableIntStateOf(0) }
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
            listOf("Journal", "Diagnostic").forEachIndexed { i, t -> SegmentedButton(page == i, { page = i }, SegmentedButtonDefaults.itemShape(i, 2), icon = {}) { Text(t) } }
        }
        if (page == 0) log() else Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            Section("Test guidé") {
                Hint("Vérifie micro, son, voyants, bouton et autorisations, puis prépare un bilan à envoyer. Environ 5 minutes, voiture à l'arrêt.")
                Button(onClick = { GuidedTest.start(ctx, opts) }) { Text("Lancer le test") }
            }
            StoredFiles(st.streaming)
            Advanced(opts, onOpts, st, granted)
        }
    }
}

/** Sons et journaux gardés dans le téléphone, effacés d'eux-mêmes après le délai choisi ([Recordings]). */
@Composable
private fun StoredFiles(streaming: Boolean) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var stored by remember { mutableStateOf(0 to 0L) }
    var ask by remember { mutableStateOf(false) }
    val days by Recordings.days.collectAsState()
    LaunchedEffect(streaming, days) { stored = withContext(Dispatchers.IO) { Recordings.purge(ctx); BoltEngine.stored(ctx) } }
    Section("Enregistrements") {
        Text(if (stored.first == 0) "Aucun fichier" else "${stored.first} fichier${if (stored.first > 1) "s" else ""}, %.1f Mo".format(Locale.FRANCE, stored.second / 1e6))
        Dropdown("Supprimer automatiquement", Recordings.CHOICES, days) { Recordings.setDays(ctx, it) }
        Hint("Concerne tes questions enregistrées, les journaux et les bilans partagés. Les fichiers trop vieux sont effacés à l'ouverture de l'appli et à chaque connexion du Bolt.")
        OutlinedButton(enabled = !streaming && stored.first > 0, onClick = { ask = true }) { Text("Tout supprimer maintenant") }
    }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text("Supprimer les enregistrements ?") },
        text = { Text("Les sons et les journaux gardés par l'appli seront effacés du téléphone. Ce que tu as déjà partagé n'est pas touché.") },
        confirmButton = { TextButton(onClick = {
            ask = false
            scope.launch { stored = withContext(Dispatchers.IO) { BoltEngine.deleteStored(ctx); BoltEngine.stored(ctx) } }
        }) { Text("Supprimer") } },
        dismissButton = { TextButton(onClick = { ask = false }) { Text("Annuler") } }
    )
}

/** Outils de diagnostic. Les résultats s'affichent dans le journal. */
@Composable
private fun Advanced(opts: ConnectOptions, onOpts: (ConnectOptions) -> Unit, st: UiState, granted: Boolean) {
    val ctx = LocalContext.current
    val probing by SdpProbe.busy.collectAsState()
    var experimental by rememberSaveable { mutableStateOf(false) }
    var hex by rememberSaveable { mutableStateOf("") }
    var hexOnVoice by rememberSaveable { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Boolean?>(null) }
    confirm?.let { on ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (on) "Activer musique et mains-libres ?" else "Désactiver musique et mains-libres ?") },
            text = {
                Text("Ce réglage est écrit dans le Bolt et reste après débranchement. Le Bolt redémarre ensuite. " +
                    "Fais-le voiture à l'arrêt, sans débrancher le Bolt.")
            },
            confirmButton = { TextButton(onClick = { confirm = null; BoltEngine.writeAudioProfiles(on) }) { Text(if (on) "Activer" else "Désactiver") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Annuler") } }
        )
    }
    Section("Outils avancés") {
        Hint("Les résultats s'affichent dans le journal.")
        if (!st.running) {
            OutlinedTextField(
                value = opts.manual, onValueChange = { onOpts(opts.copy(manual = it.trim().uppercase(), selected = null)) },
                label = { Text("Adresse Bluetooth (AA:BB:CC:DD:EE:FF)") }, singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            ToggleRow("Envoyer la poignée de main (sinon : observation seule)", opts.handshake) { onOpts(opts.copy(handshake = it)) }
            ToggleRow("Ouvrir le canal voix", opts.voice) { onOpts(opts.copy(voice = it)) }
            ToggleRow("Reconnexion automatique", opts.reconnect) { onOpts(opts.copy(reconnect = it)) }
            ToggleRow("Enregistrer le son (WAV + SBC)", opts.record) { onOpts(opts.copy(record = it)) }
        }
        OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = granted && !probing && !st.running && opts.address != null,
            onClick = { opts.address?.let { SdpProbe.run(ctx, it) } }) { Text(if (probing) "Lecture en cours…" else "Lire les services du Bolt") }
        OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = st.controlUp && st.voiceUp,
            onClick = { BoltEngine.sendRaw(false, BoltEvents.READ_AUDIO_PROFILES) }) { Text("Lire les profils audio") }
        if (st.handsFree != null) {
            val allOn = st.a2dp == true && st.handsFree == true
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Musique ${if (st.a2dp == true) "✓" else "✗"} · appels ${if (st.handsFree == true) "✓" else "✗"}", Modifier.weight(1f))
                OutlinedButton(enabled = st.controlUp, onClick = { confirm = !allOn }) { Text(if (allOn) "Désactiver" else "Activer") }
            }
        }
        HorizontalDivider()
        OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = st.answered && !st.streaming,
            onClick = { BoltEngine.phoneAssistant() }) { Text("Essai : assistant du téléphone") }
        Hint("Demande au Bolt d'ouvrir l'assistant du téléphone par le mains-libres ; appuyer encore annule. " +
            "D'après l'analyse du firmware, il ne devrait rien se passer. Rien n'est modifié dans le Bolt.")
        HorizontalDivider()
        ToggleRow("EXPÉRIMENTAL : envoyer des octets hexadécimaux", experimental) { experimental = it }
        if (experimental) {
            Hint("Messages complets seulement ; mise à jour du firmware et réglages permanents bloqués. Un message inconnu peut perturber le Bolt.")
            OutlinedTextField(value = hex, onValueChange = { hex = it }, label = { Text("hex, ex. 09 03 00 00") }, modifier = Modifier.fillMaxWidth())
            ToggleRow("Sur le canal voix (sinon contrôle)", hexOnVoice) { hexOnVoice = it }
            Button(enabled = st.running, onClick = {
                try { BoltEngine.sendRaw(hexOnVoice, Hex.decode(hex)) }
                catch (e: IllegalArgumentException) { BoltEngine.log("ERR hex : ${e.message}") }
            }) { Text("Envoyer") }
        }
    }
}
