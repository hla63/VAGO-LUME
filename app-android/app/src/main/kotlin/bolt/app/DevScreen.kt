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
import bolt.core.appLocale
import bolt.core.tr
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
            listOf(tr("Journal", "Log"), tr("Diagnostic", "Diagnostics")).forEachIndexed { i, t -> SegmentedButton(page == i, { page = i }, SegmentedButtonDefaults.itemShape(i, 2), icon = {}) { Text(t) } }
        }
        if (page == 0) log() else Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            Section(tr("Test guidé", "Guided test")) {
                Hint(tr("Vérifie micro, son, voyants, bouton et autorisations, puis prépare un bilan à envoyer. Environ 5 minutes, voiture à l'arrêt.", "Checks the microphone, sound, lights, button and permissions, then prepares a report to send. About 5 minutes, with the car parked."))
                Button(onClick = { GuidedTest.start(ctx, opts) }) { Text(tr("Lancer le test", "Start the test")) }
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
    val keep by Recordings.keepSound.collectAsState()
    LaunchedEffect(streaming, days) { stored = withContext(Dispatchers.IO) { Recordings.purge(ctx); BoltEngine.stored(ctx) } }
    Section(tr("Enregistrements", "Recordings")) {
        ToggleRow(tr("Enregistrer le son de mes questions", "Record the sound of my questions"), keep) { Recordings.setKeepSound(ctx, it) }
        Hint(tr("Utile seulement pour chercher un problème de son. Les fichiers restent dans le téléphone. Gemini reçoit tes questions dans tous les cas.",
            "Only useful for tracking down a sound problem. The files stay on the phone. Gemini receives your questions either way."))
        Text(if (stored.first == 0) tr("Aucun fichier", "No files") else tr("${stored.first} fichier${if (stored.first > 1) "s" else ""}, %.1f Mo", "${stored.first} file${if (stored.first > 1) "s" else ""}, %.1f MB").format(appLocale(), stored.second / 1e6))
        Dropdown(tr("Supprimer automatiquement", "Delete automatically"), Recordings.CHOICES, days) { Recordings.setDays(ctx, it) }
        Hint(tr("Concerne tes questions enregistrées, les journaux et les bilans partagés. Les fichiers trop vieux sont effacés à l'ouverture de l'appli et à chaque connexion du Bolt.", "Applies to your recorded questions, the logs and the shared reports. Files that are too old are deleted when the app opens and each time the Bolt connects."))
        OutlinedButton(enabled = !streaming && stored.first > 0, onClick = { ask = true }) { Text(tr("Tout supprimer maintenant", "Delete everything now")) }
    }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text(tr("Supprimer les enregistrements ?", "Delete the recordings?")) },
        text = { Text(tr("Les sons et les journaux gardés par l'appli seront effacés du téléphone. Ce que tu as déjà partagé n'est pas touché.", "The sounds and logs kept by the app will be deleted from the phone. Anything you have already shared is not affected.")) },
        confirmButton = { TextButton(onClick = {
            ask = false
            scope.launch { stored = withContext(Dispatchers.IO) { BoltEngine.deleteStored(ctx); BoltEngine.stored(ctx) } }
        }) { Text(tr("Supprimer", "Delete")) } },
        dismissButton = { TextButton(onClick = { ask = false }) { Text(tr("Annuler", "Cancel")) } }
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
            title = { Text(if (on) tr("Activer musique et mains-libres ?", "Turn on music and hands-free?") else tr("Désactiver musique et mains-libres ?", "Turn off music and hands-free?")) },
            text = {
                Text(tr("Ce réglage est écrit dans le Bolt et reste après débranchement. Le Bolt redémarre ensuite. ", "This setting is written to the Bolt and stays after it is unplugged. The Bolt then restarts. ") +
                    tr("Fais-le voiture à l'arrêt, sans débrancher le Bolt.", "Do it with the car parked, without unplugging the Bolt."))
            },
            confirmButton = { TextButton(onClick = { confirm = null; BoltEngine.writeAudioProfiles(on) }) { Text(if (on) tr("Activer", "Turn on") else tr("Désactiver", "Turn off")) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(tr("Annuler", "Cancel")) } }
        )
    }
    Section(tr("Outils avancés", "Advanced tools")) {
        Hint(tr("Les résultats s'affichent dans le journal.", "Results appear in the log."))
        if (!st.running) {
            OutlinedTextField(
                value = opts.manual, onValueChange = { onOpts(opts.copy(manual = it.trim().uppercase(), selected = null)) },
                label = { Text(tr("Adresse Bluetooth (AA:BB:CC:DD:EE:FF)", "Bluetooth address (AA:BB:CC:DD:EE:FF)")) }, singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            ToggleRow(tr("Envoyer la poignée de main (sinon : observation seule)", "Send the handshake (otherwise: observe only)"), opts.handshake) { onOpts(opts.copy(handshake = it)) }
            ToggleRow(tr("Ouvrir le canal voix", "Open the voice channel"), opts.voice) { onOpts(opts.copy(voice = it)) }
            ToggleRow(tr("Reconnexion automatique", "Reconnect automatically"), opts.reconnect) { onOpts(opts.copy(reconnect = it)) }
        }
        OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = granted && !probing && !st.running && opts.address != null,
            onClick = { opts.address?.let { SdpProbe.run(ctx, it) } }) { Text(if (probing) tr("Lecture en cours…", "Reading…") else tr("Lire les services du Bolt", "Read the Bolt's services")) }
        OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = st.controlUp && st.voiceUp,
            onClick = { BoltEngine.sendRaw(false, BoltEvents.READ_AUDIO_PROFILES) }) { Text(tr("Lire les profils audio", "Read the audio profiles")) }
        if (st.handsFree != null) {
            val allOn = st.a2dp == true && st.handsFree == true
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Musique ${if (st.a2dp == true) "✓" else "✗"} · appels ${if (st.handsFree == true) "✓" else "✗"}", "Music ${if (st.a2dp == true) "✓" else "✗"} · calls ${if (st.handsFree == true) "✓" else "✗"}"), Modifier.weight(1f))
                OutlinedButton(enabled = st.controlUp, onClick = { confirm = !allOn }) { Text(if (allOn) tr("Désactiver", "Turn off") else tr("Activer", "Turn on")) }
            }
        }
        HorizontalDivider()
        OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = st.answered && !st.streaming,
            onClick = { BoltEngine.phoneAssistant() }) { Text(tr("Essai : assistant du téléphone", "Try: phone assistant")) }
        Hint(tr("Demande au Bolt d'ouvrir l'assistant du téléphone par le mains-libres ; appuyer encore annule. ", "Asks the Bolt to open the phone's assistant through hands-free; press again to cancel. ") +
            tr("D'après l'analyse du firmware, il ne devrait rien se passer. Rien n'est modifié dans le Bolt.", "According to the firmware analysis, nothing should happen. Nothing is changed in the Bolt."))
        HorizontalDivider()
        ToggleRow(tr("EXPÉRIMENTAL : envoyer des octets hexadécimaux", "EXPERIMENTAL: send hexadecimal bytes"), experimental) { experimental = it }
        if (experimental) {
            Hint(tr("Messages complets seulement ; mise à jour du firmware et réglages permanents bloqués. Un message inconnu peut perturber le Bolt.", "Complete messages only; firmware updates and permanent settings are blocked. An unknown message may disrupt the Bolt."))
            OutlinedTextField(value = hex, onValueChange = { hex = it }, label = { Text(tr("hex, ex. 09 03 00 00", "hex, e.g. 09 03 00 00")) }, modifier = Modifier.fillMaxWidth())
            ToggleRow(tr("Sur le canal voix (sinon contrôle)", "On the voice channel (otherwise control)"), hexOnVoice) { hexOnVoice = it }
            Button(enabled = st.running, onClick = {
                try { BoltEngine.sendRaw(hexOnVoice, Hex.decode(hex)) }
                catch (e: IllegalArgumentException) { BoltEngine.log(tr("ERR hex : ${e.message}", "ERR hex: ${e.message}")) }
            }) { Text(tr("Envoyer", "Send")) }
        }
    }
}
