package bolt.app

import android.app.UiModeManager
import android.content.Context
import bolt.core.tr
import kotlinx.coroutines.flow.MutableStateFlow

/** Mode clair ou sombre de l'appli. Android l'applique lui-même (écrans, barres, fond au démarrage) et le retient. */
internal object Appearance {
    val choices get() = listOf(UiModeManager.MODE_NIGHT_AUTO to tr("Automatique, comme le téléphone", "Automatic, like the phone"), UiModeManager.MODE_NIGHT_NO to tr("Clair", "Light"), UiModeManager.MODE_NIGHT_YES to tr("Sombre", "Dark"))

    /** Android ne laisse pas relire son réglage : le choix est aussi gardé ici, pour l'afficher. */
    val mode = MutableStateFlow(UiModeManager.MODE_NIGHT_AUTO)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    fun init(ctx: Context) { mode.value = prefs(ctx).getInt("mode", UiModeManager.MODE_NIGHT_AUTO) }
    fun set(ctx: Context, m: Int) {
        prefs(ctx).edit().putInt("mode", m).apply()
        mode.value = m
        ctx.getSystemService(UiModeManager::class.java).setApplicationNightMode(m)
    }
}
