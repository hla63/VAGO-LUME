package bolt.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import bolt.core.Handshake
import bolt.core.tr
import java.io.File
import java.io.IOException

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Appearance.init(this)
        Gemini.init(this)
        Controls.init(this)
        Recordings.init(this)
        setContent { BoltTheme { App() } }
    }
}

internal fun share(ctx: Context, f: File, mime: String) {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    val i = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(Intent.createChooser(i, tr("Partager", "Share")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@SuppressLint("MissingPermission")
internal fun pairedDevices(ctx: Context): Pair<List<Paired>, String> {
    if (!BoltEngine.hasConnectPermission(ctx)) return Pair(emptyList(), tr("Autorisation « Appareils à proximité » refusée.", "“Nearby devices” permission denied."))
    val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        ?: return Pair(emptyList(), tr("Bluetooth indisponible sur ce téléphone.", "Bluetooth is unavailable on this phone."))
    if (!adapter.isEnabled) return Pair(emptyList(), tr("Le Bluetooth est coupé : active-le puis touche Actualiser.", "Bluetooth is off: turn it on, then tap Refresh."))
    return try {
        // Le Bolt en premier s'il est reconnu à son nom
        val l = adapter.bondedDevices.orEmpty().map { Paired(it.name ?: tr("Appareil sans nom", "Unnamed device"), it.address) }
            .sortedWith(compareBy<Paired>({ !it.name.contains("bolt", ignoreCase = true) }, { it.name }))
        Pair(l, if (l.isEmpty()) tr("Android ne renvoie aucun appareil appairé.", "Android returns no paired devices.") else tr("${l.size} appareil(s) appairé(s)", "${l.size} paired device(s)"))
    } catch (e: SecurityException) { Pair(emptyList(), tr("Refusé par Android : ${e.message}", "Denied by Android: ${e.message}")) }
}

/** Appareil appairé, lu une fois : chaque lecture du nom interroge le service Bluetooth. */
internal data class Paired(val name: String, val address: String)

/** Choix de connexion, partagés entre l'accueil et les réglages. */
internal data class ConnectOptions(
    val selected: String?, val manual: String, val handshake: Boolean, val voice: Boolean, val reconnect: Boolean
) {
    val address: String? get() = selected ?: manual.takeIf { it.length == 17 }
}

internal enum class Tab(private val fr: String, private val en: String, val icon: Int) {
    HOME("Bolt", "Bolt", R.drawable.ic_bolt), SETTINGS("Réglages", "Settings", R.drawable.ic_settings), HELP("Aide", "Help", R.drawable.ic_help), DEV("Développement", "Developer", R.drawable.ic_dev);

    val label get() = tr(fr, en)
}

/** Un peu plus serré que d'ordinaire : « Développement » doit tenir dans le quart de la largeur. */
@Composable
private fun TabLabel(text: String) = Text(text, fontSize = 11.sp, letterSpacing = 0.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)

internal fun connect(ctx: Context, o: ConnectOptions) {
    val i = Intent(ctx, BoltService::class.java).setAction(BoltService.ACTION_CONNECT)
        .putExtra(BoltService.EXTRA_ADDRESS, o.address)
        .putExtra(BoltService.EXTRA_HANDSHAKE, o.handshake)
        .putExtra(BoltService.EXTRA_VOICE, o.voice)
        .putExtra(BoltService.EXTRA_RECONNECT, o.reconnect)
    ContextCompat.startForegroundService(ctx, i)
}

@Composable
private fun App() {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var granted by remember { mutableStateOf(BoltEngine.hasConnectPermission(ctx)) }
    var found by remember { mutableStateOf(Pair(emptyList<Paired>(), "")) }

    // Gardés ici pour survivre au changement d'onglet et à la rotation
    var selected by rememberSaveable { mutableStateOf(AutoConnect.address(ctx)) }
    var manual by rememberSaveable { mutableStateOf("") }
    var handshake by rememberSaveable { mutableStateOf(true) }
    var voice by rememberSaveable { mutableStateOf(true) }
    var reconnect by rememberSaveable { mutableStateOf(true) }
    val opts = ConnectOptions(selected, manual, handshake, voice, reconnect)
    val onOpts: (ConnectOptions) -> Unit = {
        // Retenu dès le choix : le Bolt se connectera seul, sans passer par « Connecter »
        if (it.selected != null && it.selected != selected) AutoConnect.remember(ctx, it.selected)
        selected = it.selected; manual = it.manual; handshake = it.handshake
        voice = it.voice; reconnect = it.reconnect
    }
    val tabs = rememberSaveableStateHolder()
    val settingsScroll = rememberScrollState()

    var asked by rememberSaveable { mutableStateOf(false) }
    var tapped by remember { mutableStateOf(false) }
    var google by remember { mutableStateOf(Setup.googleHolds(ctx)) }
    val gem by Gemini.settings.collectAsState()
    val missing = remember(granted, opts.address, google, gem) { Setup.missing(granted, opts.address != null, google, gem) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = BoltEngine.hasConnectPermission(ctx)
        found = pairedDevices(ctx)
        // Refusée pour de bon, Android ne pose plus la question : seule la fiche de l'appli permet de l'accorder
        if (!granted && tapped && (ctx as? Activity)?.shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT) == false)
            ctx.openSettings(appSettings(ctx))
    }
    // Relit la liste à chaque retour dans l'appli (après un appairage dans les réglages, par exemple)
    LifecycleResumeEffect(Unit) {
        granted = BoltEngine.hasConnectPermission(ctx)
        found = pairedDevices(ctx)
        google = Setup.googleHolds(ctx)
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) {
        // Première ouverture : l'assistant explique chaque autorisation avant de la demander
        if (!asked && !Setup.seen(ctx) && missing.isNotEmpty() && GuidedTest.state.value == null) Setup.open(missing)
        asked = true
    }
    val grant = { tapped = true; permLauncher.launch(
        listOfNotNull(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS.takeIf { Build.VERSION.SDK_INT >= 33 }).toTypedArray()) }
    val setup = { Setup.open(missing, missing.firstOrNull()) }

    val test by GuidedTest.state.collectAsState()
    test?.let { TestScreen(it, grant); return }
    val guide by Setup.state.collectAsState()
    guide?.let { SetupScreen(it, missing, opts, onOpts, grant, found) { found = pairedDevices(ctx) }; return }

    BoxWithConstraints {
        // Barre latérale si l'écran est couché, ou large comme une tablette ou un pliant ouvert
        val wide = maxWidth > maxHeight || maxWidth >= 600.dp
        Scaffold(Modifier.fillMaxSize(), contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout), bottomBar = {
            if (!wide) NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(selected = tab == t, onClick = { tab = t }, icon = { Icon(painterResource(t.icon), null) }, label = { TabLabel(t.label) })
                }
            }
        }) { pad ->
            Row(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding()) {
                if (wide) NavigationRail {
                    Tab.entries.forEach { t ->
                        NavigationRailItem(selected = tab == t, onClick = { tab = t }, icon = { Icon(painterResource(t.icon), null) }, label = { TabLabel(t.label) })
                    }
                }
                // Sur un grand écran, des lignes trop longues se lisent mal
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) { Box(Modifier.widthIn(max = 840.dp)) { tabs.SaveableStateProvider(tab.name) { when (tab) {
                    Tab.HOME -> HomeTab(opts, granted, found.second.takeIf { granted && found.first.isEmpty() }, missing, setup)
                    Tab.SETTINGS -> SettingsScreen(opts, onOpts, granted, grant, found, { found = pairedDevices(ctx) }, settingsScroll, missing, setup)
                    Tab.HELP -> HelpScreen { Setup.open(missing) }
                    Tab.DEV -> DevScreen(opts, onOpts, granted) { LogTab() }
                } } } }
            }
        }
    }
}

@Composable
private fun HomeTab(opts: ConnectOptions, granted: Boolean, bluetoothProblem: String?, missing: List<SetupStep>, onSetup: () -> Unit) {
    val ctx = LocalContext.current
    val st by BoltEngine.state.collectAsState()
    val gem by Gemini.settings.collectAsState()
    val talk by Gemini.state.collectAsState()
    val speaking by Gemini.speaking.collectAsState()
    val announcing by Speaker.speaking.collectAsState()
    val muted by Controls.muted.collectAsState()
    val kept by Recordings.keepSound.collectAsState()
    val p = phase(st.running, st.controlUp && (st.voiceUp || !st.wantVoice), muted, st.streaming, talk.thinking, talk.busy || speaking || announcing, talk.error)
    HomeScreen(
        HomeState(
            phase = p,
            detail = when (p) {
                Phase.OFF -> if (bluetoothProblem != null) bluetoothProblem else if (st.status.isNotEmpty()) st.status
                    else if (AutoConnect.enabled(ctx) && opts.selected != null) tr("Se connecte dès que le Bolt s'allume", "Connects as soon as the Bolt powers on") else tr("Mets le contact, puis connecte le Bolt", "Turn on the ignition, then connect the Bolt")
                Phase.CONNECTING -> st.status
                Phase.IDLE -> tr("Dis « OK Google » ou maintiens le bouton", "Say “OK Google” or hold the button")
                Phase.MUTED -> tr("« OK Google » est ignoré", "“OK Google” is ignored")
                Phase.LISTENING -> if (kept) tr("Pose ta question (son enregistré)", "Ask your question (sound recorded)") else tr("Pose ta question", "Ask your question")
                Phase.THINKING -> if (talk.status == "Action…") tr("Je m'en occupe", "On it") else tr("Un instant", "One moment")
                Phase.SPEAKING -> tr("Un appui sur le Bolt le fait taire", "Press the Bolt once to silence it")
                Phase.ERROR -> talk.status
            },
            granted = granted, hasDevice = opts.address != null, controlUp = st.controlUp, geminiReady = gem.enabled && gem.hasKey,
            heard = talk.heard.trim().takeLast(400), said = talk.said.trim().takeLast(800), missing = missing
        ),
        remember(opts, missing) { HomeActions(
            connect = { connect(ctx, opts) },
            disconnect = { ctx.startService(Intent(ctx, BoltService::class.java).setAction(BoltService.ACTION_DISCONNECT)) },
            talk = { BoltEngine.sendRaw(false, Handshake.MIC_START) },
            endTalk = { BoltEngine.sendRaw(false, Handshake.MIC_STOP) },
            silence = Controls::stopAll, mute = Controls::setMuted, setup = onSetup
        ) }
    )
}

@Composable
private fun LogTab() {
    val ctx = LocalContext.current
    val st by BoltEngine.state.collectAsState()
    val logs by BoltEngine.logLines.collectAsState()
    LogScreen(
        logs, st.status.ifEmpty { Phase.OFF.title } + tr(" · contrôle ", " · control ") + (if (st.controlUp) "✓" else "–") +
            tr(" · voix ", " · voice ") + (if (st.voiceUp) "✓" else "–") + " · ${st.audioFrames} " + tr("trames", "frames"),
        canShareSound = st.lastWav != null,
        onShareLog = {
            try { share(ctx, BoltEngine.exportLog(ctx), "text/plain") }
            catch (e: IOException) { BoltEngine.log(tr("ERR export : ${e.message}", "ERR export: ${e.message}")) }
        },
        onShareSound = {
            BoltEngine.flushRecording()
            st.lastWav?.let { share(ctx, File(it), "audio/wav") }
        },
        onClear = { BoltEngine.clearLog() }
    )
}
