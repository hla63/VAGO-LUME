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

/** Synthèse vocale du téléphone, pour l'essai du son dans le test guidé. */
object Speaker {
    val speaking = MutableStateFlow(false)
    private var app: Context? = null
    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    private var last = ""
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
                    @Deprecated("remplacée par onError(id, code)") override fun onError(id: String?) = done(id)
                    override fun onError(id: String?, code: Int) = done(id)
                })
            }
        }
    }

    @Synchronized fun say(text: String) {
        val t = tts
        if (t == null || !ready) { BoltEngine.log(tr("ERR synthèse vocale indisponible", "ERR text-to-speech unavailable")); return }
        app?.getSystemService(AudioManager::class.java)?.requestAudioFocus(focus)
        speaking.value = true
        t.setLanguage(appLocale())
        val id = System.nanoTime().toString()
        last = id
        if (t.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), id) != TextToSpeech.SUCCESS) end()
        // Si le moteur vocal plante, il ne prévient pas : sans ce délai, la musique resterait en pause
        main.postDelayed({ if (id == last && speaking.value) { BoltEngine.log(tr("ERR synthèse vocale sans réponse", "ERR text-to-speech not responding")); stop() } }, 30_000)
    }

    @Synchronized fun stop() { if (speaking.value) { last = ""; tts?.stop(); end() } }

    /** Sous verrou : une fin tardive ne peut pas passer après [stop]. */
    @Synchronized private fun done(id: String?) { if (id == last) end() }

    private fun end() {
        speaking.value = false
        app?.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(focus)
    }
}
