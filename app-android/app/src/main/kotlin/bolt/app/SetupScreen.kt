package bolt.app

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import bolt.core.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val KEY_PAGE = "https://aistudio.google.com/apikey"

/** Bouton principal d'une étape ; null si l'étape n'a rien à lancer. */
private class Main(val text: String, val onClick: () -> Unit)

/** Mise en route en plein écran : une étape à la fois, comme le test guidé. */
@Composable
internal fun SetupScreen(v: SetupView, missing: List<SetupStep>, opts: ConnectOptions, onOpts: (ConnectOptions) -> Unit,
                         onGrant: () -> Unit, found: Pair<List<Paired>, String>, onRefresh: () -> Unit) {
    val ctx = LocalContext.current
    BackHandler { Setup.back(ctx) }
    val scroll = rememberScrollState()
    LaunchedEffect(v.step) { scroll.scrollTo(0) }
    val st by BoltEngine.state.collectAsState()
    val gem by Gemini.settings.collectAsState()
    val talk by Gemini.state.collectAsState()
    var silent by rememberSaveable(v.step) { mutableStateOf(false) }
    val done = v.step.required && v.step !in missing
    val ready = st.controlUp && st.voiceUp
    val next = { Setup.next(ctx) }
    val main: Main? = when {
        done -> Main(tr("Continuer", "Continue"), next)
        v.step == SetupStep.BLUETOOTH -> Main(tr("Autoriser", "Allow"), onGrant)
        v.step == SetupStep.BOLT -> if (SetupStep.BLUETOOTH in missing) Main(tr("Autoriser le Bluetooth", "Allow Bluetooth"), onGrant)
            else Main(tr("Ouvrir les réglages Bluetooth", "Open Bluetooth settings")) { ctx.openSettings(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        v.step == SetupStep.GOOGLE -> Main(tr("Ouvrir la fiche de l'appli Google", "Open the Google app's settings")) {
            ctx.openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", GuidedTest.GOOGLE_APP, null)))
        }
        v.step == SetupStep.GEMINI -> null
        v.step == SetupStep.TRY -> when {
            opts.address == null || !st.running -> if (opts.address != null && SetupStep.BLUETOOTH !in missing) Main(tr("Connecter le Bolt", "Connect the Bolt")) { connect(ctx, opts) } else null
            ready && (talk.said.isNotBlank() || silent || SetupStep.GEMINI in missing) -> Main(tr("Continuer", "Continue"), next)
            else -> null
        }
        else -> Main(tr("Terminer", "Finish"), next)
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            val wide = maxWidth > maxHeight
            Column(Modifier.widthIn(max = if (wide) 1000.dp else 600.dp).fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Étape ${v.index + 1} sur ${v.steps.size}", "Step ${v.index + 1} of ${v.steps.size}"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton({ Setup.close(ctx) }) { Text(tr("Quitter", "Exit")) }
                }
                LinearProgressIndicator(progress = { (v.index + 1f) / v.steps.size }, modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest)
                val body: @Composable (Modifier) -> Unit = { m ->
                    Column(m.verticalScroll(scroll).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (v.index == 0) Hint(tr("Quelques étapes, et ton Bolt répond à tes questions. Ce que tu passes reste à faire plus tard depuis l'accueil.", "A few steps, and your Bolt answers your questions. Anything you skip can be done later from the Bolt tab."))
                        Text(v.step.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        when (v.step) {
                            SetupStep.BLUETOOTH -> BluetoothBody(done)
                            SetupStep.BOLT -> BoltBody(opts, onOpts, found, onRefresh, SetupStep.BLUETOOTH !in missing, st.running)
                            SetupStep.GOOGLE -> GoogleBody(done)
                            SetupStep.GEMINI -> GeminiBody(gem, done, st.running)
                            SetupStep.TRY -> TryBody(opts, st, talk, missing, ready, silent, onTest = { Setup.close(ctx); GuidedTest.start(ctx, opts) }) { silent = true }
                            SetupStep.EXTRAS -> ExtrasBody(gem)
                        }
                    }
                }
                val buttons = @Composable {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        main?.let { MainButton(it.text, it.onClick) }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton({ Setup.back(ctx) }, enabled = v.index > 0) { Text(tr("Retour", "Back")) }
                            if (main == null || main.onClick !== next) TextButton(next) { Text(tr("Plus tard", "Later")) }
                        }
                    }
                }
                // Téléphone couché sur son support : l'explication à gauche, les boutons à droite
                if (wide) Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    body(Modifier.weight(1f).fillMaxHeight())
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) { buttons() }
                } else { body(Modifier.weight(1f).fillMaxWidth()); buttons() }
            }
        }
    }
}

@Composable
private fun Say(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge)

@Composable
private fun Done(text: String) = Text("✓ $text", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleLarge)

@Composable
private fun Numbered(vararg lines: String) = Card {
    lines.forEachIndexed { i, t ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Text("${i + 1}", fontWeight = FontWeight.Bold); Text(t, Modifier.weight(1f)) }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) =
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }

@Composable
private fun BluetoothBody(done: Boolean) {
    Say(tr("L'appli parle au Bolt en Bluetooth. Android appelle cette autorisation « Appareils à proximité ».", "The app talks to the Bolt over Bluetooth. Android calls this permission “Nearby devices”."))
    Hint(tr("Android demande aussi les notifications : elles affichent un éclair en haut de l'écran quand le Bolt est connecté.", "Android also asks about notifications: they show a lightning icon at the top of the screen when the Bolt is connected."))
    if (done) Done(tr("C'est autorisé", "Allowed"))
}

@Composable
private fun BoltBody(opts: ConnectOptions, onOpts: (ConnectOptions) -> Unit, found: Pair<List<Paired>, String>, onRefresh: () -> Unit, granted: Boolean, running: Boolean) {
    if (!granted) { Say(tr("Il faut d'abord autoriser le Bluetooth.", "Bluetooth must be allowed first.")); return }
    val bolts = found.first.filter { it.name.contains("bolt", ignoreCase = true) }
    var all by rememberSaveable { mutableStateOf(false) }
    // Un seul Bolt appairé : rien à demander
    LaunchedEffect(bolts, opts.address) { if (opts.address == null && !running) bolts.singleOrNull()?.let { onOpts(opts.copy(selected = it.address, manual = "")) } }
    if (bolts.isEmpty()) {
        val ctx = LocalContext.current
        val on = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter?.isEnabled == true
        Say(if (on) tr("Je ne vois pas encore de Bolt. Il faut l'associer une fois au téléphone.", "I don't see a Bolt yet. It must be paired with the phone once.") else tr("Le Bluetooth du téléphone est coupé.", "The phone's Bluetooth is off."))
        Numbered(tr("Branche le Bolt dans la voiture et mets le contact.", "Plug the Bolt into the car and turn on the ignition."), tr("Ouvre les réglages Bluetooth avec le gros bouton.", "Open the Bluetooth settings with the big button."),
            tr("Associe un nouvel appareil et choisis le Bolt. Si un code est demandé, tape 0000.", "Pair a new device and choose the Bolt. If a code is requested, enter 0000."), tr("Reviens ici.", "Come back here."))
    } else Say(if (opts.address != null) tr("C'est noté. L'appli s'y connectera toute seule dès qu'il s'allume.", "Got it. The app will connect to it on its own as soon as it powers on.") else tr("Touche ton Bolt dans la liste.", "Tap your Bolt in the list."))
    val list = if (all) found.first else bolts + found.first.filter { it !in bolts && it.address == opts.selected }
    if (list.isNotEmpty()) Card { list.forEach { d -> ChoiceRow(d.name, null, opts.selected == d.address) { if (!running) onOpts(opts.copy(selected = d.address, manual = "")) } } }
    if (running) Hint(tr("Le Bolt est connecté : déconnecte-le pour en choisir un autre.", "The Bolt is connected: disconnect it to choose another one."))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onRefresh) { Text(tr("Actualiser", "Refresh")) }
        if (!all && found.first.size > list.size) TextButton({ all = true }) { Text(tr("Il porte un autre nom", "It has another name")) }
    }
}

@Composable
private fun GoogleBody(done: Boolean) {
    Say(tr("Le Bolt ne parle qu'à une appli à la fois. L'appli Google du téléphone peut prendre sa place, et la connexion peut échouer.", "The Bolt talks to only one app at a time. The phone's Google app can take that place, and the connection may fail."))
    if (done) { Done(tr("L'appli Google ne le bloque plus", "The Google app no longer blocks it")); return }
    Numbered(tr("Ouvre la fiche de l'appli Google avec le gros bouton.", "Open the Google app's settings with the big button."), tr("Touche « Autorisations », puis « Appareils à proximité ».", "Tap “Permissions”, then “Nearby devices”."), tr("Choisis « Ne pas autoriser », puis reviens ici.", "Choose “Don't allow”, then come back here."))
    Hint(tr("Tu pourras la redonner plus tard au même endroit. Les noms peuvent changer un peu selon le téléphone.", "You can allow it again later in the same place. Names may vary slightly between phones."))
}

@Composable
private fun GeminiBody(gem: GeminiSettings, done: Boolean, running: Boolean) {
    val ctx = LocalContext.current
    var key by remember { mutableStateOf("") }      // volontairement perdue à la rotation
    Say(tr("Gemini est l'assistant qui répond à tes questions. Google demande une clé personnelle, à créer une seule fois avec ton compte.", "Gemini is the assistant that answers your questions. Google requires a personal key, created once with your account."))
    if (running && !done) { Hint(tr("Déconnecte d'abord le Bolt depuis l'accueil pour changer ce réglage.", "First disconnect the Bolt from the Bolt tab to change this setting.")); return }
    if (done) Done(if (gem.keyOk == true) tr("Clé vérifiée", "Key checked") else tr("Clé enregistrée", "Key saved"))
    if (gem.test.isNotEmpty() && gem.keyOk != true) Text(gem.test, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = if (gem.keyOk == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
    if (done) { if (gem.keyOk == null && !gem.checking) OutlinedButton({ Gemini.test(ctx) }) { Text(tr("Vérifier la clé", "Check the key")) }; return }
    if (gem.hasKey && !gem.enabled) { OutlinedButton({ Gemini.setEnabled(ctx, true) }) { Text(tr("Réactiver Gemini", "Turn Gemini back on")) }; return }
    Numbered(tr("Ouvre la page des clés et connecte-toi à ton compte Google.", "Open the keys page and sign in to your Google account."), tr("Copie la clé déjà affichée, ou touche « Create API key » puis copie-la.", "Copy the key already shown, or tap “Create API key” and copy it."), tr("Reviens ici et colle-la.", "Come back here and paste it."))
    OutlinedButton({ ctx.openSettings(Intent(Intent.ACTION_VIEW, Uri.parse(KEY_PAGE))) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(tr("Ouvrir la page des clés", "Open the keys page")) }
    OutlinedTextField(value = key, onValueChange = { key = it }, label = { Text(tr("Ta clé", "Your key")) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
        trailingIcon = { TextButton({
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.let { key = it.toString().trim() }
        }) { Text(tr("Coller", "Paste")) } })
    if (key.isNotBlank()) MainButton(tr("Vérifier la clé", "Check the key")) { Gemini.saveKey(ctx, key); key = "" }
    Hint(tr("La clé reste chiffrée dans le téléphone. Le son de tes questions est envoyé à Google. Avec l'offre gratuite, Google peut s'en servir pour améliorer ses produits.", "The key stays encrypted on the phone. The sound of your questions is sent to Google. On the free tier, Google may use it to improve its products."))
}

@Composable
private fun TryBody(opts: ConnectOptions, st: UiState, talk: bolt.core.GeminiState, missing: List<SetupStep>, ready: Boolean, silent: Boolean, onTest: () -> Unit, onSilent: () -> Unit) {
    when {
        opts.address == null || SetupStep.BLUETOOTH in missing -> { Say(tr("Il faut d'abord autoriser le Bluetooth et choisir ton Bolt.", "You must first allow Bluetooth and choose your Bolt.")); return }
        !st.running -> {
            Say(tr("Mets le contact, voiture à l'arrêt, puis connecte le Bolt.", "Turn on the ignition with the car parked, then connect the Bolt."))
            if (st.status.isNotEmpty()) {
                Text(st.status, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                if (SetupStep.GOOGLE in missing) Hint(tr("L'appli Google peut occuper le Bolt : reviens à l'étape « Libérer le Bolt ».", "The Google app may be holding the Bolt: go back to the “Free the Bolt” step."))
                else Hint(tr("Vérifie que le Bolt est allumé, et qu'il n'est pas connecté à un autre téléphone.", "Check that the Bolt is on, and not connected to another phone."))
            }
            Hint(tr("Pas dans la voiture ? Touche « Plus tard » : tu pourras essayer depuis l'accueil.", "Not in the car? Tap “Later”: you can try from the Bolt tab."))
            return
        }
        !ready -> {
            Say(tr("Connexion au Bolt…", "Connecting to the Bolt…"))
            Hint(st.status)
            return
        }
    }
    Done(tr("Bolt connecté", "Bolt connected"))
    if (SetupStep.GEMINI in missing) { Say(tr("Gemini n'est pas encore activé : il manque cette étape pour poser une question.", "Gemini is not turned on yet: that step is needed before you can ask a question.")); return }
    Say(tr("Dis « OK Google », puis « Quelle heure est-il ? ». Ou maintiens le bouton du Bolt une demi-seconde, puis parle.", "Say “OK Google”, then “What time is it?”. Or hold the Bolt's button for half a second, then speak."))
    if (talk.error) Text(talk.status, color = MaterialTheme.colorScheme.error)
    if (st.streaming) Hint(tr("Je t'écoute…", "Listening…")) else if (talk.thinking) Hint(tr("Gemini réfléchit…", "Gemini is thinking…"))
    if (talk.heard.isNotBlank() || talk.said.isNotBlank()) Card {
        if (talk.heard.isNotBlank()) Text(tr("Toi : ${talk.heard.trim()}", "You: ${talk.heard.trim()}"))
        if (talk.said.isNotBlank()) Text(tr("Gemini : ${talk.said.trim()}", "Gemini: ${talk.said.trim()}"))
    }
    if (!silent) OutlinedButton(onSilent, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(tr("Je n'entends rien", "I can't hear anything")) }
    else Card {
        Text(tr("À vérifier", "Things to check"), style = MaterialTheme.typography.titleMedium)
        Text(tr("• Monte le volume multimédia du téléphone et celui de la voiture.", "• Turn up the phone's media volume and the car's volume."))
        Text(tr("• Regarde d'où sort la musique du téléphone : la réponse sort au même endroit.", "• See where the phone's music plays: the answer plays in the same place."))
        Text(tr("• Si le Bolt passe par la prise jack, ses fonctions musique et appels doivent être activées. Le test guidé le vérifie sans rien modifier.", "• If the Bolt uses the jack, its music and call features must be turned on. The guided test checks this without changing anything."))
        TextButton(onTest) { Text(tr("Lancer le test guidé (5 minutes)", "Start the guided test (5 minutes)")) }
    }
    Hint(tr("Deux voix te répondent ? Désactive « Hey Google » dans les réglages de l'assistant du téléphone.", "Two voices answering? Turn off “Hey Google” in the phone's assistant settings."))
}

/** Une fonction en option : [ok] null si le téléphone ne permet pas de lire l'état. */
@Composable
private fun Extra(title: String, why: String, ok: Boolean?, action: String, onClick: () -> Unit, more: @Composable () -> Unit = {}) = Card {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium); Hint(why) }
        // Lu par TalkBack avec le nom de la fonction : sinon, plusieurs boutons « Activer » se suivent sans se distinguer
        val on = tr("$title : activé", "$title: on"); val off = tr("$action : $title", "$action: $title")
        if (ok == true) Text("✓", Modifier.semantics { contentDescription = on }, style = MaterialTheme.typography.titleLarge)
        else OutlinedButton(onClick, Modifier.semantics { contentDescription = off }) { Text(action) }
    }
    more()
}

/** Une carte par usage, avec l'autorisation qu'il demande. Rien n'est obligatoire. */
@Composable
private fun ExtrasBody(gem: GeminiSettings) {
    val ctx = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    var asked by rememberSaveable { mutableStateOf("") }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++; if (Where.allowed(ctx)) BoltService.refresh(ctx) }
    // Refusée pour de bon, Android ne repose plus la question : au deuxième essai, on ouvre la fiche de l'appli
    fun request(vararg p: String) { if (p[0] in asked) ctx.openSettings(appSettings(ctx)) else { asked += p[0] + " "; ask.launch(arrayOf(*p)) } }
    val s = remember(tick) { object {
        val battery = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
        val call = PhoneActions.canCall(ctx); val open = PhoneActions.canOpen(ctx); val vendor = PhoneActions.vendorAllowed(ctx)
        val place = Where.precise(ctx); val always = Where.always(ctx); val agenda = CalendarActions.allowed(ctx)
    } }
    val nav by PhoneActions.nav.collectAsState()
    var players by remember { mutableStateOf<List<PhoneActions.App>?>(null) }
    LaunchedEffect(Unit) { players = withContext(Dispatchers.IO) { PhoneActions.musicApps(ctx) } }
    Say(tr("Active seulement ce qui t'intéresse. Tu retrouveras tout dans Réglages.", "Turn on only what interests you. You will find everything in Settings."))
    if (!gem.actions) Hint(tr("Les actions par la voix sont coupées dans Réglages : appels, navigation, position et agenda ne répondront pas.", "Voice actions are turned off in Settings: calls, navigation, location and calendar will not respond."))

    Text(tr("Conseillé", "Recommended"), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Extra(tr("Connexion toute seule", "Connect on its own"), tr("Dans la fiche de l'appli, règle la batterie sur « Sans restriction ». Autorise aussi le démarrage automatique, si ton téléphone a ce réglage.", "In the app's settings, set the battery to “Unrestricted”. Also allow automatic start, if your phone has this setting."),
        s.battery, tr("Ouvrir", "Open"), { ctx.openSettings(appSettings(ctx)) })

    Text(tr("Au choix", "Optional"), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Extra(tr("Lancer la navigation", "Start navigation"), tr("« Emmène-moi à la maison ». Demande l'affichage par-dessus les autres applis.", "“Take me home”. Needs display over other apps."), s.open, tr("Activer", "Turn on"),
        { ctx.openSettings(overlaySettings(ctx)) }) {
        if (PhoneActions.vendorPerms && s.open && s.vendor != true) {
            Hint(tr("Ton téléphone demande aussi d'autoriser l'affichage sur l'écran de verrouillage et l'ouverture de fenêtres en arrière-plan.", "Your phone also requires allowing display on the lock screen and opening windows in the background.") + if (s.vendor == null) tr(" L'appli ne peut pas lire leur état.", " The app can't read their state.") else "")
            TextButton({ openVendorPermissions(ctx) }) { Text(tr("Ouvrir ces autorisations", "Open these permissions")) }
        }
    }
    Extra(tr("Appeler un contact", "Call a contact"), tr("« Appelle Marie ». Demande le répertoire et le téléphone.", "“Call Mary”. Needs contacts and phone."), s.call, tr("Activer", "Turn on"),
        { request(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE) })
    if (Build.VERSION.SDK_INT >= 33 && !s.open) Card {
        Text(tr("Android refuse, « paramètre restreint » ?", "Android refuses, “restricted setting”?"), style = MaterialTheme.typography.titleMedium)
        Hint(tr("C'est normal pour une appli installée hors du Play Store. Ouvre la fiche de l'appli, touche ⋮ en haut à droite, puis « Autoriser les paramètres restreints ». Recommence ensuite.", "This is normal for an app installed outside the Play Store. Open the app's settings, tap ⋮ at the top right, then “Allow restricted settings”. Then try again."))
        TextButton({ ctx.openSettings(appSettings(ctx)) }) { Text(tr("Ouvrir la fiche de l'appli", "Open the app's settings")) }
    }
    Extra(tr("Savoir où je suis, retrouver ma voiture", "Know where I am, find my car"), if (s.place && !s.always) tr("Choisis « Toujours autoriser » : Android l'exige quand le Bolt se connecte tout seul.", "Choose “Allow all the time”: Android requires it when the Bolt connects on its own.")
        else tr("« Où suis-je ? ». Demande la position précise, lue seulement quand il le faut.", "“Where am I?”. Needs precise location, read only when necessary."), s.place && s.always, if (s.place) tr("Toujours", "Always") else tr("Activer", "Turn on"),
        { if (s.place) request(Manifest.permission.ACCESS_BACKGROUND_LOCATION) else request(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION) })
    Extra(tr("Consulter mon agenda", "Check my calendar"), tr("« Qu'ai-je demain ? ». Demande l'accès à l'agenda.", "“What do I have tomorrow?”. Needs calendar access."), s.agenda, tr("Activer", "Turn on"),
        { request(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR) })
    Card {
        Text(tr("Écouter de la musique", "Listen to music"), style = MaterialTheme.typography.titleMedium)
        Hint(tr("« Mets du Daft Punk ». Choisis l'appli à utiliser.", "“Play some Daft Punk”. Choose the app to use."))
        MusicPicker(players, nav.music) { PhoneActions.setNav(ctx, nav.copy(music = it)) }
    }
}
