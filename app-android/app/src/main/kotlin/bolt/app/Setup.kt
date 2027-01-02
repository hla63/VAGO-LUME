package bolt.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import bolt.core.tr
import kotlinx.coroutines.flow.MutableStateFlow

/** Étapes de la mise en route. Les étapes [required] comptent dans « Il reste N étapes » ; [todo] les nomme sur l'accueil. */
internal enum class SetupStep(private val fr: String, private val en: String, private val todoFr: String = fr, private val todoEn: String = en, val required: Boolean = true) {
    BLUETOOTH("Autoriser le Bluetooth", "Allow Bluetooth"),
    BOLT("Choisir ton Bolt", "Choose your Bolt"),
    GOOGLE("Libérer le Bolt", "Free the Bolt", "Libérer le Bolt de l'appli Google", "Free the Bolt from the Google app"),
    GEMINI("Activer Gemini", "Turn on Gemini"),
    TRY("Premier essai", "First try", required = false),
    EXTRAS("Que veux-tu faire avec le Bolt ?", "What do you want to do with the Bolt?", required = false);

    val title get() = tr(fr, en)
    val todo get() = tr(todoFr, todoEn)
}

/** Assistant ouvert : [steps] est figé à l'ouverture, pour que « Étape 2 sur 5 » ne change pas en route. */
internal data class SetupView(val steps: List<SetupStep>, val index: Int = 0) { val step get() = steps[index] }

/** Mise en route guidée : ce qui manque pour que le Bolt réponde, et l'assistant plein écran ([SetupScreen]). */
internal object Setup {
    /** null : assistant fermé. */
    val state = MutableStateFlow<SetupView?>(null)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("setup", Context.MODE_PRIVATE)
    /** Vrai une fois l'assistant fermé : il ne s'ouvre plus tout seul. */
    fun seen(ctx: Context) = prefs(ctx).getBoolean("seen", false)

    /** Vrai si l'appli Google a « Appareils à proximité » : elle peut alors occuper les deux canaux du Bolt. */
    fun googleHolds(ctx: Context) = try {
        ctx.packageManager.getPackageInfo(GuidedTest.GOOGLE_APP, 0)
        ctx.packageManager.checkPermission(Manifest.permission.BLUETOOTH_CONNECT, GuidedTest.GOOGLE_APP) == PackageManager.PERMISSION_GRANTED
    } catch (_: PackageManager.NameNotFoundException) { false }

    fun missing(granted: Boolean, hasDevice: Boolean, googleHolds: Boolean, gem: GeminiSettings) = listOfNotNull(
        SetupStep.BLUETOOTH.takeIf { !granted },
        SetupStep.BOLT.takeIf { !hasDevice },
        SetupStep.GOOGLE.takeIf { googleHolds },
        SetupStep.GEMINI.takeIf { !gem.enabled || !gem.hasKey || gem.keyOk == false })

    /** [from] : première étape montrée. L'étape Google est sautée quand il n'y a rien à y faire. */
    fun open(missing: List<SetupStep>, from: SetupStep? = null) {
        val steps = SetupStep.entries.filter { it != SetupStep.GOOGLE || it in missing }
        state.value = SetupView(steps, steps.indexOf(from).coerceAtLeast(0))
    }

    fun next(ctx: Context) { val v = state.value ?: return; if (v.index == v.steps.lastIndex) close(ctx) else state.value = v.copy(index = v.index + 1) }
    fun back(ctx: Context) { val v = state.value ?: return; if (v.index == 0) close(ctx) else state.value = v.copy(index = v.index - 1) }
    fun close(ctx: Context) { prefs(ctx).edit().putBoolean("seen", true).apply(); state.value = null }
}
