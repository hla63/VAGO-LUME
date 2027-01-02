package bolt.app

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import bolt.core.Action
import bolt.core.Activity
import bolt.core.BoltEvents
import bolt.core.Gestures
import bolt.core.Handshake
import bolt.core.Led
import bolt.core.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Gestes et voyants du manuel d'origine. */
object Controls {
    val muted = MutableStateFlow(false)
    val leds = MutableStateFlow(true)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var ready = false
    private var audio: AudioManager? = null
    @Volatile private var callEndedAt: Long? = null

    private fun activity() = Activity(muted.value, BoltEngine.state.value.streaming, Gemini.state.value.busy || Gemini.speaking.value || Speaker.speaking.value)

    /** Vrai s'il faut attendre avant d'ouvrir une appli à l'écran. */
    fun busy() = duringCall() || GuidedTest.hold.value || activity().copy(muted = false) != Activity()

    /** Appel en cours, qui sonne ou tout juste terminé. Le mode audio d'Android suffit : aucune autorisation à demander. */
    private fun duringCall() = Gestures.duringCall((audio?.mode ?: AudioManager.MODE_NORMAL) != AudioManager.MODE_NORMAL, callEndedAt, SystemClock.elapsedRealtime())

    @Synchronized fun init(ctx: Context) {
        if (ready) return
        ready = true
        val app = ctx.applicationContext
        val p = app.getSharedPreferences("controls", Context.MODE_PRIVATE)
        leds.value = p.getBoolean("leds", true)
        Speaker.init(app)
        audio = app.getSystemService(AudioManager::class.java)?.also { am ->
            var before = am.mode
            am.addOnModeChangedListener(app.mainExecutor) { mode ->
                if (mode == AudioManager.MODE_NORMAL && before != AudioManager.MODE_NORMAL) callEndedAt = SystemClock.elapsedRealtime()
                // Sonnerie ou appel : Gemini se tait, et le micro du Bolt se ferme
                val starts = before == AudioManager.MODE_NORMAL && mode != AudioManager.MODE_NORMAL
                before = mode
                if (starts && !GuidedTest.hold.value && activity().copy(muted = false) != Activity()) { BoltEngine.log(tr("APPEL : Gemini s'arrête", "CALL: Gemini stops")); stopAll() }
            }
        }
        BoltEngine.onLost = { Car.parked(app) }
        BoltEngine.onGesture = { k -> scope.launch { gesture(k) } }
        BoltEngine.acceptVoice = { if (GuidedTest.hold.value) true else if (muted.value) false else { Speaker.stop(); true } }
        scope.launch { showLeds() }
    }

    fun setLeds(ctx: Context, on: Boolean) {
        leds.value = on
        ctx.getSharedPreferences("controls", Context.MODE_PRIVATE).edit().putBoolean("leds", on).apply()
    }

    private fun gesture(k: BoltEvents.Kind) {
        if (GuidedTest.hold.value) { GuidedTest.gesture(k); return }     // le test guidé attend ce geste
        val inCall = duringCall()
        when (Gestures.action(k, activity(), inCall)) {
            Action.TALK -> { Speaker.stop(); BoltEngine.sendRaw(false, Handshake.MIC_START) }
            Action.STOP -> stopAll()
            Action.MUTE -> setMuted(true)
            Action.UNMUTE -> setMuted(false)
            Action.NONE -> when {
                k == BoltEvents.Kind.DOUBLE && inCall -> BoltEngine.log(tr("Double appui ignoré pendant un appel", "Double press ignored during a call"))
                k == BoltEvents.Kind.LONG && muted.value -> BoltEngine.log(tr("Micro coupé : double appui pour le rétablir", "Microphone muted: double press to unmute"))
            }
        }
    }

    /** Fait taire Gemini et les annonces, et ferme le micro : comme un appui sur le Bolt. */
    fun stopAll() {
        Accord.cancel()
        Speaker.stop()
        if (BoltEngine.state.value.streaming) BoltEngine.sendRaw(false, Handshake.MIC_STOP)
        Gemini.silence()
    }

    /** Ouvre le micro comme un appui maintenu. Faux si ce n'est pas possible. */
    fun listen(): Boolean {
        if (muted.value || GuidedTest.hold.value || duringCall() || !BoltEngine.state.value.voiceUp) return false
        BoltEngine.sendRaw(false, Handshake.MIC_START)
        return true
    }

    fun setMuted(on: Boolean) {
        muted.value = on
        BoltEngine.log(if (on) tr("Micro coupé : « OK Google » est ignoré", "Microphone muted: “OK Google” is ignored") else tr("Micro rétabli", "Microphone unmuted"))
        if (on && activity() != Activity(muted = true)) stopAll()
    }

    private suspend fun showLeds() {
        var shown = false       // un voyant est allumé par nous depuis le début de cette connexion
        combine(BoltEngine.state, Gemini.state, Gemini.speaking, Speaker.speaking, combine(muted, leds, GuidedTest.hold) { m, l, h -> Triple(m, l, h) }) { b, g, s, r, (m, l, hold) ->
            if (!b.voiceUp || hold) null
            else if (!l) Led.OFF
            else Gestures.led(Activity(m, b.streaming, g.busy || s || r), g.thinking, g.error)
        }.distinctUntilChanged().collectLatest { led ->
            if (led == null) { shown = false; return@collectLatest }
            if (led == Led.OFF && !shown) return@collectLatest
            if (!shown) delay(400)              // laisse passer la poignée de main
            shown = led != Led.OFF
            BoltEngine.sendRaw(false, led.message)
            if (led == Led.ERROR) { delay(2500); BoltEngine.sendRaw(false, Led.OFF.message); shown = false }
            while (led.repeatMs > 0) { delay(led.repeatMs); BoltEngine.sendRaw(false, led.message) }
        }
    }
}
