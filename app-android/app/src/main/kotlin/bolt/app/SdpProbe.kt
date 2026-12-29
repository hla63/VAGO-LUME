package bolt.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import bolt.core.SdpServices
import bolt.core.tr
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.UUID

/**
 * Demande au Bolt la liste des services qu'il annonce (SDP) et l'écrit dans le journal. Lecture seule.
 * Ne demande que BLUETOOTH_CONNECT. Tout se passe sur le fil principal ; le récepteur est retiré après la
 * réponse ou au bout de [TIMEOUT_MS], même si l'écran a été fermé (il est attaché à l'application).
 */
object SdpProbe {
    val busy = MutableStateFlow(false)
    private const val TIMEOUT_MS = 20_000L
    /** Android peut diffuser la réponse en plusieurs fois : on attend un peu après la première. */
    private const val SETTLE_MS = 3_000L

    @SuppressLint("MissingPermission")
    fun run(context: Context, address: String) {
        val app = context.applicationContext
        if (busy.value) return
        if (!BoltEngine.hasConnectPermission(app)) { BoltEngine.log(tr("SERVICES : autorisation Bluetooth manquante", "SERVICES: Bluetooth permission missing")); return }
        val adapter = (app.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        val device = try { adapter?.getRemoteDevice(address) } catch (_: IllegalArgumentException) { null }
        if (adapter == null || !adapter.isEnabled || device == null) {
            BoltEngine.log(tr("SERVICES : Bluetooth coupé ou adresse invalide", "SERVICES: Bluetooth off or invalid address")); return
        }
        busy.value = true
        Session(app, device).begin()
    }

    private class Session(val app: Context, val device: BluetoothDevice) : BroadcastReceiver() {
        private val main = Handler(Looper.getMainLooper())
        private val found = LinkedHashSet<UUID>()
        private var answered = false
        private var registered = false
        private var done = false
        private val end = Runnable { finish() }

        @SuppressLint("MissingPermission")
        fun begin() {
            try {
                val cached = device.uuids?.map { it.uuid }.orEmpty()
                BoltEngine.log(tr("SERVICES en mémoire dans Android : ${cached.size}", "SERVICES cached by Android: ${cached.size}"))
                SdpServices.lines(cached).forEach { BoltEngine.log("   $it") }
                // ACTION_UUID vient du processus Bluetooth, qui n'est pas l'utilisateur « system » : il faut EXPORTED.
                // C'est une diffusion protégée, aucune autre appli ne peut l'imiter.
                ContextCompat.registerReceiver(app, this, IntentFilter(BluetoothDevice.ACTION_UUID), ContextCompat.RECEIVER_EXPORTED)
                registered = true
                main.postDelayed(end, TIMEOUT_MS)
                if (device.fetchUuidsWithSdp()) BoltEngine.log(tr("SERVICES : question envoyée au Bolt, attente de la réponse…", "SERVICES: question sent to the Bolt, waiting for the reply…"))
                else { BoltEngine.log(tr("SERVICES : Android a refusé de poser la question", "SERVICES: Android refused to ask the question")); finish() }
            } catch (e: SecurityException) { BoltEngine.log(tr("SERVICES : refusé par Android (${e.message})", "SERVICES: denied by Android (${e.message})")); finish() }
        }

        @Suppress("DEPRECATION")
        override fun onReceive(c: Context, i: Intent) {
            if (done || i.action != BluetoothDevice.ACTION_UUID) return
            val d = i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
            if (d.address != device.address) return
            val got = i.getParcelableArrayExtra(BluetoothDevice.EXTRA_UUID)?.filterIsInstance<ParcelUuid>().orEmpty()
            if (got.isEmpty()) return                       // échec signalé par Android : on attend encore
            answered = true
            got.forEach { found.add(it.uuid) }
            main.removeCallbacks(end)
            main.postDelayed(end, SETTLE_MS)
        }

        private fun finish() {
            if (done) return
            done = true
            main.removeCallbacks(end)
            if (registered) try { app.unregisterReceiver(this) } catch (_: IllegalArgumentException) {}
            busy.value = false
            if (!answered) {
                BoltEngine.log(tr("SERVICES : pas de réponse exploitable du Bolt. On ne peut RIEN conclure (Bolt éteint, occupé ou hors de portée ?)", "SERVICES: no usable reply from the Bolt. NOTHING can be concluded (Bolt off, busy or out of range?)"))
                return
            }
            BoltEngine.log(tr("SERVICES annoncés d'après Android : ${found.size}", "SERVICES advertised according to Android: ${found.size}"))
            SdpServices.lines(found).forEach { BoltEngine.log("   $it") }
            SdpServices.conclusion(found).forEach { BoltEngine.log("   => $it") }
        }
    }
}
