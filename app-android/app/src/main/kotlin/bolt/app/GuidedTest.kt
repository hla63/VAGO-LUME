package bolt.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.PowerManager
import bolt.core.BoltEvents
import bolt.core.Handshake
import bolt.core.Led
import bolt.core.TestReport
import bolt.core.TestResult
import bolt.core.TestStep
import bolt.core.Verdict
import bolt.core.VoiceMeter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ce que l'écran du test affiche. */
data class TestView(
    /** Null : bilan. */
    val step: TestStep?,
    val text: String = "",
    val hint: String = "",
    val choices: List<String> = emptyList(),
    /** Résultat de l'étape, affiché avant de passer à la suite. */
    val result: TestResult? = null,
    val listening: Boolean = false,
    val results: Map<TestStep, TestResult> = emptyMap(),
    /** Change à chaque question : une réponse tardive à la précédente est ignorée. */
    val id: Int = 0
)

/** Une autorisation ou un réglage du téléphone. [ok] est null quand Android ne permet pas de le lire. */
data class PhoneCheck(val kind: Kind, val ok: Boolean?) {
    enum class Kind(val label: String) {
        BLUETOOTH("Appareils à proximité"), NOTIFY("Notifications de l'appli"),
        BATTERY("Batterie sans restriction"),
        GOOGLE("Appli Google sans « Appareils à proximité »")
    }
}

/**
 * Test guidé : une étape à la fois, puis un bilan à partager. Pendant le test, la voix et les gestes du Bolt arrivent ici
 * et non à Gemini, sauf à la dernière étape. Aucun réglage du Bolt n'est écrit.
 */
object GuidedTest {
    const val GOOGLE_APP = "com.google.android.googlequicksearchbox"

    val state = MutableStateFlow<TestView?>(null)
    /** Vrai tant que le test garde la voix, les gestes et les voyants pour lui. */
    val hold = MutableStateFlow(false)
    val level = MutableStateFlow(0f)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private val meter = VoiceMeter()
    private val gestures = Channel<BoltEvents.Kind>(Channel.UNLIMITED)
    private val answers = Channel<Pair<Int, Int>>(Channel.UNLIMITED)
    private val skips = Channel<Unit>(Channel.CONFLATED)
    private val results = LinkedHashMap<TestStep, TestResult>()
    private var nextId = 0
    private var firstLine = 0L
    private var focus: AudioFocusRequest? = null

    // ---- appelé par l'écran, sur le fil principal ----

    internal fun start(ctx: Context, opts: ConnectOptions) {
        if (state.value != null) return
        val app = ctx.applicationContext
        val previous = job
        results.clear()
        state.value = TestView(TestStep.PERMISSIONS)
        job = scope.launch {
            previous?.join()
            val muted = Controls.muted.value
            firstLine = BoltEngine.logLines.value.lastOrNull()?.let { it.id + 1 } ?: 0
            BoltEngine.log("TEST GUIDÉ : début")
            Controls.stopAll()
            grab(app)
            try {
                for (step in TestStep.entries) runStep(app, opts, step)
                finish()
            } finally {
                release(app)
                if (muted) Controls.setMuted(true)
            }
        }
    }

    fun answer(id: Int, choice: Int) { answers.trySend(id to choice) }
    fun skip() { skips.trySend(Unit) }

    /** Pendant le test : l'arrête et montre le bilan de ce qui a été fait. Sur le bilan : ferme l'écran. */
    fun quit() {
        val v = state.value ?: return
        job?.cancel()
        if (v.step == null || results.isEmpty()) state.value = null else finish()
    }

    /** Geste reçu du Bolt pendant le test. */
    fun gesture(k: BoltEvents.Kind) { gestures.trySend(k) }

    fun summaryText(ctx: Context) = text(ctx, emptyList())

    /** Bilan suivi du journal écrit pendant le test. */
    fun export(ctx: Context): File {
        val dir = File(ctx.filesDir, "bolt").apply { mkdirs() }
        val f = File(dir, "bilan_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".txt")
        f.writeText(text(ctx, BoltEngine.logLines.value.filter { it.id >= firstLine }.map { it.text }))
        return f
    }

    private fun text(ctx: Context, log: List<String>): String {
        val p = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return TestReport.text(SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.FRANCE).format(Date()),
            "Appli ${p.versionName}, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}", results, log)
    }

    // ---- déroulement ----

    private fun grab(ctx: Context) {
        while (gestures.tryReceive().isSuccess) { /* vide la file */ }
        meter.reset()
        BoltEngine.testSink = meter
        hold.value = true
        // Avec un écouteur, cette demande est distincte de celles de Speaker et de Gemini : la musique reste en pause entre deux étapes
        val f = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(speech).setOnAudioFocusChangeListener { }.build()
        focus = f
        ctx.getSystemService(AudioManager::class.java).requestAudioFocus(f)
    }

    private fun release(ctx: Context) {
        BoltEngine.testSink = null
        hold.value = false
        level.value = 0f
        focus?.let { ctx.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }
        focus = null
    }

    private fun finish() {
        BoltEngine.log("TEST GUIDÉ : fin, ${TestReport.summary(results)}")
        state.value = TestView(null, results = results.toMap(), id = ++nextId)
    }

    private suspend fun runStep(ctx: Context, opts: ConnectOptions, step: TestStep) {
        while (true) {
            while (skips.tryReceive().isSuccess) { /* un « Passer » de l'étape précédente ne compte pas */ }
            val r = attempt(ctx, opts, step)
            results[step] = r
            BoltEngine.log("TEST " + TestReport.line(step, r))
            if (r.verdict == Verdict.SKIPPED || step == TestStep.PERMISSIONS) return
            if (r.verdict == Verdict.OK) { show(TestView(step, result = r)); delay(1200); return }
            if (ask(TestView(step, result = r, choices = listOf("Continuer", "Réessayer"))) == 0) return
        }
    }

    /** Une tentative, interrompue par « Passer » ou par la perte de la liaison. */
    private suspend fun attempt(ctx: Context, opts: ConnectOptions, step: TestStep): TestResult = coroutineScope {
        val work = async {
            if (step.needsBolt && !BoltEngine.state.value.voiceUp) {
                if (BoltEngine.state.value.running) show(TestView(step, "Le Bolt s'est déconnecté. J'attends qu'il revienne…"))
                withTimeoutOrNull(25_000) { BoltEngine.state.first { it.voiceUp && it.answered || !it.running } }
                if (!BoltEngine.state.value.voiceUp) return@async TestResult(Verdict.SKIPPED, "Bolt non connecté")
            }
            perform(ctx, opts, step)
        }
        val lost = launch {
            if (!step.needsBolt) kotlinx.coroutines.awaitCancellation()
            BoltEngine.state.first { it.voiceUp }
            BoltEngine.state.first { !it.voiceUp }
        }
        val r = select<TestResult> {
            work.onAwait { it }
            skips.onReceive { TestResult(Verdict.SKIPPED) }
            lost.onJoin { TestResult(Verdict.FAIL, "la liaison avec le Bolt a été perdue pendant l'étape") }
        }
        work.cancelAndJoin(); lost.cancelAndJoin()
        r
    }

    private fun show(v: TestView): Int { val id = ++nextId; state.value = v.copy(id = id, results = results.toMap()); return id }

    private suspend fun ask(v: TestView): Int {
        val id = show(v)
        while (true) { val (q, c) = answers.receive(); if (q == id) return c }
    }

    /** Pose la question, et recommence [play] tant que le dernier choix (« Rejouer ») est touché. */
    private suspend fun playAndAsk(playing: TestView, question: TestView, play: suspend () -> Unit): Int {
        while (true) {
            show(playing)
            play()
            val c = ask(question)
            if (c != question.choices.size - 1) return c
        }
    }

    private suspend fun perform(ctx: Context, opts: ConnectOptions, step: TestStep): TestResult = when (step) {
        TestStep.PERMISSIONS -> permissions(ctx)
        TestStep.CONNECTION -> connection(ctx, opts)
        TestStep.PROFILES -> profiles(ctx)
        TestStep.MIC -> mic(ctx)
        TestStep.HOTWORD -> hotword()
        TestStep.SHORT -> button(step, BoltEvents.Kind.SHORT, "Appuie une fois, brièvement, sur le bouton du Bolt.")
        TestStep.DOUBLE -> button(step, BoltEvents.Kind.DOUBLE, "Appuie deux fois de suite, rapidement.")
        TestStep.LONG -> button(step, BoltEvents.Kind.LONG, "Maintiens le bouton environ une seconde, puis relâche.",
            "Ne le garde pas enfoncé plus longtemps : un appui de 12 secondes réinitialise le Bolt.")
        TestStep.PHONE_SOUND -> phoneSound(ctx)
        TestStep.BOLT_SOUND -> boltSounds()
        TestStep.LEDS -> leds()
        TestStep.GEMINI -> gemini(ctx)
    }

    // ---- étapes ----

    fun checks(ctx: Context): List<PhoneCheck> {
        fun has(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        val pm = ctx.packageManager
        return listOfNotNull(
            PhoneCheck(PhoneCheck.Kind.BLUETOOTH, BoltEngine.hasConnectPermission(ctx)),
            if (Build.VERSION.SDK_INT >= 33) PhoneCheck(PhoneCheck.Kind.NOTIFY, has(Manifest.permission.POST_NOTIFICATIONS)) else null,
            // Le réglage de batterie propre au fabricant n'est peut-être pas visible ici : une réponse négative ne prouve rien
            PhoneCheck(PhoneCheck.Kind.BATTERY, if (ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)) true else null),
            try {
                pm.getPackageInfo(GOOGLE_APP, 0)
                PhoneCheck(PhoneCheck.Kind.GOOGLE, pm.checkPermission(Manifest.permission.BLUETOOTH_CONNECT, GOOGLE_APP) != PackageManager.PERMISSION_GRANTED)
            } catch (_: PackageManager.NameNotFoundException) { null }
        )
    }

    private suspend fun permissions(ctx: Context): TestResult {
        ask(TestView(TestStep.PERMISSIONS, "Voici ce que le téléphone autorise. Touche une ligne pour la corriger, puis continue.",
            "Si ton téléphone a un réglage « Démarrage automatique », l'appli ne peut pas le lire : vérifie-le à la main.", listOf("Continuer")))
        val l = checks(ctx)
        val missing = l.filter { it.ok == false }; val unknown = l.filter { it.ok == null }
        val d = listOfNotNull(
            missing.joinToString { it.kind.label }.takeIf { it.isNotEmpty() }?.let { "manque : $it" },
            unknown.joinToString { it.kind.label }.takeIf { it.isNotEmpty() }?.let { "non confirmé : $it" }).joinToString(" ; ")
        return TestResult(if (missing.any { it.kind == PhoneCheck.Kind.BLUETOOTH }) Verdict.FAIL else if (missing.isNotEmpty()) Verdict.WARN else Verdict.OK, d)
    }

    private fun adapter(ctx: Context): BluetoothAdapter? = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    private suspend fun connection(ctx: Context, opts: ConnectOptions): TestResult {
        val t0 = System.nanoTime()
        val already = BoltEngine.state.value.running
        if (!already) {
            if (!BoltEngine.hasConnectPermission(ctx)) return TestResult(Verdict.FAIL, "autorisation « Appareils à proximité » manquante")
            if (adapter(ctx)?.isEnabled != true) return TestResult(Verdict.FAIL, "Bluetooth coupé sur le téléphone")
            if (opts.address == null) return TestResult(Verdict.FAIL, "aucun Bolt choisi : quitte le test et choisis-le dans Réglages, Connexion")
            show(TestView(TestStep.CONNECTION, "Mets le contact. Je me connecte au Bolt…", "Cela peut prendre une minute."))
            connect(ctx, opts.copy(handshake = true, voice = true))
            withTimeoutOrNull(5000) { BoltEngine.state.first { it.running } } ?: return TestResult(Verdict.FAIL, "la connexion n'a pas démarré, voir le journal")
        } else show(TestView(TestStep.CONNECTION, "Je vérifie la connexion…"))
        val s = withTimeoutOrNull(60_000) { BoltEngine.state.first { it.voiceUp && it.answered || !it.running } }
        return when {
            s == null -> TestResult(Verdict.FAIL, "pas de réponse du Bolt en 60 s (contrôle ${BoltEngine.state.value.controlUp.word()}, voix ${BoltEngine.state.value.voiceUp.word()})")
            !s.running -> TestResult(Verdict.FAIL, s.status)
            already -> TestResult(Verdict.OK, "déjà connecté")
            else -> TestResult(Verdict.OK, "en %.1f s".format(Locale.FRANCE, (System.nanoTime() - t0) / 1e9))
        }
    }

    private fun Boolean.word() = if (this) "oui" else "non"

    @SuppressLint("MissingPermission")
    private suspend fun profiles(ctx: Context): TestResult {
        show(TestView(TestStep.PROFILES, "Je lis les réglages du Bolt…", "Lecture seule, rien n'est modifié."))
        BoltEngine.sendRaw(false, BoltEvents.READ_AUDIO_PROFILES)
        val s = withTimeoutOrNull(5000) { BoltEngine.state.first { it.a2dp != null && it.handsFree != null } }
            ?: return TestResult(Verdict.FAIL, "le Bolt n'a pas répondu à la lecture")
        fun up(p: Int) = try { adapter(ctx)?.getProfileConnectionState(p) == BluetoothProfile.STATE_CONNECTED } catch (_: SecurityException) { false }
        val music = up(BluetoothProfile.A2DP); val calls = up(BluetoothProfile.HEADSET)
        val d = "dans le Bolt : musique ${s.a2dp!!.word()}, appels ${s.handsFree!!.word()} ; connectés au téléphone : musique ${music.word()}, appels ${calls.word()}"
        return when {
            !s.a2dp || !s.handsFree -> TestResult(Verdict.FAIL, "$d. À activer dans Développement, Diagnostic, Outils avancés")
            !music || !calls -> TestResult(Verdict.WARN, "$d. Regarde les options du Bolt dans les réglages Bluetooth d'Android")
            else -> TestResult(Verdict.OK, d)
        }
    }

    private fun closeMic() { if (BoltEngine.state.value.voiceUp) BoltEngine.sendRaw(false, Handshake.MIC_STOP) }

    /** Ferme le micro et attend la fin du flux. */
    private suspend fun micClosed(): Boolean {
        closeMic()
        return withTimeoutOrNull(4000) { BoltEngine.state.first { !it.streaming } } != null
    }

    private suspend fun mic(ctx: Context): TestResult {
        meter.reset()
        try {
            show(TestView(TestStep.MIC, "J'ouvre le micro du Bolt…"))
            BoltEngine.sendRaw(false, Handshake.MIC_START)
            withTimeoutOrNull(4000) { BoltEngine.state.first { it.streaming } } ?: return TestResult(Verdict.FAIL, "le Bolt n'a pas ouvert son micro")
            for (left in 6 downTo 1) {
                show(TestView(TestStep.MIC, "Compte à voix haute jusqu'à cinq, assis à ta place, puis tais-toi.", "Encore $left s. Le son reste dans le téléphone.", listening = true))
                repeat(10) { level.value = meter.live; delay(100) }
            }
        } finally { level.value = 0f; closeMic() }
        val closed = withTimeoutOrNull(4000) { BoltEngine.state.first { !it.streaming } } != null
        val r = VoiceMeter.judge(meter.level())
        if (r.verdict == Verdict.FAIL) return r
        val (pcm, rate) = meter.recording()
        var played = true
        val c = playAndAsk(TestView(TestStep.MIC, "Écoute ce que le Bolt a entendu…"),
            TestView(TestStep.MIC, "T'es-tu entendu ?", choices = listOf("Oui, clairement", "Oui, mais mal", "Non, rien", "Réécouter"))) { played = play(pcm, rate) }
        meter.reset()
        if (!played) return TestResult(Verdict.WARN, "${r.detail} ; réécoute impossible sur ce téléphone")
        val v = if (c != 0 || !closed) Verdict.WARN else r.verdict
        return TestResult(v, listOfNotNull(r.detail, listOf("réécoute claire", "réécoute mauvaise", "réécoute inaudible, volume ${volume(ctx)} %")[c],
            if (closed) null else "le micro ne s'est pas refermé").joinToString(" ; "))
    }

    private suspend fun hotword(): TestResult {
        if (!micClosed()) return TestResult(Verdict.FAIL, "le micro est resté ouvert avant l'essai")
        meter.reset()
        try {
            if (waitFor(TestView(TestStep.HOTWORD, "Dis « OK Google », puis plus rien.", "Le Bolt le reconnaît lui-même."), BoltEvents.Kind.HOTWORD) != null)
                return TestResult(Verdict.FAIL, "mot-clé non reconnu en 25 s")
            val voice = withTimeoutOrNull(3000) { while (!meter.started) delay(50) } != null
            return if (voice) TestResult(Verdict.OK) else TestResult(Verdict.WARN, "mot-clé reconnu, mais le micro ne s'est pas ouvert")
        } finally { closeMic() }
    }

    private suspend fun button(step: TestStep, k: BoltEvents.Kind, text: String, hint: String = ""): TestResult {
        val others = waitFor(TestView(step, text, hint), k) ?: return TestResult(Verdict.OK)
        return TestResult(Verdict.FAIL, "geste non reçu en 25 s" + if (others.isEmpty()) "" else ", reçu à la place : ${others.joinToString()}")
    }

    /** Null si [k] est arrivé à temps ; sinon ce qui est arrivé à la place. */
    private suspend fun waitFor(v: TestView, k: BoltEvents.Kind): Set<String>? {
        while (gestures.tryReceive().isSuccess) { /* gestes d'avant la consigne */ }
        show(v)
        val others = LinkedHashSet<String>()
        val ok = withTimeoutOrNull(25_000) {
            while (true) {
                val g = gestures.receive()
                if (g == k) break
                if (g == BoltEvents.Kind.HOTWORD) closeMic()
                if (g == BoltEvents.Kind.PRESS) continue        // annonce de chaque appui, avant le geste lui-même
                val what = g.label.removePrefix("bouton : ")
                others.add(what)
                show(v.copy(hint = listOf("Reçu : $what. Essaie encore.", v.hint).filter { it.isNotEmpty() }.joinToString("\n")))
            }
            true
        }
        return if (ok == true) null else others
    }

    private fun volume(ctx: Context): Int {
        val am = ctx.getSystemService(AudioManager::class.java)
        return am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / maxOf(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
    }

    private val speech = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    /** Sortie choisie par Android pour la musique. Le type seulement, jamais le nom de l'appareil. */
    private fun route(ctx: Context): String {
        if (Build.VERSION.SDK_INT < 33) return "inconnue"
        return ctx.getSystemService(AudioManager::class.java).getAudioDevicesForAttributes(speech).joinToString { when (it.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "haut-parleur du téléphone"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET -> "prise du téléphone"
            else -> "type ${it.type}"
        } }.ifEmpty { "inconnue" }
    }

    private suspend fun phoneSound(ctx: Context): TestResult {
        var spoke = true; var out = ""
        val q = TestView(TestStep.PHONE_SOUND, "D'où venait la voix ?", choices = listOf("De la voiture", "Du téléphone", "Rien entendu", "Rejouer"))
        val c = try {
            playAndAsk(TestView(TestStep.PHONE_SOUND, "Le téléphone parle…", "Monte le volume du téléphone et de la voiture si besoin."), q) {
                Speaker.say("Test du son. Tu dois m'entendre dans les haut-parleurs de la voiture.")
                spoke = Speaker.speaking.value
                out = route(ctx)
                withTimeoutOrNull(20_000) { Speaker.speaking.first { !it } }
            }
        } finally { Speaker.stop() }
        val d = "sortie : $out, volume ${volume(ctx)} %"
        return when {
            !spoke -> TestResult(Verdict.FAIL, "synthèse vocale indisponible sur le téléphone")
            c == 0 -> TestResult(Verdict.OK, d)
            c == 1 -> TestResult(Verdict.FAIL, "entendu sur le téléphone, pas dans la voiture ; $d")
            else -> TestResult(Verdict.FAIL, "rien entendu ; $d")
        }
    }

    private suspend fun boltSounds(): TestResult {
        val names = listOf("son d'écoute" to BoltEvents.SOUND_START, "son de fin" to BoltEvents.SOUND_END)
        val heard = names.mapIndexed { i, (name, message) ->
            playAndAsk(TestView(TestStep.BOLT_SOUND, "Le Bolt joue un son…"),
                TestView(TestStep.BOLT_SOUND, "As-tu entendu un petit son ?", "Son ${i + 1} sur ${names.size} : $name", listOf("Oui", "Non", "Rejouer"))) {
                BoltEngine.sendRaw(false, message); delay(1500)
            } == 0
        }
        val d = names.indices.joinToString { "${names[it].first} ${if (heard[it]) "entendu" else "non entendu"}" }
        return TestResult(if (heard.all { it }) Verdict.OK else if (heard.any { it }) Verdict.WARN else Verdict.FAIL, d)
    }

    private suspend fun leds(): TestResult = coroutineScope {
        val all = listOf(
            Triple(Led.LISTENING, "écoute", "Des impulsions blanches ?"),
            Triple(Led.THINKING, "réflexion", "Une lumière blanche tamisée qui tourne ?"),
            Triple(Led.SPEAKING, "réponse", "Des impulsions blanches lentes ?"),
            Triple(Led.ERROR, "erreur", "Un clignotement blanc ?"),
            Triple(Led.MUTED, "micro coupé", "Un orange tamisé, fixe ?"),
            Triple(Led.OFF, "éteint", "Plus aucune lumière ?"))
        val seen = ArrayList<Pair<String, Int>>()
        try {
            for ((i, t) in all.withIndex()) {
                val (led, name, question) = t
                val light = launch {
                    BoltEngine.sendRaw(false, led.message)
                    val every = led.repeatMs
                    while (every > 0 && isActive) { delay(every); BoltEngine.sendRaw(false, led.message) }
                }
                val c = ask(TestView(TestStep.LEDS, question, "Regarde l'anneau du Bolt. Voyant ${i + 1} sur ${all.size}.", listOf("Oui", "Autre chose", if (led == Led.OFF) "Encore allumé" else "Rien")))
                light.cancelAndJoin()
                seen.add(name to c)
            }
        } finally { if (BoltEngine.state.value.voiceUp) BoltEngine.sendRaw(false, Led.OFF.message) }
        val wrong = seen.filter { it.second != 0 }
        val d = if (wrong.isEmpty()) "les ${seen.size} comme prévu" else wrong.joinToString { (n, c) -> "$n : ${if (c == 1) "différent" else if (n == "éteint") "encore allumé" else "rien"}" }
        TestResult(if (wrong.isEmpty()) Verdict.OK else if (wrong.size == seen.size) Verdict.FAIL else Verdict.WARN, d)
    }

    /** Dernière étape : le Bolt retrouve son fonctionnement normal. Ni la question ni la réponse ne vont dans le bilan. */
    private suspend fun gemini(ctx: Context): TestResult {
        if (!micClosed()) return TestResult(Verdict.FAIL, "le micro est resté ouvert avant l'essai")
        release(ctx)
        val g = Gemini.settings.value
        if (!g.enabled || !g.hasKey) return TestResult(Verdict.SKIPPED, "Gemini n'est pas activé")
        if (Controls.muted.value) Controls.setMuted(false)
        try {
            show(TestView(TestStep.GEMINI, "Dis « OK Google », puis « quelle heure est-il ? ».", "Cette fois, ta voix est envoyée à Google, comme d'habitude."))
            // La nouvelle question efface l'échange précédent
            withTimeoutOrNull(30_000) { BoltEngine.state.first { it.streaming }; Gemini.state.first { it.busy && it.said.isEmpty() } }
                ?: return TestResult(Verdict.FAIL, "aucune question reçue en 30 s")
            val t0 = System.nanoTime()
            show(TestView(TestStep.GEMINI, "Question en cours, attends la réponse…"))
            val s = withTimeoutOrNull(45_000) { Gemini.state.first { it.error || it.said.isNotBlank() } }
                ?: return TestResult(Verdict.FAIL, "pas de réponse en 45 s")
            if (s.error) return TestResult(Verdict.FAIL, s.status)
            val d = "réponse commencée %.1f s après l'ouverture du micro".format(Locale.FRANCE, (System.nanoTime() - t0) / 1e9)
            withTimeoutOrNull(40_000) { Gemini.state.first { !it.busy }; Gemini.speaking.first { !it } }
            val c = ask(TestView(TestStep.GEMINI, "As-tu entendu la bonne heure dans la voiture ?", choices = listOf("Oui", "Réponse fausse ou coupée", "Rien entendu")))
            return TestResult(if (c == 0) Verdict.OK else if (c == 1) Verdict.WARN else Verdict.FAIL, listOf(d, "$d ; réponse fausse ou coupée", "$d ; rien entendu")[c])
        } finally { if (BoltEngine.state.value.streaming || Gemini.state.value.busy || Gemini.speaking.value) Controls.stopAll() }
    }

    /** Faux si Android a refusé de jouer le son. */
    private suspend fun play(pcm: ShortArray, rate: Int): Boolean {
        val t = try {
            AudioTrack.Builder().setAudioAttributes(speech)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build()
        } catch (e: RuntimeException) { BoltEngine.log("ERR réécoute : ${e.javaClass.simpleName}"); return false }
        return try {
            t.write(pcm, 0, pcm.size)
            t.play()
            delay(pcm.size * 1000L / rate + 500)        // un casque Bluetooth joue avec un peu de retard
            true
        } catch (e: IllegalStateException) { BoltEngine.log("ERR réécoute : ${e.message}"); false
        } finally { t.release() }
    }
}
