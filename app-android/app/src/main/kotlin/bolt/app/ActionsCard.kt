package bolt.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import bolt.core.tr
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun overlaySettings(ctx: Context) = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", ctx.packageName, null))

/** Page « Autres autorisations » du fabricant, si elle existe ; à défaut, la fiche Android de l'appli. */
internal fun openVendorPermissions(ctx: Context) {
    val x = Intent("miui.intent.action.APP_PERM_EDITOR")
        .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity").putExtra("extra_pkgname", ctx.packageName)
    try { ctx.startActivity(x) } catch (_: RuntimeException) { ctx.openSettings(appSettings(ctx)) }
}

@Composable
internal fun ActionsCard(enabled: Boolean) {
    val ctx = LocalContext.current
    val nav by PhoneActions.nav.collectAsState()
    var canCall by remember { mutableStateOf(PhoneActions.canCall(ctx)) }
    var canOpen by remember { mutableStateOf(PhoneActions.canOpen(ctx)) }
    var vendor by remember { mutableStateOf(PhoneActions.vendorAllowed(ctx)) }
    var players by remember { mutableStateOf<List<PhoneActions.App>?>(null) }
    val scope = rememberCoroutineScope()
    var located by remember { mutableStateOf(Where.precise(ctx)) }
    var always by remember { mutableStateOf(Where.always(ctx)) }
    val askPlace = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        located = Where.precise(ctx)
        if (Where.allowed(ctx)) BoltService.refresh(ctx)
        if (!located) ctx.openSettings(appSettings(ctx))
    }
    val askAlways = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { always = Where.always(ctx) }
    var agenda by remember { mutableStateOf(CalendarActions.allowed(ctx)) }
    var calendars by remember { mutableStateOf<List<CalendarActions.Cal>?>(null) }
    val calendar by CalendarActions.target.collectAsState()
    suspend fun loadCalendars() { calendars = withContext(Dispatchers.IO) { CalendarActions.calendars(ctx) } }
    val askAgenda = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        agenda = CalendarActions.allowed(ctx)
        if (agenda) scope.launch { loadCalendars() } else ctx.openSettings(appSettings(ctx))
    }
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        canCall = PhoneActions.canCall(ctx); refused = !canCall
    }
    LifecycleResumeEffect(Unit) {
        canCall = PhoneActions.canCall(ctx); canOpen = PhoneActions.canOpen(ctx)
        vendor = PhoneActions.vendorAllowed(ctx)
        located = Where.precise(ctx); always = Where.always(ctx); agenda = CalendarActions.allowed(ctx)
        scope.launch { loadCalendars() }
        scope.launch { players = withContext(Dispatchers.IO) { PhoneActions.musicApps(ctx) } }
        onPauseOrDispose { }
    }
    Section(tr("Actions par la voix", "Voice actions")) {
        ToggleRow(tr("Navigation, musique, appels, position et agenda", "Navigation, music, calls, location and calendar"), enabled) { Gemini.setActions(ctx, it) }
        if (enabled) {
            if (canCall) Text(tr("✓ Répertoire et appels", "✓ Contacts and calls"))
            else OutlinedButton(onClick = {
                if (refused) ctx.openSettings(appSettings(ctx))
                else ask.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE))
            }) { Text(tr("1. Autoriser le répertoire et les appels", "1. Allow contacts and calls")) }
            if (canOpen) Text(tr("✓ Ouverture des applis", "✓ Opening apps"))
            else OutlinedButton(onClick = {
                ctx.openSettings(overlaySettings(ctx))
            }) { Text(tr("2. Autoriser l'affichage par-dessus les applis", "2. Allow display over other apps")) }
            if (PhoneActions.vendorPerms) {
                if (vendor == true) Text(tr("✓ Écran de verrouillage et arrière-plan", "✓ Lock screen and background"))
                else {
                    OutlinedButton(onClick = { openVendorPermissions(ctx) }) { Text(tr("3. Autres autorisations du téléphone", "3. Other phone permissions")) }
                    if (vendor == null) Hint(tr("Ce téléphone ne laisse pas lire leur état.", "This phone does not let the app read their state."))
                    Hint(tr("Autorise l'affichage sur l'écran de verrouillage et l'ouverture de fenêtres en arrière-plan.", "Allow showing on the lock screen and opening windows in the background."))
                }
            }
            if (!located) OutlinedButton(onClick = {
                askPlace.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }) { Text(tr("Autoriser la position précise", "Allow precise location")) }
            else if (!always) {
                Text(tr("✓ Position, seulement si tu as ouvert l'appli pour te connecter", "✓ Location, only if you opened the app to connect"))
                OutlinedButton(onClick = { askAlways.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }) { Text(tr("Position : choisir « Toujours autoriser »", "Location: choose “Allow all the time”")) }
                Hint(tr("Android l'exige quand le Bolt se connecte tout seul, écran éteint.", "Android requires it when the Bolt connects on its own with the screen off."))
            } else Text(tr("✓ Position", "✓ Location"))
            Hint(tr("Ta position est lue et envoyée à Google seulement quand ta question en a besoin. La météo et les commerces demandent aussi la recherche Google, dans les réglages Gemini.", "Your location is read and sent to Google only when your question needs it. Weather and shops also need Google Search, in the Gemini settings."))
            if (agenda) {
                Text(tr("✓ Agenda", "✓ Calendar"))
                if (calendars.orEmpty().size > 1) Picker(tr("Agenda où ajouter les rendez-vous", "Calendar for new appointments"), tr("Automatique : le principal", "Automatic: the main one"),
                    calendars?.map { PhoneActions.App(it.name, it.id) }, calendar) { CalendarActions.setTarget(ctx, it) }
            } else OutlinedButton(onClick = {
                askAgenda.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
            }) { Text(tr("Autoriser l'agenda", "Allow the calendar")) }
            Hint(tr("Les rendez-vous de la période demandée passent par Google. Un ajout est relu et attend ton oui.", "Appointments in the period you ask about go through Google. A new one is read back and waits for your yes."))
            MusicPicker(players, nav.music) { PhoneActions.setNav(ctx, nav.copy(music = it)) }
            ToggleRow(tr("Waze plutôt que Google Maps", "Waze instead of Google Maps"), nav.waze) { PhoneActions.setNav(ctx, nav.copy(waze = it)) }
            OutlinedTextField(value = nav.home, onValueChange = { PhoneActions.setNav(ctx, nav.copy(home = it)) },
                label = { Text(tr("Adresse de la maison", "Home address")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = nav.work, onValueChange = { PhoneActions.setNav(ctx, nav.copy(work = it)) },
                label = { Text(tr("Adresse du travail", "Work address")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = nav.places, onValueChange = { PhoneActions.setNav(ctx, nav.copy(places = it)) },
                label = { Text(tr("Lieux au nom difficile", "Hard-to-recognize place names")) }, placeholder = { Text(tr("Plougastel-Daoulas, …", "Worcester, …")) }, modifier = Modifier.fillMaxWidth())
            Hint(tr("Sépare-les par des virgules. Cette liste est envoyée à Google avec tes questions, pour que Gemini reconnaisse ces noms.", "Separate them with commas. This list is sent to Google with your questions, so that Gemini recognizes these names."))
            Hint(tr("Le répertoire et les adresses de la maison et du travail restent dans le téléphone. Google reçoit ce que tu dis, et la position ou les rendez-vous quand ta question en a besoin.", "Your contacts and your home and work addresses stay on the phone. Google receives what you say, and your location or appointments when your question needs them."))
        }
    }
}

@Composable
internal fun MusicPicker(players: List<PhoneActions.App>?, selected: String, onPick: (String) -> Unit) =
    Picker(tr("Appli de musique", "Music app"), tr("Aucune en particulier", "No particular app"), players, selected, onPick)

/** Applis au choix. [players] est null tant que la liste n'est pas lue ; un choix vide = automatique. */
@Composable
private fun Picker(label: String, automatic: String, players: List<PhoneActions.App>?, selected: String, onPick: (String) -> Unit) =
    // Appli choisie puis désinstallée : la lecture se fait en automatique, l'affichage aussi
    Dropdown(label, listOf("" to automatic) + players.orEmpty().map { it.pkg to it.name },
        selected.takeIf { s -> s.isEmpty() || players == null || players.any { it.pkg == s } } ?: "", onPick)
