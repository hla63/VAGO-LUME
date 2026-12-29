package bolt.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import bolt.core.BoltEvents
import bolt.core.BoltMessage
import bolt.core.BoltProtocol
import bolt.core.BoltUptime
import bolt.core.Handshake
import bolt.core.Hex
import bolt.core.RawGuard
import bolt.core.StreamingWav
import bolt.core.VoiceParams
import bolt.core.VoiceSink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

data class Options(
    val sendHandshake: Boolean = true,      // false = mode « observation seule »
    val openVoiceChannel: Boolean = true,
    val autoReconnect: Boolean = true,
    val record: Boolean = true,
    /** Attente avant le premier essai : laisse Android connecter d'abord la musique et les appels. */
    val firstDelayMs: Long = 0,
    /** Durée d'insistance après une perte de liaison. */
    val giveUpMs: Long = 30 * 60_000L
)

/** Ligne du journal ; [id] ne change pas quand les plus anciennes sont retirées. */
data class LogLine(val id: Long, val text: String)

data class UiState(
    val status: String = "Déconnecté",
    val running: Boolean = false,
    val controlUp: Boolean = false,
    val voiceUp: Boolean = false,
    /** Le Bolt a répondu à la poignée de main. */
    val answered: Boolean = false,
    /** Faux si la connexion en cours a été lancée sans le canal voix. */
    val wantVoice: Boolean = true,
    val streaming: Boolean = false,
    val audioFrames: Long = 0,
    val lastWav: String? = null,
    /** Réglages lus dans le Bolt pendant cette connexion ; null tant qu'il n'a pas répondu à la lecture. */
    val a2dp: Boolean? = null,
    val handsFree: Boolean? = null
)

/**
 * Moteur de connexion (singleton) : deux sockets RFCOMM (contrôle + voix) ouverts par UUID de service.
 * Il vit dans le processus ; [BoltService] le garde au premier plan.
 */
object BoltEngine {
    val state = MutableStateFlow(UiState())
    val logLines = MutableStateFlow<List<LogLine>>(emptyList())

    /** Reçoit la voix du Bolt ; branché par [Gemini]. */
    @Volatile var externalSink: VoiceSink? = null

    /** Pendant le test guidé : reçoit la voix à la place de [externalSink], et rien n'est enregistré. */
    @Volatile var testSink: VoiceSink? = null

    /** Gestes du bouton. Appelée sur le fil de lecture : ne doit pas bloquer. */
    @Volatile var onGesture: ((BoltEvents.Kind) -> Unit)? = null

    /** Renvoie faux pour ignorer un flux de voix (micro coupé) : ni enregistré, ni transmis. */
    @Volatile var acceptVoice: (VoiceParams) -> Boolean = { true }

    private val lines = ArrayDeque<LogLine>()
    private var lineId = 0L
    private val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.FRANCE)
    private val CONTROL = UUID.fromString(Handshake.CONTROL_UUID)
    private val VOICE = UUID.fromString(Handshake.VOICE_UUID)

    @Volatile private var conn: Connection? = null

    /** Gardé d'une connexion à l'autre : un redémarrage du Bolt coupe toujours la liaison. */
    private val uptime = BoltUptime()

    fun log(s: String) {
        synchronized(lines) {
            lines.addLast(LogLine(lineId++, clock.format(Date()) + "  " + s))
            while (lines.size > 3000) lines.removeFirst()
            logLines.value = lines.toList()
        }
    }

    fun clearLog() = synchronized(lines) { lines.clear(); logLines.value = emptyList() }

    fun exportLog(ctx: Context): File {
        val dir = File(ctx.filesDir, "bolt").apply { mkdirs() }
        val f = File(dir, "journal_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".txt")
        f.writeText(synchronized(lines) { lines.joinToString("\n") { it.text } } + "\n")
        return f
    }

    private fun files(ctx: Context) = File(ctx.filesDir, "bolt").listFiles().orEmpty()

    /** Sons et journaux gardés dans le téléphone : nombre et taille en octets. */
    fun stored(ctx: Context): Pair<Int, Long> = files(ctx).let { l -> l.size to l.sumOf { it.length() } }

    /** Efface ces fichiers, sauf pendant une écoute. À appeler seulement après confirmation. */
    fun deleteStored(ctx: Context) {
        if (state.value.streaming) { log("Fichiers non supprimés : écoute en cours"); return }
        val n = files(ctx).count { it.delete() }
        state.update { it.copy(lastWav = null) }
        log("$n fichier(s) supprimé(s) du téléphone")
    }

    /** Efface les fichiers non modifiés depuis [age] ms ; celui en cours d'écriture est donc épargné. */
    fun deleteOlder(ctx: Context, age: Long) {
        val limit = System.currentTimeMillis() - age
        val n = files(ctx).count { it.lastModified() in 1 until limit && it.delete() }
        if (n == 0) return
        state.update { s -> if (s.lastWav != null && !File(s.lastWav).exists()) s.copy(lastWav = null) else s }
        log("$n ancien(s) fichier(s) supprimé(s) automatiquement")
    }

    /** Finalise l'en-tête du WAV en cours pour qu'il soit lisible avant la fin de l'enregistrement. */
    fun flushRecording() { conn?.recorder?.flush() }

    fun hasConnectPermission(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /** Fermeture en cours de la connexion précédente : la suivante l'attend pour ne pas se disputer le canal. */
    private var closing: Thread? = null

    /**
     * À appeler depuis le fil principal. [onFinished] est appelé (sur un autre fil) si la connexion se termine
     * d'elle-même : erreur, abandon après plusieurs essais. Il ne l'est pas après [stop].
     */
    fun start(ctx: Context, device: BluetoothDevice, opts: Options, onFinished: () -> Unit = {}) {
        stop()
        if (!hasConnectPermission(ctx)) { log("ERR permission BLUETOOTH_CONNECT manquante"); onFinished(); return }
        val c = Connection(ctx.applicationContext, device, opts, onFinished)
        conn = c
        state.update { UiState(status = "Connexion…", running = true, lastWav = it.lastWav, wantVoice = opts.openVoiceChannel) }
        c.start(closing)
    }

    /** Ne bloque pas : les sockets et fichiers sont fermés sur un autre fil. */
    fun stop() {
        conn?.let { closing = it.stop() }
        conn = null
        state.update { it.copy(status = "Déconnecté", running = false, controlUp = false, voiceUp = false, answered = false, streaming = false, a2dp = null, handsFree = null) }
    }

    /**
     * Active ou désactive A2DP et mains-libres. Réglage PERMANENT : à appeler seulement après confirmation.
     * Refusé tant que le Bolt n'a pas répondu à la lecture, qui prouve que ce message est bien compris.
     */
    fun writeAudioProfiles(on: Boolean) {
        if (state.value.handsFree == null) { log("REFUSÉ, rien n'a été envoyé : lire d'abord les profils audio"); return }
        log("RÉGLAGE : ${if (on) "activation" else "désactivation"} de la musique et du mains-libres. Le Bolt va redémarrer")
        conn?.send(false, BoltEvents.writeAudioProfiles(on)) ?: log("ERR envoi : non connecté")
    }

    /** Essai : demande au Bolt d'ouvrir l'assistant du téléphone, ou annule la demande précédente. Rien de permanent. */
    fun phoneAssistant() {
        if (state.value.streaming) { log("REFUSÉ, rien n'a été envoyé : écoute en cours"); return }
        val c = conn ?: run { log("ERR envoi : non connecté"); return }
        log("ESSAI assistant du téléphone : demande au Bolt")
        c.send(false, BoltEvents.PHONE_ASSISTANT)
    }

    /**
     * Met des octets en file d'envoi (sans bloquer l'appelant). Refuse les messages du groupe 2 et les messages
     * incomplets, voir [RawGuard].
     */
    fun sendRaw(onVoice: Boolean, bytes: ByteArray) {
        RawGuard.refusal(bytes)?.let { log("REFUSÉ, rien n'a été envoyé : $it"); return }
        conn?.send(onVoice, bytes) ?: log("ERR envoi : non connecté")
    }

    // ------------------------------------------------------------------------------------------------

    /**
     * Enregistre WAV + SBC (un couple de fichiers par session de voix) et relaie vers [externalSink].
     * Une erreur de fichier (mémoire pleine…) arrête l'enregistrement, pas la liaison.
     */
    private class Recorder(
        private val ctx: Context, private val enabled: Boolean, private val update: ((UiState) -> UiState) -> Unit
    ) : VoiceSink {
        private var wav: StreamingWav? = null
        private var sbc: OutputStream? = null
        private var n = 0L
        private var terminated = false
        private var refused = false
        /** Destination choisie au début du flux et gardée jusqu'à sa fin. */
        private var target: VoiceSink? = null

        /** Flux .sbc passé à BoltProtocol ; écrit dans le fichier de la session en cours, ou nulle part. */
        val sbcOutput: OutputStream = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
            override fun write(b: ByteArray, off: Int, len: Int) = synchronized(this@Recorder) {
                try { if (!refused) sbc?.write(b, off, len) } catch (e: IOException) { fail(e) }
                Unit
            }
        }

        @Synchronized override fun onVoiceStart(params: VoiceParams) {
            if (terminated) return
            closeFiles()
            refused = !acceptVoice(params)
            if (refused) { log("Micro coupé : voix ignorée"); sendRaw(false, Handshake.MIC_STOP); return }
            val test = testSink
            target = test ?: externalSink
            if (enabled && test == null) try {
                val dir = File(ctx.filesDir, "bolt").apply { mkdirs() }
                val base = "audio_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                var name = base; var k = 2
                while (File(dir, "$name.wav").exists()) name = base + "_" + k++   // deux sessions dans la même seconde
                val wavFile = File(dir, "$name.wav")
                sbc = FileOutputStream(File(dir, "$name.sbc"))
                wav = StreamingWav(wavFile, params.sampleRate)
                update { it.copy(lastWav = wavFile.absolutePath) }
                log("Enregistrement : ${wavFile.name}")
            } catch (e: IOException) { fail(e) }
            update { it.copy(streaming = true) }
            target?.onVoiceStart(params)
        }

        @Synchronized override fun onPcm(samples: ShortArray) {
            if (terminated || refused) return
            try { wav?.write(samples) } catch (e: IOException) { fail(e) }
            n++
            if (n % 125 == 0L) flush()                                  // en-tête WAV juste à 1 s près en cas d'arrêt brutal
            if (n % 25 == 0L) { val total = n; update { it.copy(audioFrames = total) } }   // 5 fois par seconde
            target?.onPcm(samples)
        }

        @Synchronized override fun onVoiceEnd() {
            val total = n
            update { it.copy(streaming = false, audioFrames = total) }
            if (!refused) target?.onVoiceEnd()
            target = null
            refused = false
            closeFiles()
        }

        @Synchronized fun flush() {
            try { wav?.flushHeader(); sbc?.flush() } catch (e: IOException) { fail(e) }
        }

        /** Fin définitive : aucune trame tardive ne rouvrira de fichier. */
        @Synchronized fun terminate() { terminated = true; closeFiles() }

        private fun fail(e: IOException) { log("ERR enregistrement interrompu : ${e.message}"); closeFiles() }

        private fun closeFiles() {
            try { wav?.close() } catch (_: IOException) {}
            try { sbc?.close() } catch (_: IOException) {}
            wav = null; sbc = null
        }
    }

    private class Connection(val ctx: Context, val device: BluetoothDevice, val opts: Options, val onFinished: () -> Unit) {
        @Volatile private var wasUp = false
        @Volatile private var stopped = false
        @Volatile private var ctrlSock: BluetoothSocket? = null
        @Volatile private var voiceSock: BluetoothSocket? = null
        private val writeLock = Any()
        /** Tous les sockets ouverts ou en cours de connexion, pour pouvoir interrompre aussi un connect(). */
        private val live = LinkedHashSet<BluetoothSocket>()
        private val writer = Executors.newSingleThreadExecutor { Thread(it, "bolt-envoi") }
        @Volatile private var thread: Thread? = null
        /** Délais : connexion trop longue, poignée de main sans réponse, silence après Micro OFF. */
        private val timer = ScheduledThreadPoolExecutor(1) { Thread(it, "bolt-delais") }.apply { removeOnCancelPolicy = true }
        @Volatile private var silence: Future<*>? = null
        @Volatile private var protocol: BoltProtocol? = null
        @Volatile private var ready = CountDownLatch(1)
        /** Vrai si la liaison est relancée parce que la poignée de main est restée sans réponse. */
        @Volatile private var noReply = false
        val recorder = Recorder(ctx, opts.record, ::update)

        /** Sans effet dès que la connexion est arrêtée : un ancien fil ne peut pas écraser l'état de la suivante. */
        private fun update(f: (UiState) -> UiState) = state.update { if (stopped) it else f(it) }

        /** Appelé pour chaque message du canal contrôle. */
        private fun onControl(m: BoltMessage) {
            if (m.group == 0x03 && m.command == 0x02 || m.group == 0x09 && m.command == 0x02) {
                if (ready.count > 0) log("Poignée de main acceptée par le Bolt")
                ready.countDown()
                update { it.copy(answered = true) }
            }
            BoltEvents.audioProfiles(m)?.let {
                fun w(b: Boolean) = if (b) "ACTIVÉ" else "désactivé"
                update { s -> s.copy(a2dp = it.a2dp, handsFree = it.handsFree) }
                log("PROFILS AUDIO du Bolt : musique (A2DP) ${w(it.a2dp)}, mains-libres (HFP) ${w(it.handsFree)}")
            }
            BoltEvents.uptimeMs(m)?.let {
                if (uptime.restarted(it, SystemClock.elapsedRealtime())) {
                    val at = SimpleDateFormat("HH:mm:ss", Locale.FRANCE).format(Date(System.currentTimeMillis() - it))
                    log("ÉVÉNEMENT Bolt redémarré vers $at (contact coupé ou redémarrage spontané)")
                }
            }
            BoltEvents.failure(m)?.let { log("ÉVÉNEMENT panne signalée par le Bolt : $it") }
            val kind = BoltEvents.kind(m) ?: return
            log("ÉVÉNEMENT ${kind.label}")
            onGesture?.invoke(kind)
        }

        fun start(previous: Thread?) {
            thread = Thread({
                try { previous?.join(3000); if (opts.firstDelayMs > 0) Thread.sleep(opts.firstDelayMs); loop() } catch (_: InterruptedException) {}
                writer.shutdown()
                timer.shutdownNow()
                recorder.terminate()
                if (!stopped) onFinished()
            }, "bolt-control").apply { start() }
        }

        /** Renvoie le fil qui ferme les ressources. */
        fun stop(): Thread {
            stopped = true
            return Thread({
                closeBoth()
                thread?.interrupt()
                writer.shutdownNow()
                timer.shutdownNow()
                recorder.terminate()
                try { thread?.join(3000) } catch (_: InterruptedException) {}
            }, "bolt-fermeture").apply { start() }
        }

        /** Envoi en file, jamais sur le fil appelant. Le socket est figé ici : rien ne part sur une connexion suivante. */
        fun send(onVoice: Boolean, bytes: ByteArray) {
            val s = (if (onVoice) voiceSock else ctrlSock) ?: run { log("ERR envoi : canal fermé"); return }
            try {
                writer.execute {
                    try {
                        synchronized(writeLock) { s.outputStream.write(bytes); s.outputStream.flush() }
                        log("TX ${if (onVoice) "voix" else "ctrl"} ${bytes.size} o : " + Hex.encode(bytes))
                        if (!onVoice && bytes.contentEquals(Handshake.MIC_STOP)) watchSilence()
                        if (!onVoice && bytes.contentEquals(Handshake.MIC_START)) silence?.cancel(false)
                    } catch (e: IOException) { log("ERR envoi : ${e.message}") }
                }
            } catch (_: RejectedExecutionException) { log("ERR envoi : connexion fermée") }
        }

        /** Après Micro OFF : termine le flux sur 700 ms de silence, même si le Bolt n'annonce pas la fin. */
        private fun watchSilence() {
            silence?.cancel(false)
            val p = protocol ?: return
            val t0 = System.nanoTime(); var warned = false
            var self: Future<*>? = null
            self = after(100, 100) {
                if (p.endIfSilent(700, t0)) { (silence ?: self)?.cancel(false) }
                else if (!warned && System.nanoTime() - t0 > 3_000_000_000L) { warned = true; log("ATTENTION : le son continue 3 s après Micro OFF") }
            }
            silence = self
        }

        /** Programme une action, une fois ou répétée ; ignorée si la connexion se ferme. */
        private fun after(ms: Long, everyMs: Long = 0, f: () -> Unit): Future<*>? = try {
            if (everyMs > 0) timer.scheduleWithFixedDelay(f, ms, everyMs, TimeUnit.MILLISECONDS)
            else timer.schedule(f, ms, TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) { null }

        private fun loop() {
            var attempt = 0
            var lastUp = 0L
            var end = "Déconnecté"
            while (!stopped) {
                val t0 = System.currentTimeMillis()
                try { runOnce() }
                catch (e: IOException) { log("ERR ${e.javaClass.simpleName} : ${e.message}") }
                catch (e: SecurityException) { log("ERR permission refusée : ${e.message}"); end = "Android a refusé l'accès au Bluetooth"; break }
                catch (_: InterruptedException) { break }
                catch (e: RuntimeException) { log("ERR interne ${e.javaClass.simpleName} : ${e.message}") }
                finally {
                    closeBoth()
                    update { it.copy(controlUp = false, voiceUp = false, answered = false, streaming = false, a2dp = null, handsFree = null) }
                }
                if (stopped || !opts.autoReconnect) break
                val now = System.currentTimeMillis()
                // Canaux ouverts mais poignée de main sans réponse : ce n'est pas une vraie connexion, sinon on insisterait sans fin
                if (wasUp && !noReply) { lastUp = now; if (now - t0 > 20_000) attempt = 0 }
                wasUp = false
                attempt++
                // Jamais connecté : on renonce vite. Déjà connecté : on insiste, puis on espace les essais.
                if (if (lastUp == 0L) attempt > 6 else now - lastUp > opts.giveUpMs) { log("Abandon : le Bolt ne répond plus"); end = "Le Bolt ne répond pas. Est-il allumé ?"; break }
                log("Liaison perdue : nouvelle tentative $attempt")
                update { it.copy(status = "Nouvelle tentative $attempt…") }
                val pause = if (attempt > 6) 15_000L else if (noReply) 1500L else 2500L
                noReply = false
                try { Thread.sleep(pause) } catch (_: InterruptedException) { break }
            }
            update { it.copy(status = end, running = false) }
        }

        /** Connexion sécurisée uniquement ; on laisse au Bolt le temps de libérer le canal entre deux essais. */
        @SuppressLint("MissingPermission")
        private fun open(uuid: UUID, label: String, wanted: () -> Boolean): BluetoothSocket {
            var last: IOException? = null
            for (k in 1..3) {
                val s = device.createRfcommSocketToServiceRecord(uuid)
                synchronized(live) { live.add(s) }
                if (stopped || !wanted()) { closeQuietly(s); throw IOException("arrêt demandé") }
                // connect() peut bloquer plus de 25 s ; fermer le socket l'interrompt. Plus long s'il faut d'abord appairer.
                val limit = if (device.bondState == BluetoothDevice.BOND_BONDED) 10L else 40L
                val guard = after(limit * 1000) { log("Canal $label : pas de réponse en $limit s"); closeQuietly(s) }
                try { s.connect(); guard?.cancel(false); log("Canal $label connecté (essai $k)"); return s } catch (e: IOException) {
                    guard?.cancel(false)
                    last = e; closeQuietly(s); log("Canal $label : essai $k/3 échoué (${e.message})")
                    if (stopped || !wanted()) throw e
                    if (k < 3) Thread.sleep(1200)
                }
            }
            throw last ?: IOException("connexion impossible")
        }

        private fun runOnce() {
            val p = BoltProtocol(recorder, { log(it) }, recorder.sbcOutput) { m -> onControl(m) }
            val gate = CountDownLatch(1)
            ready = gate
            protocol = p
            val ctrl = open(CONTROL, "contrôle") { true }
            ctrlSock = ctrl
            if (stopped) return
            update { it.copy(status = "Contrôle connecté", controlUp = true) }

            // Un seul fil « voix » par connexion ; il ouvre la voix PUIS envoie la poignée de main, car le Bolt jette ses
            // réponses tant que les deux canaux ne sont pas ouverts. La lecture du contrôle, elle, démarre tout de suite.
            val voiceThread = Thread({ voiceOnce(ctrl, p, gate) }, "bolt-voice").apply { start() }
            try {
                val buf = ByteArray(2048)
                while (!stopped) {
                    val n = ctrl.inputStream.read(buf)
                    if (n < 0) { log("Canal contrôle fermé par le Bolt"); break }
                    p.onControlBytes(buf, 0, n)
                }
            } finally {
                closeBoth()
                voiceThread.interrupt()
                voiceThread.join(5000)
            }
        }

        /** Renvoie faux en mode observation (rien n'est envoyé). */
        private fun sendHandshake(ctrl: BluetoothSocket): Boolean {
            if (!opts.sendHandshake) { log("Mode observation : aucune donnée envoyée"); return false }
            for (b in Handshake.sequence()) {
                synchronized(writeLock) { ctrl.outputStream.write(b); ctrl.outputStream.flush() }
                log("TX ctrl handshake ${b.size} o : " + Hex.encode(b))
                Thread.sleep(30)
            }
            return true
        }

        private fun voiceOnce(ctrl: BluetoothSocket, p: BoltProtocol, gate: CountDownLatch) {
            try {
                if (!opts.openVoiceChannel) {
                    log("ATTENTION : canal voix désactivé. Le Bolt n'envoie rien, pas même ses réponses, tant que les deux canaux ne sont pas ouverts")
                    sendHandshake(ctrl)
                    return
                }
                if (stopped || ctrlSock !== ctrl) return
                val s = open(VOICE, "voix") { ctrlSock === ctrl }
                if (stopped || ctrlSock !== ctrl) { closeQuietly(s); return }
                voiceSock = s
                if (stopped || ctrlSock !== ctrl) { closeQuietly(s); return }   // fermeture survenue entre-temps
                wasUp = true
                update { it.copy(voiceUp = true, status = "Connecté (contrôle + voix)") }
                if (sendHandshake(ctrl)) after(3000) {
                    if (gate.count == 0L || stopped || ctrlSock !== ctrl) return@after
                    log("Pas de réponse à la poignée de main en 3 s : on ferme tout et on recommence")
                    noReply = true
                    closeBoth()
                }
                val buf = ByteArray(2048)
                while (!stopped) {
                    val n = s.inputStream.read(buf)
                    if (n < 0) break
                    p.onVoiceBytes(buf, 0, n)
                }
            } catch (e: IOException) { if (!stopped) log("Canal voix : ${e.message}") }
            catch (e: SecurityException) { log("ERR permission : ${e.message}") }
            catch (_: InterruptedException) {}
            catch (e: RuntimeException) { log("ERR interne voix ${e.javaClass.simpleName} : ${e.message}") }
            finally {
                p.onVoiceClosed()
                if (opts.openVoiceChannel && !stopped && ctrlSock === ctrl) {
                    log("Canal voix perdu : on relance la liaison complète")
                    closeQuietly(ctrl)
                }
            }
        }

        private fun closeBoth() {
            ctrlSock = null; voiceSock = null
            val all = synchronized(live) { live.toList().also { live.clear() } }
            for (s in all.asReversed()) closeQuietly(s)          // la voix avant le contrôle
        }

        private fun closeQuietly(s: BluetoothSocket) {
            synchronized(live) { live.remove(s) }
            try { s.close() } catch (_: IOException) {}
        }
    }
}
