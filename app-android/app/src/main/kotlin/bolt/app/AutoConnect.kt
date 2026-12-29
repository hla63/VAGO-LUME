package bolt.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import bolt.core.tr

/** Connexion automatique : l'adresse du dernier Bolt choisi, et l'interrupteur. */
object AutoConnect {
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("auto", Context.MODE_PRIVATE)
    fun enabled(ctx: Context) = prefs(ctx).getBoolean("on", true)
    fun setEnabled(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean("on", on).apply() }
    fun address(ctx: Context): String? = prefs(ctx).getString("address", null)
    fun remember(ctx: Context, address: String) { prefs(ctx).edit().putString("address", address).apply() }
}

/**
 * Appelé par Android quand un appareil Bluetooth se connecte au téléphone, même si l'appli est fermée.
 * Cette diffusion autorise le démarrage d'un service de premier plan depuis l'arrière-plan. Sur certains téléphones,
 * il faut en plus autoriser le « Démarrage automatique » de l'appli.
 */
class BoltReceiver : BroadcastReceiver() {
    @SuppressLint("MissingPermission")
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != BluetoothDevice.ACTION_ACL_CONNECTED) return
        val d = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
        if (d == null || !AutoConnect.enabled(ctx) || d.address != AutoConnect.address(ctx)) return
        if (BoltEngine.state.value.running || SdpProbe.busy.value) return
        BoltEngine.log(tr("AUTO : le Bolt vient de se connecter au téléphone", "AUTO: the Bolt has just connected to the phone"))
        try {
            ContextCompat.startForegroundService(ctx, Intent(ctx, BoltService::class.java)
                .setAction(BoltService.ACTION_CONNECT)
                .putExtra(BoltService.EXTRA_ADDRESS, d.address)
                .putExtra(BoltService.EXTRA_AUTO, true)
                .putExtra(BoltService.EXTRA_RECORD, false))
        } catch (e: IllegalStateException) { BoltEngine.log(tr("ERR AUTO : démarrage refusé par Android : ${e.message}", "ERR AUTO: start refused by Android: ${e.message}")) }
    }
}
