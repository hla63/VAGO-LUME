package bolt.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.ServiceCompat
import bolt.core.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Service de premier plan (types connectedDevice et, si elle est autorisée, location) qui garde la connexion RFCOMM en vie écran éteint. */
class BoltService : Service() {

    private val main = Handler(Looper.getMainLooper())

    private var lastStart = 0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /** Notification affichée : sans ce repère, une mise à jour tardive la ferait réapparaître. */
    private var shown = false

    override fun onCreate() {
        super.onCreate()
        scope.launch { Controls.muted.collect { if (shown) getSystemService(NotificationManager::class.java).notify(1, notification(it)) } }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        when (intent?.action) {
            ACTION_CONNECT -> {
                val address = intent.getStringExtra(EXTRA_ADDRESS)
                val auto = intent.getBooleanExtra(EXTRA_AUTO, false)
                val opts = Options(
                    firstDelayMs = if (auto) 3000 else 0,
                    // En automatique, la prochaine mise sous tension du Bolt relancera la connexion : inutile d'insister
                    giveUpMs = if (AutoConnect.enabled(this)) 3 * 60_000L else 30 * 60_000L,
                    sendHandshake = intent.getBooleanExtra(EXTRA_HANDSHAKE, true),
                    openVoiceChannel = intent.getBooleanExtra(EXTRA_VOICE, true),
                    autoReconnect = intent.getBooleanExtra(EXTRA_RECONNECT, true)
                )
                Gemini.init(this)
                Controls.init(this)
                Recordings.init(this)
                if (!goForeground()) { stopSelf(); return START_NOT_STICKY }
                val adapter: BluetoothAdapter? = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
                val device = try { adapter?.getRemoteDevice(address) } catch (e: IllegalArgumentException) { null }
                if (!auto && address != null && device != null) AutoConnect.remember(this, address)
                if (device == null) {
                    BoltEngine.log(tr("ERR adresse Bluetooth invalide ou Bluetooth indisponible", "ERR invalid Bluetooth address or Bluetooth unavailable"))
                    finish()
                } else if (auto && BoltEngine.state.value.running) {
                    // déjà connecté ou en cours : ne pas couper
                } else BoltEngine.start(this, device, opts) {
                    // Fin spontanée (abandon, erreur) : on retire la notification, sauf si une connexion a repris
                    main.post { if (!BoltEngine.state.value.running) finish() }
                }
            }
            ACTION_DISCONNECT -> {
                Controls.stopAll()
                BoltEngine.stop()
                finish()
            }
            // Autorisation de position accordée pendant une connexion : le service doit être redéclaré
            ACTION_REFRESH -> if (BoltEngine.state.value.running) goForeground() else stopSelf()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        shown = false
        scope.cancel()
        BoltEngine.stop()
        super.onDestroy()
    }

    private fun finish() {
        // Renvoie faux si une nouvelle connexion vient d'être demandée : ne pas l'arrêter
        if (stopSelfResult(lastStart)) { shown = false; ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
    }

    /**
     * Android 14+ lève SecurityException si BLUETOOTH_CONNECT n'est pas accordée, et Android 12+
     * ForegroundServiceStartNotAllowedException (une IllegalStateException) si l'appli est en arrière-plan.
     * Une notification refusée par l'utilisateur ne gêne pas : le service tourne, la notification est masquée.
     */
    private fun goForeground(): Boolean = declare(notification(Controls.muted.value)).also {
        shown = it
        if (!iconAllowed(this)) BoltEngine.log(tr("ICÔNE : notifications de l'appli bloquées par Android, pas d'icône d'état", "ICON: the app's notifications are blocked by Android, no status icon"))
    }

    /** Éclair dans la barre d'état, barré quand le micro est coupé. */
    private fun notification(muted: Boolean): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        // Importance normale mais sans son ni vibration : Android peut cacher de la barre d'état l'icône d'une notification
        // d'importance basse, dite silencieuse. L'importance d'un canal existant ne se relève pas, d'où un nouveau canal.
        nm.deleteNotificationChannel("bolt_conn")
        nm.createNotificationChannel(NotificationChannel(CHANNEL, tr("Icône d'état du Bolt", "Bolt status icon"), NotificationManager.IMPORTANCE_DEFAULT).apply {
            setSound(null, null); enableVibration(false); enableLights(false); setShowBadge(false)
        })
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("Bolt AudioWear")
            .setContentText(if (muted) tr("Micro coupé, deux appuis pour le rétablir", "Microphone muted, press twice to unmute") else tr("Connexion Bluetooth active", "Bluetooth connection active"))
            .setOnlyAlertOnce(true)
            .setSmallIcon(if (muted) R.drawable.ic_stat_bolt_off else R.drawable.ic_stat_bolt)
            .setContentIntent(open)
            .setOngoing(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)   // sinon Android peut attendre 10 s
            .build()
    }

    private fun declare(n: Notification): Boolean {
        val base = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        // Lancé en arrière-plan sans « Toujours autoriser », Android refuse le type location : on garde alors la seule liaison
        if (Where.allowed(this)) try {
            ServiceCompat.startForeground(this, 1, n, base or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION); return true
        } catch (e: SecurityException) { BoltEngine.log(tr("POSITION : indisponible, connexion faite sans ouvrir l'appli et sans « Toujours autoriser »", "LOCATION: unavailable, connected without opening the app and without “Allow all the time”"))
        } catch (e: IllegalStateException) { BoltEngine.log(tr("POSITION : type de service refusé, ${e.javaClass.simpleName}", "LOCATION: service type refused, ${e.javaClass.simpleName}")) }
        return try {
            ServiceCompat.startForeground(this, 1, n, base); true
        } catch (e: SecurityException) { BoltEngine.log(tr("ERR service refusé (autorisation) : ${e.message}", "ERR service refused (permission): ${e.message}")); false
        } catch (e: IllegalStateException) { BoltEngine.log(tr("ERR service refusé par Android : ${e.message}", "ERR service refused by Android: ${e.message}")); false }
    }

    companion object {
        const val ACTION_CONNECT = "bolt.app.CONNECT"
        const val ACTION_DISCONNECT = "bolt.app.DISCONNECT"
        const val ACTION_REFRESH = "bolt.app.REFRESH"
        /** À appeler quand l'appli est à l'écran. */
        fun refresh(ctx: Context) {
            if (BoltEngine.state.value.running) try { ctx.startService(Intent(ctx, BoltService::class.java).setAction(ACTION_REFRESH)) } catch (_: IllegalStateException) {}
        }
        const val EXTRA_ADDRESS = "address"
        const val EXTRA_HANDSHAKE = "handshake"
        const val EXTRA_VOICE = "voice"
        const val EXTRA_RECONNECT = "reconnect"
        const val EXTRA_AUTO = "auto"
        private const val CHANNEL = "bolt_status"
        /** Faux si les notifications de l'appli, ou celle de la connexion, sont bloquées dans les réglages d'Android. */
        fun iconAllowed(ctx: Context): Boolean {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            return nm.areNotificationsEnabled() && nm.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }
    }
}
