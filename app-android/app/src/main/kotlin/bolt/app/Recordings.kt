package bolt.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

/** Durée de conservation des sons, journaux et bilans gardés par l'appli. */
object Recordings {
    /** Délais proposés, en jours ; 0 = jamais d'effacement automatique. */
    val CHOICES = listOf(1 to "Après 1 jour", 7 to "Après 7 jours", 30 to "Après 30 jours", 0 to "Jamais")
    private const val DEFAULT = 7
    val days = MutableStateFlow(DEFAULT)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("recordings", Context.MODE_PRIVATE)

    /** Relit le délai et efface les fichiers trop vieux, sans bloquer l'appelant. */
    fun init(ctx: Context) {
        val app = ctx.applicationContext
        days.value = prefs(app).getInt("days", DEFAULT)
        Thread({ purge(app) }, "bolt-menage").start()
    }

    /** L'effacement selon le nouveau délai est fait par l'écran, qui relit ensuite la liste. */
    fun setDays(ctx: Context, d: Int) { prefs(ctx).edit().putInt("days", d).apply(); days.value = d }

    fun purge(ctx: Context) { val d = days.value; if (d > 0) BoltEngine.deleteOlder(ctx, d * 86_400_000L) }
}
