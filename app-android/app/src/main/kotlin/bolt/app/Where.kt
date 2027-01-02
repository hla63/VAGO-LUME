package bolt.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.os.CancellationSignal
import android.os.SystemClock
import bolt.core.ToolResult
import bolt.core.appLocale
import bolt.core.tr
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/** Position du téléphone, lue seulement quand Gemini la demande pour répondre. Jamais écrite dans le journal ni gardée. */
object Where {
    private const val FIX_MS = 5_000L
    private const val BEST_MS = 20_000L
    private const val ADDRESS_MS = 3_000L
    /** Au-delà, en roulant, une ancienne position tromperait. */
    private const val MAX_AGE_MS = 60_000L

    private fun has(ctx: Context, p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    fun precise(ctx: Context) = has(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
    /** « Toujours autoriser » : exigé par Android quand la connexion au Bolt s'est faite sans ouvrir l'appli. */
    fun always(ctx: Context) = has(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    fun allowed(ctx: Context) = precise(ctx) || has(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)

    /** Bloque quelques secondes : à appeler hors du fil principal. */
    fun read(ctx: Context): Map<String, Any?> {
        fun no(why: String): Map<String, Any?> { BoltEngine.log(tr("ERR POSITION : $why", "ERR LOCATION: $why")); return ToolResult.error(tr("position indisponible : $why", "location unavailable: $why")).response }
        if (!allowed(ctx)) return no(tr("autorisation manquante, ouvrir l'appli Bolt, Réglages, Actions par la voix", "permission missing, open the Bolt app, Settings, Voice actions"))
        val lm = ctx.getSystemService(LocationManager::class.java)
        if (!lm.isLocationEnabled) return no(tr("la localisation du téléphone est désactivée", "location is turned off on the phone"))
        val l = try { fix(lm) } catch (e: SecurityException) { null }
            ?: return no(if (always(ctx)) tr("pas de signal", "no signal") else tr("pas de signal, ou autorisation « Toujours » manquante", "no signal, or “Allow all the time” permission missing"))
        BoltEngine.log(tr("POSITION : lue pour répondre à la question", "LOCATION: read to answer the question"))
        val r = LinkedHashMap<String, Any?>()
        r["latitude"] = round(l.latitude); r["longitude"] = round(l.longitude)
        if (l.hasAccuracy()) r["accuracy_meters"] = Math.round(l.accuracy)
        address(ctx, l)?.let { r["approximate_address"] = it }
        if (!Gemini.settings.value.search) r["note"] = tr("Recherche Google désactivée dans l'appli Bolt : ne donne ni météo ni commerce, dis qu'il faut l'activer dans les réglages.", "Google Search is turned off in the Bolt app: give no weather and no shops, say that it must be turned on in the settings.")
        return r
    }

    private fun round(v: Double) = Math.round(v * 100_000) / 100_000.0
    private fun age(l: Location) = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000

    /** Tous les capteurs sont interrogés ensemble ; le GPS peut rester muet dans un tunnel ou un parking. */
    @SuppressLint("MissingPermission")
    private fun fix(lm: LocationManager): Location? {
        val providers = listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { lm.hasProvider(it) && lm.isProviderEnabled(it) }
        fun known() = providers.mapNotNull { try { lm.getLastKnownLocation(it) } catch (_: SecurityException) { null } }.filter { age(it) in 0..MAX_AGE_MS }.minByOrNull { age(it) }
        known()?.takeIf { age(it) < 5_000 && it.hasAccuracy() && it.accuracy <= 100 }?.let { return it }
        val stop = CancellationSignal()
        val first = CompletableFuture<Location?>()
        val left = java.util.concurrent.atomic.AtomicInteger(providers.size)
        for (p in providers) try {
            lm.getCurrentLocation(p, stop, Executor { it.run() }) { l -> if (l != null) first.complete(l) else if (left.decrementAndGet() == 0) first.complete(null) }
        } catch (_: SecurityException) { if (left.decrementAndGet() == 0) first.complete(null) }   // GPS refusé si la position n'est qu'approximative
        val l = if (providers.isEmpty()) null else try { first.get(FIX_MS, TimeUnit.MILLISECONDS) } catch (_: Exception) { null }
        stop.cancel()
        return l ?: known()
    }

    /** Position la plus précise possible, en 20 s au plus ; s'arrête dès 15 m. Pour l'endroit où la voiture est garée. */
    @SuppressLint("MissingPermission")
    fun best(ctx: Context): Location? {
        val lm = ctx.getSystemService(LocationManager::class.java)
        if (!allowed(ctx) || !lm.isLocationEnabled) return null
        val good = CountDownLatch(1)
        val found = java.util.Collections.synchronizedList(ArrayList<Location>())
        val listener = LocationListener { l -> found.add(l); if (l.hasAccuracy() && l.accuracy <= 15) good.countDown() }
        val direct = Executor { it.run() }
        val providers = listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { lm.hasProvider(it) && lm.isProviderEnabled(it) }
        val request = LocationRequest.Builder(1000).setQuality(LocationRequest.QUALITY_HIGH_ACCURACY).build()
        for (p in providers) try {
            lm.getLastKnownLocation(p)?.takeIf { age(it) in 0..15_000 }?.let(found::add)
            lm.requestLocationUpdates(p, request, direct, listener)
        } catch (_: SecurityException) {}
        try { good.await(BEST_MS, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) {}
        lm.removeUpdates(listener)
        return synchronized(found) { found.filter { age(it) in 0..60_000 }.minByOrNull { if (it.hasAccuracy()) it.accuracy else 1000f } }
    }

    /** Rue et commune, par le service d'adresses du téléphone (Google). Absent sans réseau. */
    private fun address(ctx: Context, l: Location): String? {
        if (!Geocoder.isPresent()) return null
        val f = CompletableFuture<List<Address>?>()
        Thread({ f.complete(try { @Suppress("DEPRECATION") Geocoder(ctx, appLocale()).getFromLocation(l.latitude, l.longitude, 1) } catch (_: Exception) { null }) }, "bolt-adresse").start()
        return try { f.get(ADDRESS_MS, TimeUnit.MILLISECONDS) } catch (_: Exception) { null }?.firstOrNull()?.getAddressLine(0)
    }
}
