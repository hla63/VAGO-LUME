package bolt.app

import android.content.Context
import bolt.core.tr
import kotlinx.coroutines.flow.MutableStateFlow

/** Durée de conservation des sons, journaux et bilans gardés par l'appli. */
object Recordings {
    /** Délais proposés, en jours ; 0 = jamais d'effacement automatique. */
    val CHOICES get() = listOf(1 to tr("Après 1 jour", "After 1 day"), 7 to tr("Après 7 jours", "After 7 days"), 30 to tr("Après 30 jours", "After 30 days"), 0 to tr("Jamais", "Never"))
    private const val DEFAULT = 7
    val days = MutableStateFlow(DEFAULT)

    /** Garder le son des questions (WAV + SBC) dans le téléphone. Non par défaut, quelle que soit la façon de se connecter. */
    val keepSound = MutableStateFlow(false)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("recordings", Context.MODE_PRIVATE)

    /** Relit le délai et efface les fichiers trop vieux, sans bloquer l'appelant. */
    fun init(ctx: Context) {
        val app = ctx.applicationContext
        days.value = prefs(app).getInt("days", DEFAULT)
        keepSound.value = prefs(app).getBoolean("sound", false)
        Thread({ purge(app) }, "bolt-menage").start()
    }

    /** L'effacement selon le nouveau délai est fait par l'écran, qui relit ensuite la liste. */
    fun setDays(ctx: Context, d: Int) { prefs(ctx).edit().putInt("days", d).apply(); days.value = d }

    /** Pris en compte dès la question suivante. */
    fun setKeepSound(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean("sound", on).apply(); keepSound.value = on }

    fun purge(ctx: Context) { val d = days.value; if (d > 0) BoltEngine.deleteOlder(ctx, d * 86_400_000L) }
}
