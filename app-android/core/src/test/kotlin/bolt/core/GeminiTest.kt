package bolt.core

import org.junit.Assert.*
import org.junit.Test
import java.util.Base64
import java.util.Collections

class GeminiTest {
    private val ev: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val logs: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val sent: MutableList<Map<*, *>> = Collections.synchronizedList(ArrayList())
    @Volatile private var peer: LiveListener? = null
    @Volatile private var opens = 0
    @Volatile private var state = GeminiState()
    private var autoSetup = true
    @Volatile private var saves = false
    @Volatile private var slow = 60L

    private fun bridge(reply: Long = 12_000, idle: Long = 90_000, mic: Long = 20_000, open: Long = 10_000,
        functions: List<Map<String, Any?>> = emptyList(), tool: Long = 6_000) = GeminiBridge(
        connect = { l ->
            opens++; peer = l
            Thread { l.onOpen() }.start()
            object : LiveTransport {
                override fun send(text: String) {
                    val m = Json.parse(text) as Map<*, *>; sent.add(m)
                    if ("setup" in m && autoSetup) Thread { l.onText("""{"setupComplete":{}}""") }.start()
                }
                override fun close() { ev.add("close") }
            }
        },
        player = object : ReplyPlayer {
            override fun prepare() { ev.add("prepare") }
            override fun play(pcm: ByteArray) { ev.add("play" + pcm.size) }
            override fun flush() { ev.add("flush") }
            override fun finish(then: () -> Unit) { ev.add("finish"); then() }
        },
        rescue = { ev.add("rescue"); saves }, stopMic = { ev.add("stopMic") }, model = "gemini-live-1", log = { logs.add(it) }, onState = { state = it },
        functions = functions, toolMs = tool, quietMs = 40,
        onTool = { n, a -> ev.add("tool:$n:${a["name"]}"); if (n == PhoneTools.WHERE) ToolResult.info { Thread.sleep(slow); if (slow == 13L) error("x"); mapOf("adresse" to "ici") } else if (a["name"] == "x") ToolResult.error("introuvable") else ToolResult.ok("ok") { ev.add("fait") } },
        replyMs = reply, idleMs = idle, maxMicMs = mic, openMs = open)

    private fun until(what: String, c: () -> Boolean) { val t = System.nanoTime(); while (!c()) { if (System.nanoTime() - t > 4e9) fail("délai : $what $ev $logs envoyés=${sent.size} ouvertures=$opens $state"); Thread.sleep(3) } }
    private fun pcm(ms: Int) = ShortArray(16 * ms) { (it % 1000).toShort() }
    private fun audioMs() = sent.toTypedArray().mapNotNull { ((it["realtimeInput"] as? Map<*, *>)?.get("audio") as? Map<*, *>)?.get("data") as? String }.sumOf { Base64.getDecoder().decode(it).size } / 32
    private fun ends() = sent.toTypedArray().count { (it["realtimeInput"] as? Map<*, *>)?.get("audioStreamEnd") == true }
    private fun audio(n: Int) = """{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"${Base64.getEncoder().encodeToString(ByteArray(n))}"}}]}}}"""
    private val hot = VoiceParams(raw = listOf(ProtoField(10, 0, 1)))
    private val done = """{"serverContent":{"generationComplete":true}}"""

    @Test fun hotwordQuestionAndAnswer() {
        val b = bridge()
        b.onVoiceStart(hot); repeat(30) { b.onPcm(pcm(100)) }
        until("son envoyé sans le mot-clé") { audioMs() == 1800 }
        assertTrue("setup" in sent[0])
        peer!!.onText("""{"serverContent":{"inputTranscription":{"text":"Quelle heure"}}}""")
        peer!!.onText(audio(960)); peer!!.onText(audio(480))
        until("micro coupé") { "stopMic" in ev && ends() == 1 }
        b.onPcm(pcm(100)); b.onVoiceEnd()
        peer!!.onText(done); peer!!.onText("""{"serverContent":{"turnComplete":true}}""")
        until("fin") { !state.busy && "finish" in ev }
        assertEquals(listOf("prepare", "stopMic", "play960", "play480", "finish"), ev.toList())
        assertEquals("Quelle heure", state.heard); assertEquals(1800, audioMs()); assertEquals(1, ends())
        assertTrue("les paroles ne vont pas dans le journal", logs.toTypedArray().none { "heure" in it })
        // question de suite : même session, rien à retirer
        b.onVoiceStart(VoiceParams()); b.onPcm(pcm(250)); b.onVoiceEnd()
        until("suite") { ends() == 2 }
        assertEquals(1, opens); assertEquals(2050 + 1200, audioMs())
        b.shutdown()
    }

    /** Le son capté avant l'ouverture de la session n'est pas perdu, et l'ordre est respecté. */
    @Test fun audioBeforeSetupIsKept() {
        autoSetup = false
        val b = bridge(); b.onVoiceStart(VoiceParams()); b.onPcm(pcm(1000)); b.onVoiceEnd()
        until("setup") { sent.size == 1 }; Thread.sleep(50); assertEquals(1, sent.size)
        peer!!.onText("""{"setupComplete":{}}""")
        until("tout") { ends() == 1 }
        assertEquals(1000 + 1200, audioMs()); assertEquals(true, (sent.last()["realtimeInput"] as Map<*, *>)["audioStreamEnd"])
        b.shutdown()
    }

    /** « OK Google » pendant une réponse : la suite de l'ancienne réponse est jetée. */
    @Test fun bargeIn() {
        val b = bridge(); b.onVoiceStart(VoiceParams()); b.onPcm(pcm(200)); b.onVoiceEnd(); until("fin 1") { ends() == 1 }
        peer!!.onText(audio(10)); until("réponse") { "play10" in ev }
        b.onVoiceStart(hot); until("prêt") { ev.toTypedArray().count { it == "prepare" } == 2 }
        peer!!.onText(audio(20)); peer!!.onText("""{"serverContent":{"interrupted":true}}"""); peer!!.onText("""{"serverContent":{"turnComplete":true}}""")
        b.onPcm(pcm(1500)); b.onVoiceEnd(); peer!!.onText(audio(30)); until("nouvelle réponse") { "play30" in ev }
        assertFalse("play20" in ev); b.shutdown()
    }

    /** Le serveur s'interrompt, ou se tait en pleine réponse : la musique est rendue et l'action prévue ne part pas. */
    @Test fun unfinishedReplyGivesBack() {
        for (cut in listOf("""{"serverContent":{"interrupted":true}}""", "")) {
            ev.clear(); state = GeminiState(); sent.clear()
            val b = bridge(reply = 150); b.onVoiceStart(VoiceParams()); b.onPcm(pcm(200)); b.onVoiceEnd(); until("envoi") { ends() == 1 }
            peer!!.onText(audio(10)); until("réponse") { "play10" in ev }
            if (cut.isNotEmpty()) { peer!!.onText(cut); peer!!.onText("""{"serverContent":{"turnComplete":true}}""") }
            until("rendu") { "finish" in ev && !state.busy }
            assertFalse(state.error); b.shutdown()
        }
    }

    @Test fun fallbackFormatThenClearError() {
        autoSetup = false
        val b = bridge(); b.onVoiceStart(VoiceParams()); b.onPcm(pcm(300))
        until("1er format") { sent.size == 1 }
        peer!!.onClosed(1007, "Unknown name"); until("2e format") { sent.size == 2 }
        val s = sent[1]["setup"] as Map<*, *>; assertEquals(listOf("AUDIO"), s["responseModalities"]); assertFalse("generationConfig" in s)
        peer!!.onClosed(1007, "API key not valid"); until("erreur") { state.status.startsWith("Erreur : clé d'API refusée") }
        assertTrue("stopMic" in ev); assertEquals("finish", ev.last()); assertEquals(2, opens); b.shutdown()
    }

    @Test fun timeouts() {
        var b = bridge(reply = 80); b.onVoiceStart(VoiceParams()); b.onPcm(pcm(100)); b.onVoiceEnd()
        until("sans réponse") { state.status.contains("aucune réponse") }; b.shutdown(); ev.clear()
        b = bridge(mic = 80); b.onVoiceStart(VoiceParams()); until("écoute bornée") { "stopMic" in ev }; b.shutdown()
        autoSetup = false
        b = bridge(open = 80); b.onVoiceStart(VoiceParams()); until("ouverture bornée") { state.status.contains("trop longue") }; b.shutdown()
        autoSetup = true; ev.clear(); sent.clear()
        b = bridge(idle = 80); b.onVoiceStart(VoiceParams()); b.onPcm(pcm(100)); b.onVoiceEnd(); until("envoi") { ends() > 0 }
        peer!!.onText(audio(4)); peer!!.onText(done); until("fermée au repos") { "close" in ev }
        val n = opens; b.onVoiceStart(VoiceParams()); until("rouverte") { opens == n + 1 }; b.shutdown()
    }

    @Test fun jsonAndModels() {
        val v = mapOf("a" to listOf(1.5, true, null, "é\"\\\n\u0001"), "b" to emptyMap<String, Any?>())
        assertEquals(v, Json.parse(Json.write(v)))
        assertEquals("é😀/", Json.parse("\"\\u00e9\\ud83d\\ude00\\/\""))
        for (bad in listOf("", "{", "{\"a\":}", "[1,]", "\"\\u12", "tru", "{} x")) try { Json.parse(bad); fail(bad) } catch (_: IllegalArgumentException) {}
        val l = """{"models":[{"name":"models/gemini-4-live","supportedGenerationMethods":["bidiGenerateContent"]},{"name":"models/x","supportedGenerationMethods":["generateContent"]},
          {"name":"models/gemini-4-live-translate","supportedGenerationMethods":["bidiGenerateContent"]},{"name":"models/gemini-live-1","supportedGenerationMethods":["bidiGenerateContent"]}]}"""
        assertEquals(listOf("gemini-live-1", "gemini-4-live"), GeminiMessages.liveModels(l))
        assertTrue(VoiceParams.fromProto(Hex.decode("08 01 10 02 18 00 20 80 7d 28 08 30 10 38 18 40 00 48 00 50 01"))!!.hotword)
        assertFalse(VoiceParams.fromProto(Hex.decode("08 00 10 02 18 00 20 80 7d 28 08 30 10 38 18 40 00 48 00 50 00"))!!.hotword)
    }

    /** Micro coupé à la main : la question est suivie d'assez de silence pour que le serveur la considère finie. */
    @Test fun manualStopIsFollowedBySilence() {
        val b = bridge(); b.onVoiceStart(VoiceParams()); b.onPcm(pcm(1000)); b.onVoiceEnd(); until("fin") { ends() == 1 }
        val all = sent.toTypedArray().mapNotNull { ((it["realtimeInput"] as? Map<*, *>)?.get("audio") as? Map<*, *>)?.get("data") as? String }
            .fold(ByteArray(0)) { a, x -> a + Base64.getDecoder().decode(x) }
        assertEquals(2200 * 32, all.size); assertTrue(all.drop(1000 * 32).all { it == 0.toByte() }); assertTrue(all.take(1000 * 32).any { it != 0.toByte() })
        assertTrue(logs.toTypedArray().any { "question envoyée, 1" in it }); b.shutdown()
    }

    @Test fun silenceCutsReplyAndCancelsQuestion() {
        val b = bridge(); b.onVoiceStart(VoiceParams()); b.onPcm(pcm(200)); b.onVoiceEnd(); until("fin 1") { ends() == 1 }
        peer!!.onText(audio(10)); until("réponse") { "play10" in ev }
        b.silence(); until("coupée") { ev.lastOrNull() == "finish" && !state.busy }
        peer!!.onText(audio(20)); peer!!.onText(done)
        // la session reste ouverte, la question suivante reçoit bien sa réponse
        b.onVoiceStart(VoiceParams()); b.onPcm(pcm(200)); b.onVoiceEnd(); until("fin 2") { ends() == 2 }
        peer!!.onText(audio(30)); until("réponse 2") { "play30" in ev }
        assertFalse("play20" in ev); assertEquals(1, opens); peer!!.onText(done); until("repos") { !state.busy }
        // annulation pendant l'écoute : micro coupé, session fermée, rien ne se joue
        b.onVoiceStart(VoiceParams()); b.onPcm(pcm(200)); val old = peer!!
        b.silence(); until("annulée") { "stopMic" in ev && "close" in ev && !state.busy }
        b.onVoiceEnd(); old.onText(audio(40)); Thread.sleep(60); assertFalse("play40" in ev); assertEquals(2, ends())
        b.onVoiceStart(VoiceParams()); until("nouvelle session") { opens == 2 }; b.shutdown()
    }

    @Test fun doublePressAndSounds() {
        fun k(h: String) = BoltEvents.kind(MessageReassembler().feed(Hex.decode(h)).single())
        assertEquals(BoltEvents.Kind.DOUBLE, k("01 09 00 04 0a 02 1d 1e")); assertEquals(BoltEvents.Kind.PRESS, k("01 09 00 04 0a 02 01 02"))
        for (m in listOf(BoltEvents.SOUND_START, BoltEvents.SOUND_END)) {
            assertNull(RawGuard.refusal(m)); assertEquals("08/0d", MessageReassembler().feed(m).single().tag)
        }
    }

    /** Tableau « Button Controls » du manuel. */
    @Test fun manualGestures() {
        val idle = Activity(); val l = BoltEvents.Kind.LONG; val s = BoltEvents.Kind.SHORT; val d = BoltEvents.Kind.DOUBLE
        assertEquals(Action.TALK, Gestures.action(l, idle)); assertEquals(Action.TALK, Gestures.action(l, Activity(assistantBusy = true)))
        assertEquals(Action.NONE, Gestures.action(l, Activity(listening = true))); assertEquals(Action.NONE, Gestures.action(l, Activity(muted = true)))
        assertEquals(Action.NONE, Gestures.action(s, idle)); assertEquals(Action.NONE, Gestures.action(s, Activity(muted = true)))
        for (a in listOf(Activity(listening = true), Activity(assistantBusy = true))) assertEquals(Action.STOP, Gestures.action(s, a))
        assertEquals(Action.MUTE, Gestures.action(d, idle)); assertEquals(Action.UNMUTE, Gestures.action(d, Activity(muted = true)))
        assertEquals(Action.NONE, Gestures.action(BoltEvents.Kind.PRESS, idle)); assertEquals(Action.NONE, Gestures.action(BoltEvents.Kind.HOTWORD, idle))
    }

    /** En appel, le Bolt transmet quand même le double appui : il ne doit ni couper ni rétablir le micro de l'appli. */
    @Test fun doublePressIgnoredDuringCall() {
        val d = BoltEvents.Kind.DOUBLE
        for (a in listOf(Activity(), Activity(muted = true), Activity(listening = true))) assertEquals(Action.NONE, Gestures.action(d, a, inCall = true))
        assertEquals(Action.MUTE, Gestures.action(d, Activity(), inCall = false))
        assertTrue(Gestures.duringCall(true, null, 0)); assertFalse(Gestures.duringCall(false, null, 500))
        assertTrue(Gestures.duringCall(false, 10_000, 11_999)); assertFalse(Gestures.duringCall(false, 10_000, 12_000))
    }

    @Test fun ledMessages() {
        assertEquals("08 0c 00 05 08 02 12 01 07", Hex.encode(Led.OFF.message))
        assertEquals("08 0c 00 07 08 02 12 03 00 01 04", Hex.encode(Led.MUTED.message))
        for (x in Led.values()) {
            assertNull(RawGuard.refusal(x.message)); val m = MessageReassembler().feed(x.message).single(); assertEquals("08/0c", m.tag)
            val f = Proto.parse(m.payload)!!; assertEquals(2L, f[0].varint); assertTrue(f[1].bytes!!.size in listOf(1, 3))
        }
        assertEquals(Led.MUTED, Gestures.led(Activity(muted = true, assistantBusy = true), true, false))
        assertEquals(Led.THINKING, Gestures.led(Activity(assistantBusy = true), true, false)); assertEquals(Led.OFF, Gestures.led(Activity(), false, false))
    }

    private fun call(id: String, nom: String) = """{"toolCall":{"functionCalls":[{"id":"$id","name":"call_contact","args":{"name":"$nom"}}]}}"""
    private fun answers() = sent.toTypedArray().mapNotNull { (it["toolResponse"] as? Map<*, *>)?.get("functionResponses") as? List<*> }.map { it[0] as Map<*, *> }

    /** L'action ne part qu'après la dernière syllabe de la réponse ; le nom n'est pas dans le journal. */
    @Test fun toolRunsAfterReply() {
        val b = bridge(functions = PhoneTools.declarations); b.onVoiceStart(VoiceParams()); b.onPcm(pcm(300)); until("setup") { sent.isNotEmpty() && audioMs() == 300 }
        val setup = sent[0]["setup"] as Map<*, *>
        assertEquals(PhoneTools.declarations.size, (((setup["tools"] as List<*>)[0] as Map<*, *>)["functionDeclarations"] as List<*>).size)
        assertTrue("appelle my_location" in setup["systemInstruction"].toString())
        peer!!.onText(call("c1", "Marie")); until("réponse envoyée") { answers().size == 1 }
        assertEquals("c1", answers()[0]["id"]); assertEquals(mapOf("resultat" to "ok"), answers()[0]["response"])
        assertTrue("stopMic" in ev); assertEquals(1, ends()); assertEquals("pas de silence ajouté", 300, audioMs())
        peer!!.onText(audio(10)); until("voix") { "play10" in ev }; assertFalse("fait" in ev)
        peer!!.onText(done); until("fait") { "fait" in ev }; peer!!.onText("""{"serverContent":{"turnComplete":true}}"""); Thread.sleep(80)
        assertEquals(1, ev.toTypedArray().count { it == "fait" }); assertTrue(ev.indexOf("finish") < ev.indexOf("fait")); assertFalse(state.busy)
        assertTrue(logs.toTypedArray().none { "Marie" in it }); b.shutdown()
    }

    @Test fun toolWithoutVoiceStillRuns() {
        var b = bridge(functions = PhoneTools.declarations); b.onVoiceStart(VoiceParams()); b.onVoiceEnd(); until("fin") { ends() == 1 }
        peer!!.onText(call("a", "Marie")); peer!!.onText("""{"serverContent":{"turnComplete":true}}"""); until("fait") { "fait" in ev && !state.busy }; b.shutdown()
        ev.clear(); b = bridge(functions = PhoneTools.declarations, tool = 60); b.onVoiceStart(VoiceParams()); b.onVoiceEnd(); until("fin") { ends() == 2 }
        peer!!.onText(call("b", "Marie")); until("fait 2") { "fait" in ev && !state.busy }; assertFalse(state.error); b.shutdown()
    }

    /** Phrase dite avant l'appel de fonction, puis suite après la réponse : une seule action, à la toute fin. */
    @Test fun speechBeforeTool() {
        val b = bridge(functions = PhoneTools.declarations); b.onVoiceStart(VoiceParams()); b.onVoiceEnd(); until("fin") { ends() == 1 }
        peer!!.onText(audio(10)); peer!!.onText(call("a", "Marie")); peer!!.onText(done); until("outil") { answers().size == 1 }
        Thread.sleep(30); assertFalse("fait" in ev)
        peer!!.onText(audio(20)); peer!!.onText(done); until("fait") { "fait" in ev && !state.busy }
        assertTrue(ev.indexOf("play20") < ev.indexOf("fait")); b.shutdown()
    }

    @Test fun cancelledToolNeverRuns() {
        val b = bridge(functions = PhoneTools.declarations); b.onVoiceStart(VoiceParams()); b.onVoiceEnd(); until("fin") { ends() == 1 }
        peer!!.onText(call("a", "Marie")); peer!!.onText(audio(10)); until("voix") { "play10" in ev }
        b.silence(); until("coupé") { !state.busy }; peer!!.onText(done)
        // nouvelle question pendant la réponse : l'action en attente tombe aussi
        b.onVoiceStart(VoiceParams()); b.onVoiceEnd(); until("fin 2") { ends() == 2 }
        peer!!.onText(call("b", "Marie")); peer!!.onText(audio(20)); until("voix 2") { "play20" in ev }
        b.onVoiceStart(VoiceParams()); peer!!.onText(call("c", "Marie")); until("refus") { answers().size == 3 }
        assertTrue("erreur" in (answers()[2]["response"] as Map<*, *>)); Thread.sleep(60); assertFalse("fait" in ev); b.shutdown()
    }

    @Test fun refusedToolsFallBack() {
        autoSetup = false
        val b = bridge(functions = PhoneTools.declarations); b.onVoiceStart(VoiceParams())
        for (i in 1..3) { until("forme $i") { sent.size == i }; peer!!.onClosed(1007, "Unknown name") }
        until("sans actions") { sent.size == 4 }
        assertTrue("tools" in (sent[1]["setup"] as Map<*, *>)); assertFalse("tools" in (sent[2]["setup"] as Map<*, *>))
        assertTrue("ne peux ni téléphoner" in sent[2].toString()); b.shutdown()
    }

    /** Journal du 26/12 : trois fois la même action avant la réponse, puis encore après. Une seule doit partir. */
    @Test fun repeatedToolRunsOnce() {
        val b = bridge(functions = PhoneTools.declarations); b.onVoiceStart(VoiceParams()); b.onVoiceEnd(); until("fin") { ends() == 1 }
        for (i in 1..3) peer!!.onText(call("r$i", "Marie"))
        peer!!.onText(audio(10)); peer!!.onText(done); until("fait") { "fait" in ev }
        peer!!.onText(call("r4", "Marie")); peer!!.onText(audio(20)); peer!!.onText(done); until("4 réponses") { answers().size == 4 }
        for (i in 5..7) peer!!.onText(call("r$i", "Marie")); until("fermée") { "close" in ev }; Thread.sleep(60)
        assertEquals(1, ev.toTypedArray().count { it == "fait" }); assertEquals(1, ev.toTypedArray().count { it.startsWith("tool:") })
        assertFalse("la répétition reste muette", "play20" in ev); assertFalse(state.busy)
        // la question suivante a de nouveau droit à l'action
        b.onVoiceStart(VoiceParams()); b.onVoiceEnd(); until("fin 2") { ends() == 2 }
        peer!!.onText(call("n", "Marie")); peer!!.onText(audio(30)); peer!!.onText(done); until("refait") { ev.toTypedArray().count { it == "fait" } == 2 }; b.shutdown()
    }

    /** Une action refusée peut être redemandée, mais pas sans fin. */
    @Test fun failingToolLoopStops() {
        val b = bridge(functions = PhoneTools.declarations); b.onVoiceStart(VoiceParams()); b.onVoiceEnd(); until("fin") { ends() == 1 }
        for (i in 1..9) peer!!.onText(call("e$i", "x")); until("fermée") { "close" in ev && !state.busy }
        assertEquals(6, ev.toTypedArray().count { it.startsWith("tool:") }); b.shutdown()
    }


    @Test fun contacts() {
        fun c(n: String, vararg p: ContactPhone) = Contact(n, if (p.isEmpty()) listOf(ContactPhone("0", "mobile", false)) else p.toList())
        val l = listOf(c("Marie Dupont"), c("Marie Martin"), c("Théo"), c("Jean-Luc Bœuf"), c("Maman 😀"), c("Christophe Petit"), c("Sans numéro").copy(phones = emptyList()),
            c("Dr. Paul Noël", ContactPhone("1", "work", false)), c("paul noel DR", ContactPhone("2", "mobile", false)))
        fun f(s: String) = ContactMatch.find(s, l)
        assertEquals("Théo", (f("théo") as ContactMatch.One).contact.name); assertEquals("Marie Dupont", (f("Dupont Marie") as ContactMatch.One).contact.name)
        assertEquals("Maman 😀", (f("maman") as ContactMatch.One).contact.name); assertEquals("Jean-Luc Bœuf", (f("jean luc") as ContactMatch.One).contact.name)
        assertEquals(listOf("Marie Dupont", "Marie Martin"), (f("Marie") as ContactMatch.Several).names)
        // ressemblance ou début de mot : jamais d'appel direct
        assertEquals(listOf("Théo"), (f("Téo") as ContactMatch.Close).names); assertEquals(listOf("Christophe Petit"), (f("Chris") as ContactMatch.Close).names)
        assertEquals(listOf("Marie Dupont"), (f("Marie Dupond") as ContactMatch.Close).names)
        for (x in listOf("Zinedine", "", "??", "sans numéro")) assertEquals(ContactMatch.None, f(x))
        val two = c("A", ContactPhone("1", "home", false), ContactPhone("2", "mobile", false), ContactPhone("3", "work", true))
        assertEquals("3", ContactMatch.phone(two, null)!!.number); assertEquals("1", ContactMatch.phone(two, "home")!!.number)
        assertNull(ContactMatch.phone(c("B"), "work")); assertEquals("2", ContactMatch.phone(two.copy(phones = two.phones.take(2)), null)!!.number)
    }

    @Test fun appNames() {
        val l = listOf("Plexamp", "Plex", "YouTube", "YouTube Music", "Maps", "Musique", "Home Assistant")
        fun f(s: String) = when (val r = ContactMatch.app(s, l)) { is ContactMatch.One -> r.contact.name; is ContactMatch.Close -> "?" + r.names[0]; is ContactMatch.Several -> "+"; else -> "-" }
        assertEquals("Plexamp", f("plexamp")); assertEquals("Plexamp", f("Plex Amp")); assertEquals("Plex", f("Plex")); assertEquals("YouTube", f("you tube"))
        assertEquals("YouTube Music", f("youtube music")); assertEquals("?Plexamp", f("Plexam")); assertEquals("Home Assistant", f("home assistant")); assertEquals("-", f("Netflix")); assertEquals("-", f(""))
    }

    private fun where(id: String) = """{"toolCall":{"functionCalls":[{"id":"$id","name":"my_location","args":{}}]}}"""

    /** La recherche ne bloque pas la session ; Gemini peut la redemander, et l'absence de réponse est une erreur visible. */
    @Test fun lookupThenSpokenAnswer() {
        val b = bridge(functions = PhoneTools.declarations, tool = 20, reply = 400); b.onVoiceStart(VoiceParams()); b.onVoiceEnd(); until("fin") { ends() == 1 }
        peer!!.onText(where("p1")); peer!!.onText("""{"serverContent":{"turnComplete":true}}"""); Thread.sleep(20); assertEquals(0, answers().size)
        until("position") { answers().size == 1 }; assertEquals(mapOf("adresse" to "ici"), answers()[0]["response"]); Thread.sleep(80); assertTrue("attend la réponse", state.busy)
        peer!!.onText(where("p2")); until("encore") { answers().size == 2 }; assertEquals(mapOf("adresse" to "ici"), answers()[1]["response"])
        peer!!.onText(audio(10)); peer!!.onText(done); until("repos") { "finish" in ev && !state.busy }; assertFalse(state.error); assertTrue(logs.toTypedArray().none { "ici" in it })
        b.onVoiceStart(VoiceParams()); b.onVoiceEnd(); until("fin 2") { ends() == 2 }; slow = 13; peer!!.onText(where("p3")); until("échec transmis") { answers().size == 3 }
        assertTrue("erreur" in (answers()[2]["response"] as Map<*, *>)); until("sans réponse") { state.error }; b.shutdown()
    }

    /** Nouvelle question pendant la recherche : le renseignement n'est pas transmis. */
    @Test fun lateLookupIsDropped() {
        slow = 150
        val b = bridge(functions = PhoneTools.declarations); b.onVoiceStart(VoiceParams()); b.onVoiceEnd(); until("fin") { ends() == 1 }
        peer!!.onText(where("p")); until("lancée") { ev.any { it.startsWith("tool:") } }; b.onVoiceStart(VoiceParams())
        until("annulé") { answers().size == 1 }; assertTrue("erreur" in (answers()[0]["response"] as Map<*, *>)); assertTrue(state.busy); assertFalse(state.error); b.shutdown()
    }

    /** Panne pendant que la personne parle : le téléphone prend le relais, le micro reste ouvert et aucune erreur ne s'affiche. */
    @Test fun failureHandsOverToPhone() {
        saves = true; autoSetup = false
        val b = bridge(functions = PhoneTools.declarations); b.onVoiceStart(VoiceParams()); b.onPcm(pcm(100)); until("ouverte") { sent.isNotEmpty() }
        peer!!.onClosed(0, "réseau"); until("relais") { "rescue" in ev }; Thread.sleep(40)
        assertFalse("stopMic" in ev); assertFalse("finish" in ev); assertFalse(state.error); b.onVoiceEnd()
        // question suivante, réseau revenu
        autoSetup = true; ev.clear(); b.onVoiceStart(VoiceParams()); b.onPcm(pcm(100)); b.onVoiceEnd(); until("reprise") { ends() == 1 }
        peer!!.onText(audio(10)); peer!!.onText(done); until("repos") { !state.busy && "finish" in ev }; assertFalse("rescue" in ev)
        // action déjà lancée puis panne : surtout ne pas la refaire
        b.onVoiceStart(VoiceParams()); b.onVoiceEnd(); until("fin 2") { ends() == 2 }; peer!!.onText(call("z", "Marie")); until("outil") { answers().size == 1 }
        peer!!.onClosed(0, "réseau"); until("erreur") { state.error }; assertFalse("rescue" in ev); b.shutdown()
    }
}
