package bolt.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.MediaStore
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import bolt.core.Contact
import bolt.core.ContactMatch
import bolt.core.ContactPhone
import bolt.core.PhoneTools
import bolt.core.ToolResult
import bolt.core.tr
import kotlinx.coroutines.flow.MutableStateFlow

data class NavSettings(val waze: Boolean = false, val home: String = "", val work: String = "",
    /** Appli de musique choisie ; vide = automatique. */ val music: String = "",
    /** Lieux au nom difficile, séparés par des virgules ; donnés à Gemini. */ val places: String = "")

/**
 * Actions demandées à Gemini : navigation, musique, appel d'un contact, position ([Where]), agenda ([CalendarActions]).
 * Le répertoire et les adresses ne quittent pas le téléphone ; aucun nom ni destination n'est écrit dans le journal.
 */
object PhoneActions {
    val nav = MutableStateFlow(NavSettings())
    private val main = Handler(Looper.getMainLooper())
    private const val MAPS = "com.google.android.apps.maps"
    private const val WAZE = "com.waze"
    private const val BROWSER = "android.media.browse.MediaBrowserService"
    /** Se déclarent comme lecteurs, mais ne servent pas à la musique : absents du choix et du mode automatique. */
    private val NOT_MUSIC = setOf(
        "org.telegram.messenger", "org.telegram.messenger.web",     // Telegram (Play Store, site officiel)
        "com.google.android.googlequicksearchbox",                  // Google
        "com.google.android.videos")                                // Google TV
    internal val denied get() = tr("autorisation manquante : ouvrir l'appli Bolt, Réglages, Actions par la voix", "permission missing: open the Bolt app, Settings, Voice actions")

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("actions", Context.MODE_PRIVATE)
    fun init(ctx: Context) { CalendarActions.init(ctx); val p = prefs(ctx); nav.value = NavSettings(p.getBoolean("waze", false), p.getString("home", "")!!, p.getString("work", "")!!, p.getString("music", "")!!.takeIf { it !in NOT_MUSIC } ?: "", p.getString("places", "")!!) }
    fun setNav(ctx: Context, s: NavSettings) {
        nav.value = s
        prefs(ctx).edit().putBoolean("waze", s.waze).putString("home", s.home).putString("work", s.work).putString("music", s.music).putString("places", s.places).apply()
    }

    private fun places() = nav.value.places.split(',', ';', '\n').map { it.replace(Regex("[\\p{Cntrl}\\s]+"), " ").trim().take(60) }.filter { it.isNotEmpty() }.take(30)
    /** Ajouté à la consigne de Gemini à chaque conversation. */
    fun placesHint() = places().let { if (it.isEmpty()) "" else it.joinToString(", ").let { l -> tr(" Lieux que la personne nomme souvent : $l. Si un nom de lieu entendu y ressemble, c'est celui-là : écris-le exactement ainsi.", " Places the person often mentions: $l. If a place name you hear sounds like one of them, it is that one: write it exactly this way.") } }

    /** Change à chaque prise de parole : une vérification lancée avant ne vaut plus rien, car l'écoute met la musique en pause. */
    @Volatile private var turn = 0
    fun onVoice() { turn++ }

    private fun has(ctx: Context, p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    fun canCall(ctx: Context) = has(ctx, Manifest.permission.READ_CONTACTS) && has(ctx, Manifest.permission.CALL_PHONE)
    /** « Afficher par-dessus les autres applis » : condition d'Android pour ouvrir Maps quand Bolt n'est pas à l'écran. */
    fun canOpen(ctx: Context) = Settings.canDrawOverlays(ctx)

    /** Certains téléphones ajoutent à Android deux autorisations : écran de verrouillage et arrière-plan. Ailleurs, rien à demander. Seul endroit où la marque compte. */
    val vendorPerms get() = android.os.Build.MANUFACTURER.equals("xiaomi", true)
    /** État de ces deux autorisations (10020 : écran de verrouillage, 10021 : arrière-plan). null si le téléphone ne permet pas de les lire. */
    fun vendorAllowed(ctx: Context): Boolean? = try {
        val m = AppOpsManager::class.java.getMethod("checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        listOf(10020, 10021).all { m.invoke(ops, it, android.os.Process.myUid(), ctx.packageName) == AppOpsManager.MODE_ALLOWED }
    } catch (_: Exception) { null }

    fun run(ctx: Context, name: String, args: Map<*, *>): ToolResult {
        fun arg(k: String) = (args[k] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        return when (name) {
            PhoneTools.NAVIGATE -> navigate(ctx, arg("destination"), arg("app"))
            PhoneTools.MUSIC -> music(ctx, arg("action"), arg("search"), arg("app"))
            PhoneTools.CALL -> call(ctx, arg("name"), arg("type"))
            PhoneTools.CONFIRM -> Accord.decide(arg("decision"))
            PhoneTools.WHERE -> ToolResult.info { Where.read(ctx) }
            PhoneTools.AGENDA -> ToolResult.info { CalendarActions.read(ctx, arg("from"), arg("to")) }
            PhoneTools.AGENDA_ADD -> CalendarActions.add(ctx, arg("title"), arg("from"), arg("to"), arg("place"))
            else -> ToolResult.error(tr("action inconnue", "unknown action"))
        }
    }

    // ---- navigation ----

    private fun installed(ctx: Context, pkg: String) = try { ctx.packageManager.getApplicationInfo(pkg, 0).enabled } catch (_: PackageManager.NameNotFoundException) { false }

    private fun navigate(ctx: Context, destination: String?, app: String?): ToolResult {
        if (destination == null) return ToolResult.error(tr("destination manquante", "destination missing"))
        if (!canOpen(ctx)) return ToolResult.error(denied)
        val s = nav.value
        val wanted = when (app) { "waze" -> WAZE; "maps" -> MAPS; else -> if (s.waze) WAZE else MAPS }
        val pkg = listOf(wanted, MAPS, WAZE).firstOrNull { installed(ctx, it) } ?: return ToolResult.error(tr("ni Maps ni Waze n'est installé", "neither Maps nor Waze is installed"))
        val place = when (ContactMatch.normalize(destination)) {
            "home", "my home", "my house", "my place", "maison", "a la maison", "ma maison", "chez moi", "domicile" -> "home"
            "work", "my work", "my office", "the office", "travail", "au travail", "mon travail", "bureau", "au bureau" -> "work"
            else -> null
        }
        val target = when (place) { "home" -> s.home; "work" -> s.work; else -> ContactMatch.place(destination, places()) }
        val uri = when {
            target.isBlank() && pkg == WAZE -> "https://waze.com/ul?favorite=$place&navigate=yes"
            target.isBlank() -> return ToolResult.error(tr("adresse non renseignée dans l'appli Bolt, Réglages, Actions par la voix", "address not filled in: open the Bolt app, Settings, Voice actions"))
            pkg == WAZE -> "https://waze.com/ul?q=${Uri.encode(target)}&navigate=yes"
            else -> "google.navigation:q=${Uri.encode(target)}&mode=d"
        }
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(pkg)
        return ToolResult.ok(tr("la navigation s'ouvre dès que tu as fini de parler", "navigation opens as soon as you finish speaking")) { open(ctx, i, tr("la navigation", "navigation")) }
    }

    /**
     * Ouvre une autre appli à travers [LaunchActivity], qui allume l'écran et demande le déverrouillage.
     * Téléphone verrouillé : la demande est gardée 3 minutes et part dès le déverrouillage.
     */
    private fun open(ctx: Context, i: Intent, what: String) {
        main.post {
            waiter?.let { try { ctx.unregisterReceiver(it) } catch (_: IllegalArgumentException) {} }; waiter = null
            val locked = ctx.getSystemService(KeyguardManager::class.java).isKeyguardLocked
            LaunchActivity.pending = i
            LaunchActivity.shown = false
            if (locked) awaitUnlock(ctx)
            BoltEngine.log(tr("ACTION : ouverture de ${i.`package`}", "ACTION: opening ${i.`package`}") + if (locked) tr(", téléphone verrouillé", ", phone locked") else "")
            show(ctx)
            // Un refus du téléphone est silencieux : on constate seulement que rien ne s'est affiché
            main.postDelayed({
                if (LaunchActivity.pending !== i) return@postDelayed         // déjà ouverte, ou remplacée
                if (locked) Speaker.say(tr("Déverrouille le téléphone pour ouvrir $what.", "Unlock the phone to open $what."))
                else if (!LaunchActivity.shown) {
                    LaunchActivity.pending = null
                    BoltEngine.log(tr("ERR ACTION : ouverture bloquée par le téléphone (autorisations manquantes)", "ERR ACTION: opening blocked by the phone (missing permissions)"))
                    Speaker.say(tr("Le téléphone a bloqué l'ouverture. Vérifie les autorisations dans l'appli Bolt.", "The phone blocked the app from opening. Check the permissions in the Bolt app."))
                }
            }, 2500)
        }
    }

    private fun show(ctx: Context) {
        try {
            ctx.startActivity(Intent(ctx, LaunchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        } catch (e: RuntimeException) { BoltEngine.log(tr("ERR ouverture : ${e.javaClass.simpleName}", "ERR opening: ${e.javaClass.simpleName}")) }
    }

    private var waiter: BroadcastReceiver? = null

    private fun awaitUnlock(ctx: Context) {
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                stop()
                // Si le déverrouillage vient de notre propre écran, il a déjà ouvert l'appli
                main.postDelayed({ if (LaunchActivity.pending != null) { BoltEngine.log(tr("ACTION : téléphone déverrouillé, ouverture", "ACTION: phone unlocked, opening")); show(ctx) } }, 500)
            }
            fun stop() { if (waiter === this) { waiter = null; ctx.unregisterReceiver(this) } }
        }
        waiter = r
        ContextCompat.registerReceiver(ctx, r, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_EXPORTED)
        main.postDelayed({ if (waiter === r) { r.stop(); LaunchActivity.pending = null; BoltEngine.log(tr("ACTION : pas de déverrouillage, abandon", "ACTION: not unlocked, giving up")) } }, 180_000)
    }

    // ---- applications ----

    data class App(val name: String, val pkg: String)

    /** Applis qui ont une icône. La liste reste sur le téléphone. */
    private fun apps(ctx: Context, only: Set<String>? = null): List<App> {
        val pm = ctx.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .filter { only == null || it.activityInfo.packageName in only }      // le nom est lent à lire
            .map { App(it.loadLabel(pm).toString(), it.activityInfo.packageName) }.distinctBy { it.pkg }.filter { it.pkg != ctx.packageName }
    }

    /** Applis de musique : celles qui se laissent commander par la voiture, ou qui acceptent la recherche. */
    fun musicApps(ctx: Context): List<App> {
        val pm = ctx.packageManager
        val l = pm.queryIntentServices(Intent(BROWSER), 0).map { it.serviceInfo.packageName } +
            pm.queryIntentActivities(Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH), 0).map { it.activityInfo.packageName }
        return apps(ctx, l.toSet() - NOT_MUSIC).sortedBy { it.name.lowercase() }
    }

    /** Appli nommée par l'utilisateur ; null si aucune ne correspond, ou si le nom est ambigu. */
    private fun named(ctx: Context, name: String): App? {
        val l = apps(ctx)
        val n = when (val r = ContactMatch.app(name, l.map { it.name })) {
            is ContactMatch.One -> r.contact.name
            is ContactMatch.Close -> r.names.singleOrNull()
            else -> null
        }
        return l.firstOrNull { it.name == n }
    }

    // ---- musique ----

    private fun key(ctx: Context, code: Int) {
        val am = ctx.getSystemService(AudioManager::class.java)
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun music(ctx: Context, action: String?, search: String?, app: String?): ToolResult {
        val am = ctx.getSystemService(AudioManager::class.java)
        fun later(ms: Long, f: () -> Unit) { main.postDelayed(f, ms) }
        return when (action) {
            "play" -> play(ctx, am, search, app)
            // La musique est déjà suspendue pendant la question et reprend toute seule après la réponse
            "pause" -> {
                key(ctx, KeyEvent.KEYCODE_MEDIA_PAUSE)
                ToolResult.ok(tr("musique en pause", "music paused")) { for (t in listOf(400L, 1200L)) later(t) { if (am.isMusicActive) key(ctx, KeyEvent.KEYCODE_MEDIA_PAUSE) } }
            }
            "next" -> ToolResult.ok(tr("morceau suivant", "next track")) { later(600) { key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT) } }
            "previous" -> ToolResult.ok(tr("morceau précédent", "previous track")) { later(600) { key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS) } }
            "louder", "quieter" -> {
                val d = if (action == "louder") AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                repeat(2) { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, d, 0) }
                ToolResult.ok(tr("volume réglé", "volume changed"))
            }
            else -> ToolResult.error(tr("commande de musique inconnue", "unknown music command"))
        }
    }

    /** Appli : celle qui est nommée, sinon celle choisie dans les réglages, sinon la seule installée. */
    private fun play(ctx: Context, am: AudioManager, search: String?, app: String?): ToolResult {
        val asked = turn
        val players = musicApps(ctx)
        val target = if (app != null) named(ctx, app) ?: return ToolResult.error(tr("application de musique introuvable sur le téléphone", "music app not found on the phone"))
            else players.firstOrNull { it.pkg == nav.value.music }
                ?: players.singleOrNull()
        if (search == null && app == null) return ToolResult.ok(tr("la musique reprend", "the music resumes")) {
            main.postDelayed({ if (!am.isMusicActive) { if (target != null) startPlayer(ctx, target, null, asked) else key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY) } }, 1000)
        }
        if (target == null) return ToolResult.error(tr("aucune application de musique choisie : la choisir dans l'appli Bolt, Réglages, Actions par la voix", "no music app chosen: choose one in the Bolt app, Settings, Voice actions"))
        return ToolResult.ok(tr("la musique demandée se lance", "the requested music is starting")) { main.postDelayed({ startPlayer(ctx, target, search, asked) }, 600) }
    }

    /**
     * Commande l'appli sans l'afficher, comme le ferait une voiture : cela marche téléphone verrouillé.
     * Si elle refuse ou ne démarre pas en 8 s, on l'ouvre à l'écran, sauf si la personne a repris la parole depuis
     * [asked] ou si quelque chose parle : la musique est alors en pause à cause de nous (constaté le 31/12).
     */
    private fun startPlayer(ctx: Context, a: App, search: String?, asked: Int) {
        var over = false
        fun screen(why: String) {
            if (over) return
            over = true
            if (turn != asked || Controls.busy()) { BoltEngine.log(tr("ACTION : ${a.pkg}, $why, mais écoute ou annonce entre-temps : rien à l'écran", "ACTION: ${a.pkg}, $why, but listening or speaking meanwhile: nothing shown")); return }
            BoltEngine.log(tr("ACTION : ${a.pkg}, $why", "ACTION: ${a.pkg}, $why"))
            showPlayer(ctx, a, search)
        }
        fun command(c: MediaController) {
            val actions = c.playbackState?.actions ?: 0L
            BoltEngine.log(tr("ACTION : ${if (search == null) "lecture" else "recherche"} dans ${a.pkg}, commandes ${java.lang.Long.toHexString(actions)}", "ACTION: ${if (search == null) "play" else "search"} in ${a.pkg}, commands ${java.lang.Long.toHexString(actions)}"))
            if (search != null) c.transportControls.playFromSearch(search, Bundle()) else c.transportControls.play()
            main.postDelayed({
                val st = c.playbackState?.state
                if (st in listOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING)) { over = true; BoltEngine.log(tr("ACTION : ${a.pkg} joue", "ACTION: ${a.pkg} is playing")) }
                else screen(tr("pas de lecture (état $st)", "not playing (state $st)"))
            }, 8000)
        }
        val service = ctx.packageManager.queryIntentServices(Intent(BROWSER).setPackage(a.pkg), 0).firstOrNull()?.serviceInfo
            ?: return screen(tr("aucun service de lecture", "no playback service"))
        var browser: MediaBrowser? = null
        var answered = false
        browser = MediaBrowser(ctx, ComponentName(service.packageName, service.name), object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() {
                if (over) return
                answered = true
                browser?.let { command(MediaController(ctx, it.sessionToken)) }
            }
            override fun onConnectionFailed() { answered = true; screen(tr("connexion refusée par l'appli", "connection refused by the app")) }
        }, null)
        try { browser.connect() } catch (e: RuntimeException) { return screen(tr("connexion impossible, ${e.javaClass.simpleName}", "cannot connect, ${e.javaClass.simpleName}")) }
        main.postDelayed({ if (!answered) screen(tr("aucune réponse de l'appli", "no answer from the app")) }, 5000)
        // Relâché une fois la lecture installée, sinon l'appli resterait retenue en mémoire
        main.postDelayed({ try { browser.disconnect() } catch (_: RuntimeException) {} }, 20_000)
    }

    private fun showPlayer(ctx: Context, a: App, search: String?) {
        if (!canOpen(ctx)) return Speaker.say(tr("${a.name} ne démarre pas, et je n'ai pas l'autorisation de l'ouvrir.", "${a.name} won't start, and I'm not allowed to open it."))
        val find = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).setPackage(a.pkg)
            .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*").putExtra(SearchManager.QUERY, search ?: "")
        if (search != null && ctx.packageManager.queryIntentActivities(find, 0).isNotEmpty()) return open(ctx, find, a.name)
        val i = ctx.packageManager.getLaunchIntentForPackage(a.pkg)?.setPackage(a.pkg) ?: return
        open(ctx, i, a.name)
        if (!ctx.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
            Speaker.say(if (search != null) tr("${a.name} n'accepte pas la recherche. Je l'ouvre.", "${a.name} doesn't accept searches. Opening it.") else tr("J'ouvre ${a.name}, lance la lecture à l'écran.", "Opening ${a.name}. Start playback on the screen."))
    }

    // ---- appels ----

    internal fun contacts(ctx: Context): List<Contact> {
        val l = LinkedHashMap<Long, Pair<String, ArrayList<ContactPhone>>>()
        ctx.contentResolver.query(Phone.CONTENT_URI, arrayOf(Phone.CONTACT_ID, Phone.DISPLAY_NAME, Phone.NUMBER, Phone.TYPE, Phone.IS_SUPER_PRIMARY), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                val number = c.getString(2)?.takeIf { it.isNotBlank() } ?: continue
                val type = when (c.getInt(3)) {
                    Phone.TYPE_MOBILE -> "mobile"
                    Phone.TYPE_HOME -> "home"
                    Phone.TYPE_WORK, Phone.TYPE_WORK_MOBILE, Phone.TYPE_COMPANY_MAIN -> "work"
                    else -> null
                }
                l.getOrPut(c.getLong(0)) { name to ArrayList() }.second.add(ContactPhone(number, type, c.getInt(4) != 0))
            }
        }
        return l.values.map { Contact(it.first, it.second) }
    }

    private fun label(type: String) = when (type) { "home" -> tr("maison", "home"); "work" -> tr("travail", "work"); else -> "mobile" }

    /** Les noms trouvés dans le répertoire sont dits par la synthèse vocale du téléphone, jamais transmis à Gemini. */
    internal fun call(ctx: Context, name: String?, type: String?): ToolResult {
        if (name == null) return ToolResult.error(tr("nom du contact manquant", "contact name missing"))
        if (!canCall(ctx)) return ToolResult.error(denied)
        val all = contacts(ctx)
        return when (val r = ContactMatch.find(name, all)) {
            is ContactMatch.None -> ToolResult.error(tr("aucun contact ne porte ce nom", "no contact has that name"))
            is ContactMatch.Several -> ToolResult.ok(tr("plusieurs contacts portent ce nom ; le téléphone va les lire. Dis seulement qu'il y en a plusieurs.", "several contacts have that name; the phone will read them out. Only say that there are several.")) {
                Speaker.say(tr("J'ai trouvé ", "I found ") + r.names.take(4).joinToString(", ") + (if (r.names.size > 4) tr(", et ${r.names.size - 4} autres", ", and ${r.names.size - 4} more") else "") + tr(". Redemande avec le nom complet.", ". Ask again with the full name."))
            }
            is ContactMatch.Close -> ToolResult.ok(tr("aucun nom identique ; le téléphone va proposer un nom proche. Dis seulement que tu n'as pas trouvé ce nom exact.", "no exact match; the phone will suggest a similar name. Only say that you did not find that exact name.")) {
                Speaker.say(tr("Le plus proche est ", "The closest is ") + r.names.take(2).joinToString(tr(", ou ", ", or ")) + tr(". Redemande avec ce nom.", ". Ask again with that name."))
            }
            is ContactMatch.One -> {
                val p = ContactMatch.phone(r.contact, type) ?: return ToolResult.error(tr("ce contact n'a pas de numéro « $type »", "this contact has no “$type” number"))
                ToolResult.ok(tr("l'appel part après ta réponse ; le téléphone annonce lui-même le contact", "the call starts after your answer; the phone announces the contact itself")) {
                    // Annonce coupée d'un appui sur le Bolt : l'appel ne part pas
                    Speaker.say(tr("J'appelle ${r.contact.name}", "Calling ${r.contact.name}") + (p.type?.let { ", " + label(it) } ?: "") + ".") { main.post { dial(ctx, p.number) } }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun dial(ctx: Context, number: String) {
        try {
            ctx.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", number, null), Bundle())
            BoltEngine.log(tr("ACTION : appel lancé", "ACTION: call started"))
        } catch (e: RuntimeException) {
            BoltEngine.log(tr("ERR ACTION : appel refusé, ${e.javaClass.simpleName}", "ERR ACTION: call refused, ${e.javaClass.simpleName}"))
            Speaker.say(tr("Le téléphone a refusé l'appel.", "The phone refused the call."))
        }
    }
}

/** Écran transparent : allume l'écran, demande le déverrouillage si besoin, puis ouvre l'appli demandée. */
class LaunchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        shown = true
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        // Demandé trop tôt, écran encore éteint, le déverrouillage est aussitôt annulé (constaté le 26/12)
        window.decorView.postDelayed({ if (!isFinishing) unlock() }, if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) 600 else 0)
    }

    private fun unlock() {
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked) return go()
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = go()
            override fun onDismissCancelled() { BoltEngine.log(tr("ACTION : en attente du déverrouillage", "ACTION: waiting for the phone to be unlocked")); finish() }
            override fun onDismissError() { finish() }      // la demande reste en attente du déverrouillage
        })
    }

    private fun go() {
        val i = pending; pending = null
        if (i != null) try { startActivity(i) }
            catch (e: ActivityNotFoundException) { BoltEngine.log(tr("ERR ACTION : ${i.`package`} ne répond pas à cette demande", "ERR ACTION: ${i.`package`} does not handle this request")) }
            catch (e: SecurityException) { BoltEngine.log(tr("ERR ACTION : ouverture refusée", "ERR ACTION: opening refused")) }
        finish()
    }

    companion object {
        /** Tenu en mémoire et non passé en paramètre : aucune autre appli ne peut y glisser sa propre demande. */
        @Volatile var pending: Intent? = null
        @Volatile var shown = false
    }
}
