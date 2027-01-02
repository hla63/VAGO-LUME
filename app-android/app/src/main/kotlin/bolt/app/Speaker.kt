package bolt.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import bolt.core.appLocale
import bolt.core.tr
import kotlinx.coroutines.flow.MutableStateFlow

/** Synthèse vocale du téléphone : annonces des actions (contact appelé, rendez-vous relu, téléphone à déverrouiller) et essai du son dans le test guidé. */
object Speaker {
    val speaking = MutableStateFlow(false)
    private var app: Context? = null
    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    private var last = ""
    /** À faire quand l'annonce se termine normalement ; oublié si elle est coupée. */
    private var then: (() -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs).build()

    fun init(ctx: Context) {
        app = ctx
        tts = TextToSpeech(ctx) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (!ready) BoltEngine.log(tr("ERR synthèse vocale indisponible ($status)", "ERR text-to-speech unavailable ($status)"))
            else tts?.let {
                it.setAudioAttributes(attrs)
                it.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) = done(id)
                    @Deprecated("remplacée par onError(id, code)") override fun onError(id: String?) = done(id, false)
                    override fun onError(id: String?, code: Int) = done(id, false)
                })
            }
        }
    }

    @Synchronized fun say(text: String, next: (() -> Unit)? = null) {
        val t = tts
        then = null
        if (t == null || !ready) { BoltEngine.log(tr("ERR synthèse vocale indisponible", "ERR text-to-speech unavailable") + if (next != null) tr(", action annulée faute d'annonce", ", action canceled because it can't be announced") else ""); return }
        then = next
        app?.getSystemService(AudioManager::class.java)?.requestAudioFocus(focus)
        speaking.value = true
        t.setLanguage(appLocale())
        val id = System.nanoTime().toString()
        last = id
        if (t.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), id) != TextToSpeech.SUCCESS) end(false)
        // Si le moteur vocal plante, il ne prévient pas : sans ce délai, la musique resterait en pause
        main.postDelayed({ if (id == last && speaking.value) { BoltEngine.log(tr("ERR synthèse vocale sans réponse", "ERR text-to-speech not responding")); stop() } }, 30_000L + text.length * 150L)
    }

    @Synchronized fun stop() { if (speaking.value) { last = ""; tts?.stop(); end(false) } }

    /** Sous verrou : une fin tardive ne peut pas passer après [stop]. */
    @Synchronized private fun done(id: String?, ok: Boolean = true) { if (id == last) end(ok) }

    /** L'action prévue ne part que si l'annonce a été dite jusqu'au bout. */
    @Synchronized private fun end(ok: Boolean) {
        speaking.value = false
        app?.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(focus)
        val f = then; then = null
        if (ok) f?.invoke() else if (f != null) BoltEngine.log(tr("Action annulée : annonce non terminée", "Action canceled: announcement not finished"))
    }
}
