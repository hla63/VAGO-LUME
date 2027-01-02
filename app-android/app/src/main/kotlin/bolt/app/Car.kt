package bolt.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.location.Location
import android.net.Uri
import android.os.PowerManager
import bolt.core.tr
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Retient où la voiture est garée : l'endroit est lu quand la liaison avec le Bolt se coupe, donc quand le contact est coupé.
 * Un seul endroit, gardé dans le téléphone ; il n'est transmis à Maps que si on demande à y aller.
 */
object Car {
    data class Spot(val lat: Double, val lon: Double, val accuracy: Int, val time: Long)
    /** [missed] : heure du dernier arrêt où la position n'a pas pu être lue, après [spot] ; 0 = aucun. */
    data class Parked(val on: Boolean = true, val spot: Spot? = null, val missed: Long = 0, val busy: Boolean = false)

    val state = MutableStateFlow(Parked())
    private val reading = AtomicBoolean()
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("car", Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        val p = prefs(ctx)
        val s = p.getString("spot", null)?.split(';')?.let { l -> try { Spot(l[0].toDouble(), l[1].toDouble(), l[2].toInt(), l[3].toLong()) } catch (_: RuntimeException) { null } }
        state.value = Parked(p.getBoolean("on", true), s, p.getLong("missed", 0), reading.get())
    }

    /** Couper l'option efface aussi l'endroit retenu. */
    fun setOn(ctx: Context, on: Boolean) { prefs(ctx).edit().apply { putBoolean("on", on); if (!on) remove("spot").remove("missed") }.apply(); load(ctx) }
    fun forget(ctx: Context) { prefs(ctx).edit().remove("spot").remove("missed").apply(); load(ctx) }

    /** La liaison vient de se couper sans qu'on l'ait demandé. */
    fun parked(ctx: Context) { if (prefs(ctx).getBoolean("on", true) && Where.allowed(ctx)) note(ctx.applicationContext) }

    /** Lit l'endroit sur un autre fil, téléphone tenu éveillé. */
    fun note(ctx: Context) {
        if (!reading.compareAndSet(false, true)) return
        load(ctx)
        val wake = ctx.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bolt:voiture").apply { acquire(40_000) }
        Thread({
            try {
                val l: Location? = Where.best(ctx)
                val now = System.currentTimeMillis()
                // Option coupée pendant la lecture : ne rien garder
                if (prefs(ctx).getBoolean("on", true)) prefs(ctx).edit().apply {
                    if (l != null) putString("spot", listOf(l.latitude, l.longitude, Math.round(if (l.hasAccuracy()) l.accuracy else 0f), now).joinToString(";")).remove("missed")
                    else putLong("missed", now)
                }.commit()
                BoltEngine.log(if (l != null) tr("VOITURE : endroit retenu", "CAR: spot saved") else tr("VOITURE : position introuvable", "CAR: location not found"))
            } finally { reading.set(false); load(ctx); if (wake.isHeld) wake.release() }
        }, "bolt-voiture").start()
    }

    /** Itinéraire à pied dans Google Maps, sinon l'endroit dans l'appli de cartes du téléphone. */
    fun go(ctx: Context): Boolean {
        val s = state.value.spot ?: return false
        val at = "${s.lat},${s.lon}"
        for (i in listOf(Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$at&mode=w")).setPackage("com.google.android.apps.maps"),
            Intent(Intent.ACTION_VIEW, Uri.parse("geo:$at?q=$at(${Uri.encode(tr("Ma voiture", "My car"))})"))))
            try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return true } catch (_: ActivityNotFoundException) {} catch (_: SecurityException) {}
        return false
    }
}
