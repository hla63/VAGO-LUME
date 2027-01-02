package bolt.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.PowerManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import bolt.core.BoltEvents
import bolt.core.GeminiBridge
import bolt.core.GeminiMessages
import bolt.core.GeminiState
import bolt.core.Handshake
import bolt.core.LiveListener
import bolt.core.LiveTransport
import bolt.core.PhoneTools
import bolt.core.ReplyPlayer
import bolt.core.VoiceParams
import bolt.core.VoiceSink
import bolt.core.appLocale
import bolt.core.tr
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class GeminiSettings(
    val enabled: Boolean = false, val hasKey: Boolean = false,
    val model: String = GeminiMessages.DEFAULT_MODEL, val search: Boolean = false, val test: String = "",
    val startSound: Boolean = true, val endSound: Boolean = false, val actions: Boolean = true,
    /** La clé a été acceptée (true) ou refusée (false) par Google ; null tant qu'on ne sait pas. */
    val keyOk: Boolean? = null, val checking: Boolean = false
)

/** Réglages et branchement de Gemini sur [BoltEngine.externalSink]. À appeler depuis le fil principal. */
object Gemini {
    val settings = MutableStateFlow(GeminiSettings())
    val state = MutableStateFlow(GeminiState())

    @Volatile private var bridge: GeminiBridge? = null
    private var player: Player? = null
    private var loaded = false
    private val http by lazy { OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).connectTimeout(10, TimeUnit.SECONDS).build() }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("gemini", Context.MODE_PRIVATE)

    fun init(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(ctx)
        settings.value = GeminiSettings(p.getBoolean("enabled", false), KeyVault.read(ctx) != null,
            p.getString("model", null) ?: GeminiMessages.DEFAULT_MODEL, p.getBoolean("search", false),
            startSound = p.getBoolean("startSound", true), endSound = p.getBoolean("endSound", false), actions = p.getBoolean("actions", true))
        PhoneActions.init(ctx)
        rebuild(ctx)
    }

    fun setEnabled(ctx: Context, on: Boolean) = change(ctx) { it.copy(enabled = on) }
    fun setSearch(ctx: Context, on: Boolean) = change(ctx) { it.copy(search = on) }
    fun setActions(ctx: Context, on: Boolean) = change(ctx) { it.copy(actions = on) }
    /** Pris en compte tout de suite, sans relancer la session. */
    fun setSounds(ctx: Context, start: Boolean, end: Boolean) {
        settings.value = settings.value.copy(startSound = start, endSound = end)
        prefs(ctx).edit().putBoolean("startSound", start).putBoolean("endSound", end).apply()
    }

    private fun now(): String {
        val z = java.time.ZonedDateTime.now()
        return tr("Au début de cette conversation, il est ", "At the start of this conversation, it is ") + z.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm, EEEE d MMMM yyyy", appLocale())) +
            tr(" (fuseau ${z.zone.id}). Donne toujours l'heure locale, jamais l'heure UTC.", " (time zone ${z.zone.id}). Always give the local time, never UTC.") + " " + bolt.core.Agenda.calendarHint(z.toLocalDateTime()) + PhoneActions.placesHint()
    }

    /** Coupe la réponse ou annule la question. */
    fun silence() { bridge?.silence() }

    /** Vrai tant que du son de réponse est joué. */
    val speaking = MutableStateFlow(false)

    fun setModel(ctx: Context, m: String) = change(ctx) { it.copy(model = m.trim().ifEmpty { GeminiMessages.DEFAULT_MODEL }) }

    fun saveKey(ctx: Context, key: String) {
        val ok = KeyVault.write(ctx, key.trim())
        change(ctx) { it.copy(hasKey = ok, enabled = ok || it.enabled, keyOk = null, test = if (ok) tr("Clé enregistrée", "Key saved") else tr("Clé non enregistrée", "Key not saved")) }
        if (ok) test(ctx)
    }

    fun deleteKey(ctx: Context) { KeyVault.clear(ctx); change(ctx) { it.copy(hasKey = false, enabled = false, keyOk = null, test = tr("Clé effacée", "Key deleted")) } }

    private fun change(ctx: Context, f: (GeminiSettings) -> GeminiSettings) {
        val s = f(settings.value)
        settings.value = s
        prefs(ctx).edit().putBoolean("enabled", s.enabled).putString("model", s.model).putBoolean("search", s.search).putBoolean("actions", s.actions).apply()
        rebuild(ctx)
    }

    private fun rebuild(ctx: Context) {
        val app = ctx.applicationContext
        BoltEngine.externalSink = null
        bridge?.shutdown(); bridge = null
        player?.release(); player = null
        state.value = GeminiState()
        val s = settings.value
        val key = if (s.enabled && s.hasKey) KeyVault.read(app) else null
        if (key == null) return
        val pl = Player(app); player = pl
        lateinit var b: GeminiBridge
        b = GeminiBridge(
            connect = { l -> Socket(http, key, l) }, player = pl,
            stopMic = { BoltEngine.sendRaw(false, Handshake.MIC_STOP) },
            model = s.model, search = s.search,
            functions = if (s.actions) PhoneTools.declarations else emptyList(), onTool = { n, a -> PhoneActions.run(app, n, a) },
            context = ::now, log = BoltEngine::log, onState = { if (bridge === b) state.value = it })
        bridge = b
        BoltEngine.externalSink = sink(b)
    }

    private fun sink(b: GeminiBridge) = object : VoiceSink {
        override fun onVoiceStart(params: VoiceParams) {
            Accord.onVoice()
            PhoneActions.onVoice()
            b.onVoiceStart(params)
            if (settings.value.startSound) BoltEngine.sendRaw(false, BoltEvents.SOUND_START)
        }
        override fun onPcm(samples: ShortArray) = b.onPcm(samples)
        override fun onVoiceEnd() {
            b.onVoiceEnd()
            if (settings.value.endSound && BoltEngine.state.value.voiceUp) BoltEngine.sendRaw(false, BoltEvents.SOUND_END)
        }
    }

    /** Vérifie la clé et choisit un modèle vocal disponible. N'envoie aucun son. */
    fun test(ctx: Context) {
        val app = ctx.applicationContext
        val key = KeyVault.read(app) ?: return
        settings.value = settings.value.copy(checking = true, test = tr("Vérification…", "Checking…"))
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread({
            var models = emptyList<String>()
            var valid: Boolean? = null
            val msg = try {
                val c = URL("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000").openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 10_000; c.readTimeout = 15_000
                    c.setRequestProperty("x-goog-api-key", key)
                    val code = c.responseCode
                    valid = when (code) { 200 -> true; 400, 401, 403 -> false; else -> null }
                    if (code == 200) {
                        models = GeminiMessages.liveModels(c.inputStream.bufferedReader().use { it.readText() })
                        if (models.isEmpty()) tr("Clé valide, mais aucun modèle vocal disponible", "Key valid, but no voice model available") else tr("Clé valide", "Key valid")
                    } else if (code == 400) tr("Clé refusée (400)", "Key rejected (400)") else tr("Refus : ${GeminiMessages.explain(code, "")} ($code)", "Refused: ${GeminiMessages.explain(code, "")} ($code)")
                } finally { c.disconnect() }
            } catch (e: IOException) { tr("Pas de connexion : ${e.javaClass.simpleName}", "No connection: ${e.javaClass.simpleName}")
            } catch (e: RuntimeException) { tr("Réponse illisible : ${e.javaClass.simpleName}", "Unreadable response: ${e.javaClass.simpleName}") }
            main.post {
                val cur = settings.value
                if (models.isNotEmpty() && cur.model !in models) setModel(app, models.first())
                settings.value = settings.value.copy(keyOk = valid, checking = false, test = msg + if (models.isEmpty()) "" else tr(" · modèle ${settings.value.model}", " · model ${settings.value.model}"))
                BoltEngine.log(tr("GEMINI : $msg", "GEMINI: $msg") + if (models.isEmpty()) "" else tr(", modèles vocaux : ${models.take(6).joinToString()}", ", voice models: ${models.take(6).joinToString()}"))
            }
        }, "gemini-test").start()
    }

    /** WebSocket vers Google. L'URL contient la clé : elle n'est jamais écrite dans le journal. */
    private class Socket(client: OkHttpClient, private val key: String, private val l: LiveListener) : WebSocketListener(), LiveTransport {
        private val ws: WebSocket = client.newWebSocket(Request.Builder().url(
            "https://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent" +
                "?key=" + java.net.URLEncoder.encode(key, "UTF-8")).build(), this)

        override fun send(text: String) { ws.send(text) }
        override fun close() { ws.close(1000, null) }

        override fun onOpen(webSocket: WebSocket, response: Response) = l.onOpen()
        override fun onMessage(webSocket: WebSocket, text: String) = l.onText(text)
        /** Google envoie son JSON dans des trames binaires. */
        override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) = l.onText(bytes.utf8())
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            l.onClosed(code, clean(reason))
        }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
            l.onClosed(response?.code ?: 0, clean(t.message ?: t.javaClass.simpleName))

        private fun clean(s: String) = s.replace(key, "…").take(160)
    }

    /**
     * Joue la réponse sur la sortie média courante : haut-parleur, Bluetooth de la voiture, ou Bolt si A2DP est actif.
     * Un AudioTrack par réponse. La musique est mise en pause entre [prepare] et la fin de la réponse.
     */
    private class Player(ctx: Context) : ReplyPlayer {
        private sealed interface Cmd
        private object Prepare : Cmd
        private class Finish(val gen: Int, val then: () -> Unit) : Cmd
        private object Release : Cmd
        private class Pcm(val gen: Int, val b: ByteArray) : Cmd

        private val q = LinkedBlockingQueue<Cmd>()
        private val lock = Any()
        /** Avance à chaque coupure : une fin de réponse antérieure ne déclenche plus son action. */
        @Volatile private var gen = 0
        private var track: AudioTrack? = null
        private val am = ctx.getSystemService(AudioManager::class.java)
        private val wake = ctx.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bolt:gemini")
            .apply { setReferenceCounted(false) }
        private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        /** Une autre appli parle, le guidage par exemple : la réponse attend. */
        @Volatile private var held = false
        /** Demandé, et pas encore rendu. Utilisé sur le fil du son seulement. */
        private var asked = false
        private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener(::onFocus, android.os.Handler(android.os.Looper.getMainLooper())).build()

        init { Thread({ loop() }, "gemini-son").start() }

        private fun onFocus(change: Int) {
            when (change) {
                AudioManager.AUDIOFOCUS_GAIN -> hold(false)
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> hold(true)
                AudioManager.AUDIOFOCUS_LOSS -> if (speaking.value) { BoltEngine.log(tr("SON : une autre appli a pris le son, réponse arrêtée", "SOUND: another app took over the sound, answer stopped")); silence() }
            }
        }

        private fun hold(on: Boolean) = synchronized(lock) {
            if (held == on) return@synchronized
            held = on
            if (speaking.value) BoltEngine.log(if (on) tr("SON : une autre appli parle, réponse en pause", "SOUND: another app is speaking, answer paused") else tr("SON : la réponse reprend", "SOUND: the answer resumes"))
            // Tampon déjà fermé par stop() : la fin de la phrase est laissée telle quelle
            track?.let { if (it.playState != AudioTrack.PLAYSTATE_STOPPED) try { if (on) it.pause() else it.play() } catch (_: IllegalStateException) {} }
        }

        /** Met la musique en pause. À rappeler si la réponse reprend après une première fin. */
        private fun ask() {
            asked = true
            wake.acquire(120_000)
            if (am.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) BoltEngine.log(tr("SON : Android refuse de mettre les autres sons en pause", "SOUND: Android refuses to pause other sounds"))
        }

        override fun prepare() { flush(); q.add(Prepare) }
        override fun play(pcm: ByteArray) { speaking.value = true; q.add(Pcm(gen, pcm)) }
        override fun finish(then: () -> Unit) { q.add(Finish(gen, then)) }
        fun release() { flush(); q.add(Release) }

        override fun flush() {
            synchronized(lock) { gen++ }
            q.removeAll { it is Pcm || it is Finish }
            speaking.value = false
            synchronized(lock) { track?.let { try { it.pause(); it.flush() } catch (_: IllegalStateException) {}; it.release() }; track = null }
        }

        private fun loop() {
            while (true) {
                try {
                    when (val c = q.take()) {
                        is Prepare -> { synchronized(lock) { held = false }; ask() }
                        is Pcm -> { if (!asked) ask(); write(c) }
                        is Finish -> { drain(); if (q.isEmpty()) speaking.value = false; idle(); if (c.gen == gen) c.then() }
                        is Release -> { flush(); idle(); return }
                    }
                } catch (_: InterruptedException) { idle(); return
                } catch (e: RuntimeException) { BoltEngine.log(tr("ERR son : ${e.javaClass.simpleName} ${e.message}", "ERR sound: ${e.javaClass.simpleName} ${e.message}")) }
            }
        }

        private fun idle() { asked = false; synchronized(lock) { held = false }; am.abandonAudioFocusRequest(focus); if (wake.isHeld) wake.release() }

        private fun write(c: Pcm) {
            val b = c.b
            var off = 0
            var waited = 0
            while (off < b.size) {
                if (c.gen != gen) return        // réponse coupée, même pendant une pause
                if (held) {
                    if (waited >= MAX_HOLD) { BoltEngine.log(tr("SON : pause trop longue, réponse abandonnée", "SOUND: paused for too long, answer dropped")); silence(); return }
                    Thread.sleep(50); waited += 50
                    continue
                }
                // Écriture non bloquante sous verrou : flush() peut couper la réponse à tout moment
                val n = synchronized(lock) {
                    val t = track ?: if (off == 0) create().also { track = it; it.play() } else return
                    t.write(b, off, b.size - off, AudioTrack.WRITE_NON_BLOCKING)
                }
                if (n < 0) { BoltEngine.log(tr("ERR son : écriture refusée ($n)", "ERR sound: write refused ($n)")); return }
                off += n
                if (off < b.size) Thread.sleep(20)
            }
        }

        private fun create(): AudioTrack {
            val f = AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            return AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(f)
                .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(maxOf(min, BUFFER)).build()
        }

        /** stop() laisse jouer ce qui reste dans le tampon ; on attend sa durée avant de rendre la main à la musique. */
        private fun drain() {
            var paused = 0
            while (held && paused < MAX_HOLD && synchronized(lock) { track != null }) { Thread.sleep(50); paused += 50 }
            val t = synchronized(lock) { track?.also { it.stop() } } ?: return
            var waited = 0
            while (waited < BUFFER * 1000 / (RATE * 2) + 300) {
                if (synchronized(lock) { track !== t }) return      // coupée entre-temps
                Thread.sleep(50); waited += 50
            }
            synchronized(lock) { if (track === t) { t.release(); track = null } }
        }

        private companion object { const val RATE = 24_000; const val BUFFER = 19_200 /* 400 ms */; const val MAX_HOLD = 20_000 }
    }
}

/** Clé d'API chiffrée par une clé AES gardée dans le Keystore Android. */
private object KeyVault {
    private const val ALIAS = "bolt_gemini"
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("gemini_key", Context.MODE_PRIVATE)

    private fun secret(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    fun write(ctx: Context, key: String): Boolean {
        if (key.isEmpty()) return false
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secret()) }
            val out = c.doFinal(key.toByteArray())
            prefs(ctx).edit().putString("iv", Base64.encodeToString(c.iv, Base64.NO_WRAP)).putString("k", Base64.encodeToString(out, Base64.NO_WRAP)).apply()
            true
        } catch (e: GeneralSecurityException) { BoltEngine.log(tr("ERR clé non enregistrée : ${e.javaClass.simpleName}", "ERR key not saved: ${e.javaClass.simpleName}")); false }
    }

    fun read(ctx: Context): String? = try {
        val p = prefs(ctx); val iv = p.getString("iv", null); val k = p.getString("k", null)
        if (iv == null || k == null) null else {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(c.doFinal(Base64.decode(k, Base64.NO_WRAP)))
        }
    } catch (e: GeneralSecurityException) { BoltEngine.log(tr("ERR clé illisible, à ressaisir : ${e.javaClass.simpleName}", "ERR key unreadable, enter it again: ${e.javaClass.simpleName}")); null }

    fun clear(ctx: Context) { prefs(ctx).edit().clear().apply() }
}
