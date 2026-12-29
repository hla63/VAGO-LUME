package bolt.core

import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/** Messages de l'API Gemini Live (WebSocket BidiGenerateContent, v1beta). */
object GeminiMessages {
    const val DEFAULT_MODEL = "gemini-live-1"

    fun instruction() =
        "Tu es un assistant vocal utilisé en voiture, à travers un petit micro posé sur le tableau de bord. " +
        "Réponds dans la langue de la personne, en français par défaut, en une à trois phrases courtes, faciles à écouter. " +
        "La phrase peut commencer par la fin de « OK Google » : ignore ces mots. " +
        "Tu ne peux ni téléphoner, ni envoyer ou lire un message, ni lancer la navigation, ni commander la musique, ni créer un rappel, " +
        "et tu ne connais ni la position ni l'agenda de la personne : dis-le simplement si on te le demande. " +
        "Si tu n'es pas sûr d'un fait ou s'il a pu changer, dis-le."

    /** [flat] : forme de secours, avec responseModalities directement dans setup, si le serveur refuse la première. */
    fun setup(model: String, instruction: String, search: Boolean, flat: Boolean,
        functions: List<Map<String, Any?>> = emptyList()): String {
        val m = LinkedHashMap<String, Any?>()
        m["model"] = "models/" + model.removePrefix("models/")
        if (flat) m["responseModalities"] = listOf("AUDIO") else m["generationConfig"] = mapOf("responseModalities" to listOf("AUDIO"))
        m["systemInstruction"] = mapOf("parts" to listOf(mapOf("text" to instruction)))
        m["realtimeInputConfig"] = mapOf("automaticActivityDetection" to mapOf("silenceDurationMs" to 800))
        m["inputAudioTranscription"] = emptyMap<String, Any?>()
        m["outputAudioTranscription"] = emptyMap<String, Any?>()
        val tools = ArrayList<Any?>()
        if (functions.isNotEmpty()) tools.add(mapOf("functionDeclarations" to functions))
        if (search) tools.add(mapOf("googleSearch" to emptyMap<String, Any?>()))
        if (tools.isNotEmpty()) m["tools"] = tools
        return Json.write(mapOf("setup" to m))
    }

    fun audio(pcm: ByteArray) = Json.write(mapOf("realtimeInput" to mapOf("audio" to mapOf(
        "data" to Base64.getEncoder().encodeToString(pcm), "mimeType" to "audio/pcm;rate=16000"))))

    fun audioEnd() = Json.write(mapOf("realtimeInput" to mapOf("audioStreamEnd" to true)))

    class Call(val id: String?, val name: String, val args: Map<*, *>)

    fun toolResponse(answers: List<Pair<Call, Map<String, Any?>>>) = Json.write(mapOf("toolResponse" to mapOf("functionResponses" to
        answers.map { (c, r) -> LinkedHashMap<String, Any?>().also { if (c.id != null) it["id"] = c.id; it["name"] = c.name; it["response"] = r } })))

    class Server(
        val ready: Boolean, val audio: List<ByteArray>, val interrupted: Boolean, val generated: Boolean, val turnDone: Boolean,
        val heard: String, val said: String, val goAway: Boolean, val calls: List<Call>
    )

    fun parse(text: String): Server {
        val root = Json.parse(text) as? Map<*, *> ?: throw IllegalArgumentException("objet attendu")
        val c = root["serverContent"] as? Map<*, *>
        val parts = (c?.get("modelTurn") as? Map<*, *>)?.get("parts") as? List<*> ?: emptyList<Any?>()
        val audio = parts.mapNotNull { p ->
            val d = (p as? Map<*, *>)?.get("inlineData") as? Map<*, *> ?: return@mapNotNull null
            if ((d["mimeType"] as? String)?.startsWith("audio/") == false) return@mapNotNull null
            (d["data"] as? String)?.let { Base64.getDecoder().decode(it) }?.takeIf { it.isNotEmpty() }
        }
        fun t(k: String) = (c?.get(k) as? Map<*, *>)?.get("text") as? String ?: ""
        return Server("setupComplete" in root, audio, c?.get("interrupted") == true, c?.get("generationComplete") == true,
            c?.get("turnComplete") == true, t("inputTranscription"), t("outputTranscription"), "goAway" in root,
            ((root["toolCall"] as? Map<*, *>)?.get("functionCalls") as? List<*>).orEmpty().mapNotNull { f ->
                f as? Map<*, *> ?: return@mapNotNull null
                Call(f["id"] as? String, f["name"] as? String ?: return@mapNotNull null, f["args"] as? Map<*, *> ?: emptyMap<Any?, Any?>())
            })
    }

    /** Modèles vocaux utilisables avec cette connexion, le plus indiqué en premier. */
    fun liveModels(json: String): List<String> {
        val l = (Json.parse(json) as? Map<*, *>)?.get("models") as? List<*> ?: return emptyList()
        val names = l.mapNotNull { m ->
            m as? Map<*, *> ?: return@mapNotNull null
            if ((m["supportedGenerationMethods"] as? List<*>)?.contains("bidiGenerateContent") != true) return@mapNotNull null
            (m["name"] as? String)?.removePrefix("models/")
        }.filter { n -> listOf("translate", "transcribe", "duplex").none { it in n } }
        val best = listOf(DEFAULT_MODEL, "gemini-4-live", "gemini-3.8-live")
        return names.sortedBy { n -> best.indexOf(n).let { if (it < 0) best.size else it } }
    }

    /** Explication en clair d'une fermeture ou d'un refus. */
    fun explain(code: Int, reason: String): String {
        val r = reason.lowercase()
        return when {
            "api key" in r || "api_key" in r || code == 401 || code == 403 -> "clé d'API refusée"
            "quota" in r || "exhausted" in r || code == 429 -> "quota Gemini atteint"
            "not found" in r || "not supported" in r || code == 404 -> "modèle introuvable pour cette clé"
            code == 0 -> "pas de connexion Internet, ou connexion perdue"
            else -> "connexion fermée par Gemini"
        }
    }
}

interface LiveTransport { fun send(text: String); fun close() }

interface LiveListener {
    fun onOpen()
    fun onText(text: String)
    /** [code] : code WebSocket ou HTTP ; 0 pour une erreur réseau. */
    fun onClosed(code: Int, reason: String)
}

/** Lecture de la réponse (PCM 16 bits mono 24 kHz). Aucune méthode ne doit bloquer. */
interface ReplyPlayer {
    /** L'utilisateur va parler : couper une réponse en cours et mettre la musique en pause. */
    fun prepare()
    fun play(pcm: ByteArray)
    fun flush()
    /** Plus rien à ajouter : finir de lire, puis rendre la main à la musique. */
    fun finish() = finish {}
    /** [then] s'exécute une fois la réponse entendue, sauf si elle est coupée avant. */
    fun finish(then: () -> Unit)
}

data class GeminiState(val status: String = "Prêt", val busy: Boolean = false, val heard: String = "", val said: String = "",
    val thinking: Boolean = false, val error: Boolean = false)

/**
 * Relie le micro du Bolt à Gemini Live. Une session est ouverte à la première question et gardée [idleMs] après la
 * réponse, pour les questions de suite. Tout s'exécute sur un seul fil ; aucune méthode publique ne bloque.
 */
class GeminiBridge(
    private val connect: (LiveListener) -> LiveTransport,
    private val player: ReplyPlayer,
    private val stopMic: () -> Unit,
    private val model: String,
    private val search: Boolean = false,
    private val functions: List<Map<String, Any?>> = emptyList(),
    /** Exécute une action demandée par Gemini. Appelé sur le fil de la session ; doit être rapide. */
    private val onTool: (String, Map<*, *>) -> ToolResult = { _, _ -> ToolResult.error("action inconnue") },
    private val instruction: () -> String = GeminiMessages::instruction,
    /** Ajouté à la consigne à chaque ouverture de session, par exemple la date et l'heure locales. */
    private val context: () -> String = { "" },
    private val log: (String) -> Unit = {},
    private val onState: (GeminiState) -> Unit = {},
    /** Question restée sans réponse et sans action : vrai si le téléphone s'en charge. Il gère alors le micro et rend la main à la musique. */
    private val rescue: () -> Boolean = { false },
    /** Son antérieur à la détection, qui contient le mot-clé : 1200 ms par défaut dans le firmware (1,19 et 1,26 s mesurées). */
    private val hotwordTrimMs: Int = 1200,
    private val maxMicMs: Long = 20_000,
    private val replyMs: Long = 15_000,
    private val openMs: Long = 10_000,
    private val idleMs: Long = 90_000,
    private val toolMs: Long = 6_000,
    private val quietMs: Long = 1_500
) : VoiceSink {
    private val exec = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "bolt-gemini").apply { isDaemon = true } }

    private inner class Session : LiveListener {
        var transport: LiveTransport? = null
        var ready = false
        override fun onOpen() = post {
            if (session === this) transport?.send(GeminiMessages.setup(model,
                (instruction() + " " + context()).trim(), search, form % 2 == 1, tools()))
        }
        override fun onText(text: String) = post { if (session === this) receive(text) }
        override fun onClosed(code: Int, reason: String) = post { if (session === this) closed(code, reason) }
    }

    private var session: Session? = null
    /** Forme du premier message : 1 et 3 = responseModalities à plat ; 2 et 3 = sans les actions. Avance à chaque refus. */
    private var form = 0
    private fun tools() = if (form < 2) functions else emptyList()
    private var micOn = false
    /** Question posée, réponse pas encore commencée. */
    private var waiting = false
    /** Le modèle est en train de produire du son. */
    private var replying = false
    /** Le son reçu appartient à une réponse que l'utilisateur vient de couper. */
    private var discard = false
    private var endPending = false
    private var closeSoon = false
    /** Action transmise : Gemini va encore dire un mot, ou se taire. */
    private var acted = false
    /** Actions déjà acceptées pour cette question : le modèle redemande parfois la même en boucle (constaté le 26/12). */
    private val doneTools = HashSet<String>()
    /** La réponse qui suit l'action est finie : toute répétition est ignorée en silence. */
    private var concluded = false
    private var toolCalls = 0
    /** Change à chaque prise de parole ou coupure : un renseignement arrivé trop tard est jeté. */
    private var turn = 0
    /** Un renseignement est en cours de recherche sur le téléphone. */
    private var searching = false
    /** À exécuter quand Gemini a fini de parler. Vidé si l'utilisateur coupe ou reprend la parole. */
    private val after = ArrayList<() -> Unit>()
    private var skip = 0
    private var chunk = ByteArray(CHUNK)
    private var fill = 0
    private var sentSamples = 0
    private var peak = 0
    private val pending = ArrayDeque<ByteArray>()
    private var micTimer: Future<*>? = null
    private var replyTimer: Future<*>? = null
    private var openTimer: Future<*>? = null
    private var idleTimer: Future<*>? = null
    private var st = GeminiState()

    private fun post(f: () -> Unit) {
        try {
            exec.execute { try { f() } catch (e: Exception) { fail("erreur interne ${e.javaClass.simpleName} : ${e.message}") } }
        } catch (_: RejectedExecutionException) {}
    }
    private fun later(ms: Long, f: () -> Unit): Future<*>? =
        try { exec.schedule({ post(f) }, ms, TimeUnit.MILLISECONDS) } catch (_: RejectedExecutionException) { null }

    private fun show(s: GeminiState) { if (s != st) { st = s; onState(s) } }

    // ---- côté Bolt ----

    override fun onVoiceStart(params: VoiceParams) {
        val hot = params.hotword
        post {
            idleTimer?.cancel(false); replyTimer?.cancel(false); micTimer?.cancel(false)
            if (replying) discard = true
            turn++; searching = false
            replying = false; acted = false; after.clear(); doneTools.clear(); concluded = false; toolCalls = 0
            micOn = true; waiting = true; endPending = false
            skip = if (hot) params.sampleRate * hotwordTrimMs / 1000 else 0
            fill = 0; pending.clear(); sentSamples = 0; peak = 0
            player.prepare()
            show(GeminiState("Je t'écoute…", true))
            if (session == null) open()
            micTimer = later(maxMicMs) {
                if (micOn) { log("GEMINI : ${maxMicMs / 1000} s d'écoute, on coupe le micro"); stopMic(); endInput() }
            }
        }
    }

    override fun onPcm(samples: ShortArray) {
        val copy = samples.copyOf()
        post {
            if (!micOn || !waiting) return@post
            for (v in copy) {
                if (skip > 0) { skip--; continue }
                sentSamples++; peak = maxOf(peak, kotlin.math.abs(v.toInt()))
                chunk[fill++] = v.toByte(); chunk[fill++] = (v.toInt() shr 8).toByte()
                if (fill == CHUNK) sendChunk()
            }
        }
    }

    override fun onVoiceEnd() = post { endInput() }

    private fun sendChunk() {
        if (fill == 0) return
        val b = chunk.copyOf(fill); fill = 0
        val s = session
        if (s != null && s.ready) s.transport?.send(GeminiMessages.audio(b))
        else { pending.addLast(b); while (pending.size > MAX_PENDING) pending.removeFirst() }
    }

    /** Fin du micro : bouton, réponse commencée, durée maximale ou perte de la liaison. */
    private fun endInput() {
        if (!micOn) return
        micOn = false
        micTimer?.cancel(false)
        if (waiting) {
            sendChunk()
            // Micro coupé à la main : sans ce silence, le serveur ne voit pas la fin de la phrase et ne répond pas
            // (constaté le 24/12 : 2 questions sur 2 sans réponse).
            repeat(SILENCE_CHUNKS) { chunk.fill(0); fill = CHUNK; sendChunk() }
            log("GEMINI : question envoyée, %.1f s, crête %d %%".format(sentSamples / 16000.0, peak * 100 / 32768))
        }
        val s = session ?: return
        if (s.ready) s.transport?.send(GeminiMessages.audioEnd()) else endPending = true
        if (waiting) {
            show(st.copy(status = "Gemini réfléchit…", thinking = true))
            replyTimer = later(replyMs) { if (waiting && !micOn) {
                log("GEMINI : paroles reconnues avant l'abandon : ${st.heard.length} caractères")
                fail("aucune réponse. La question était-elle audible ?")
            } }
        }
    }

    // ---- côté Gemini ----

    private fun open() {
        closeSoon = false
        val s = Session()
        session = s
        openTimer?.cancel(false)
        openTimer = later(openMs) { if (session === s && !s.ready) fail("connexion à Gemini trop longue") }
        s.transport = connect(s)
    }

    private fun receive(text: String) {
        val m = try { GeminiMessages.parse(text) } catch (e: Exception) { log("GEMINI : message illisible (${text.length} car.)"); return }
        val s = session ?: return
        if (m.ready && !s.ready) {
            s.ready = true
            openTimer?.cancel(false)
            log("GEMINI : session ouverte ($model)")
            while (pending.isNotEmpty()) s.transport?.send(GeminiMessages.audio(pending.removeFirst()))
            if (endPending) { endPending = false; s.transport?.send(GeminiMessages.audioEnd()) }
        }
        if (m.interrupted) { player.flush(); discard = false; replying = false }
        if (m.heard.isNotEmpty()) discard = false       // nouvelle question comprise : la suite la concerne
        if (m.heard.isNotEmpty()) show(st.copy(heard = st.heard + m.heard))
        if (!discard) {
            if (m.said.isNotEmpty()) show(st.copy(said = st.said + m.said))
            if (m.audio.isNotEmpty()) {
                if (waiting) {
                    waiting = false; acted = false
                    replyTimer?.cancel(false)
                    log("GEMINI : réponse reçue")
                    show(st.copy(status = "Gemini répond", thinking = false))
                    if (micOn) { stopMic(); endInput() }
                }
                replying = true
                m.audio.forEach(player::play)
            }
        }
        if (m.calls.isNotEmpty()) act(s, m.calls)
        if (m.generated || m.turnDone) {
            if (replying && !waiting) { player.finish(takeAfter()); concluded = doneTools.isNotEmpty(); rest("Prêt") }
            else if (acted && !searching && m.turnDone) { replyTimer?.cancel(false); replyTimer = later(quietMs) { settle() } }
            replying = false; discard = false
        }
        if (m.goAway) { closeSoon = true; if (!st.busy) closeSession() }
        // Réponse interrompue ou laissée en plan par le serveur : sans ce délai, la musique resterait en pause
        if (st.busy && !micOn && !waiting) {
            replyTimer?.cancel(false)
            replyTimer = later(replyMs) { if (st.busy && !micOn && !waiting) {
                log("GEMINI : la réponse ne se termine pas, on rend la main")
                replying = false; discard = false; after.clear(); player.finish(); rest("Prêt")
            } }
        }
    }

    /** Exécute les actions demandées. Seuls le nom de l'action et son succès vont au journal, jamais ce qui a été dit. */
    private fun act(s: Session, calls: List<GeminiMessages.Call>) {
        toolCalls += calls.size
        if (concluded && calls.all { it.name in doneTools } || toolCalls > MAX_CALLS) {
            log("GEMINI : action répétée, ignorée")
            s.transport?.send(GeminiMessages.toolResponse(calls.map { it to DONE }))
            discard = true
            if (toolCalls > MAX_CALLS) { log("GEMINI : répétitions en boucle, session fermée"); closeSession(); discard = false; if (waiting) { acted = true; settle() } }
            return
        }
        if (discard) {      // l'utilisateur vient de couper : ne plus rien lancer
            s.transport?.send(GeminiMessages.toolResponse(calls.map { it to mapOf("erreur" to "annulé par la personne") }))
            return
        }
        idleTimer?.cancel(false); replyTimer?.cancel(false)
        waiting = false
        if (micOn) { stopMic(); endInput() }
        waiting = true; acted = true
        show(st.copy(status = "Action…", busy = true, thinking = true))
        val lookups = HashMap<GeminiMessages.Call, () -> Map<String, Any?>>()
        val answers = calls.map { c ->
            if (c.name in doneTools) { log("GEMINI : action ${c.name} répétée, ignorée"); return@map c to DONE }
            val r = try { onTool(c.name, c.args) } catch (e: Exception) { log("ERR action ${c.name} : ${e.javaClass.simpleName}"); ToolResult.error("échec sur le téléphone") }
            r.lookup?.let { lookups[c] = it; return@map c to r.response }
            log("GEMINI : action ${c.name}, ${if ("erreur" in r.response) "refusée" else "acceptée"}")
            r.after?.let(after::add)
            if ("erreur" !in r.response) doneTools.add(c.name)
            c to r.response
        }
        if (lookups.isEmpty()) {
            s.transport?.send(GeminiMessages.toolResponse(answers))
            replyTimer = later(toolMs) { settle() }
        } else lookUp(s, answers, lookups)
    }

    /** Cherche les renseignements sans bloquer la session, puis attend la réponse parlée de Gemini. */
    private fun lookUp(s: Session, answers: List<Pair<GeminiMessages.Call, Map<String, Any?>>>, lookups: Map<GeminiMessages.Call, () -> Map<String, Any?>>) {
        val t = turn
        searching = true
        Thread({
            val full = answers.map { (c, r) ->
                val f = lookups[c] ?: return@map c to r
                c to try { f() } catch (e: Exception) { log("ERR action ${c.name} : ${e.javaClass.simpleName}"); ToolResult.error("échec sur le téléphone").response }
            }
            post {
                if (session !== s) return@post
                if (t != turn) { s.transport?.send(GeminiMessages.toolResponse(full.map { it.first to mapOf("erreur" to "annulé par la personne") })); return@post }
                searching = false
                for ((c, r) in full) if (c in lookups) log("GEMINI : renseignement ${c.name}, ${if ("erreur" in r) "indisponible" else "transmis"}")
                s.transport?.send(GeminiMessages.toolResponse(full))
                if (waiting) { acted = false; replyTimer?.cancel(false); replyTimer = later(replyMs) { if (waiting && !micOn) fail("aucune réponse après la recherche sur le téléphone") } }
            }
        }, "bolt-recherche").apply { isDaemon = true }.start()
    }

    /** Gemini n'a rien ajouté après l'action : on la lance quand même. */
    private fun settle() {
        if (!acted) return
        acted = false; waiting = false; concluded = true
        player.finish(takeAfter()); rest("Prêt")
    }

    private fun takeAfter(): () -> Unit { val l = after.toList(); after.clear(); return { l.forEach { it() } } }

    private fun rest(status: String) {
        show(st.copy(status = status, busy = false, thinking = false, error = false))
        idleTimer?.cancel(false)
        idleTimer = later(if (closeSoon) 0 else idleMs) { if (!micOn && !waiting) { closeSession(); log("GEMINI : session fermée") } }
    }

    private fun closed(code: Int, reason: String) {
        val early = session?.ready == false
        session = null
        openTimer?.cancel(false)
        val key = GeminiMessages.explain(code, reason).startsWith("clé")
        if (early && code in listOf(1007, 1008) && !key && form < (if (functions.isEmpty()) 1 else 3)) {
            form++
            log("GEMINI : format refusé, essai n° ${form + 1}" + if (form >= 2) ", sans les actions sur le téléphone" else "")
            open(); return
        }
        if (micOn || waiting || replying) fail(GeminiMessages.explain(code, reason) + " (code $code${if (reason.isEmpty()) "" else ", $reason"})")
        else { if (st.busy) player.finish(); show(st.copy(status = "Prêt", busy = false, thinking = false)) }
    }

    private fun fail(why: String) {
        log("ERR GEMINI : $why")
        val taken = waiting && !replying && toolCalls == 0 && rescue()
        if (micOn && !taken) stopMic()
        micOn = false; waiting = false; replying = false; discard = false; endPending = false; acted = false; after.clear()
        pending.clear(); fill = 0
        listOf(micTimer, replyTimer, openTimer, idleTimer).forEach { it?.cancel(false) }
        closeSession()
        if (taken) { st = GeminiState(); return }
        player.finish()
        show(st.copy(status = "Erreur : $why", busy = false, thinking = false, error = true))
    }

    private fun closeSession() { val s = session; session = null; openTimer?.cancel(false); s?.transport?.close() }

    /** Fait taire Gemini : coupe la réponse en cours, ou annule la question si la réponse n'a pas commencé. */
    fun silence() = post {
        turn++; searching = false
        acted = false; after.clear(); concluded = true
        if (micOn || waiting) {
            log("GEMINI : question annulée")
            if (micOn) stopMic()
            micOn = false; waiting = false; endPending = false; replying = false; discard = false
            pending.clear(); fill = 0
            listOf(micTimer, replyTimer).forEach { it?.cancel(false) }
            closeSession()                      // sinon la réponse à la question annulée arriverait quand même
        } else {
            log("GEMINI : réponse coupée")
            if (replying) discard = true
            replying = false
        }
        player.flush(); player.finish()
        rest("Prêt")
    }

    /** Arrêt définitif. */
    fun shutdown() {
        post { if (micOn) stopMic(); micOn = false; waiting = false; closeSession(); player.flush(); player.finish() }
        exec.shutdown()
    }

    private companion object {
        const val CHUNK = 3200          // 100 ms à 16 kHz, 16 bits
        const val MAX_PENDING = 215     // 20 s de question + le silence final
        const val MAX_CALLS = 6
        val DONE = mapOf<String, Any?>("resultat" to "déjà fait, ne rappelle pas cette fonction")
        const val SILENCE_CHUNKS = 12   // 1,2 s, au-delà des 800 ms de silenceDurationMs
    }
}
