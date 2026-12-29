package bolt.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import bolt.core.tr

/** Certains téléphones n'ont pas toutes les pages de réglages : mieux vaut un message qu'un plantage. */
internal fun Context.openSettings(i: Intent) = try { startActivity(i) } catch (e: RuntimeException) {
    BoltEngine.log(tr("ERR page de réglages absente : ${e.javaClass.simpleName}", "ERR settings page missing: ${e.javaClass.simpleName}"))
    Toast.makeText(this, tr("Cette page de réglages n'existe pas sur ce téléphone.", "This settings page does not exist on this phone."), Toast.LENGTH_LONG).show()
}

internal fun appSettings(ctx: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))

/** Éclair de la barre d'état : dit pourquoi il manque, et ouvre le réglage d'Android. */
@Composable
internal fun StatusIconRow() {
    val ctx = LocalContext.current
    var allowed by remember { mutableStateOf(BoltService.iconAllowed(ctx)) }
    LifecycleResumeEffect(Unit) { allowed = BoltService.iconAllowed(ctx); onPauseOrDispose { } }
    if (!allowed) {
        Text(tr("L'éclair ne peut pas s'afficher en haut de l'écran : les notifications de l'appli sont bloquées.", "The lightning icon can't be shown at the top of the screen: the app's notifications are blocked."))
        OutlinedButton(onClick = { ctx.openSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)) }) { Text(tr("Autoriser les notifications", "Allow notifications")) }
    }
}

/** Liste déroulante : valeur et texte de chaque choix. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> Dropdown(label: String, choices: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        OutlinedTextField(value = choices.firstOrNull { it.first == selected }?.second ?: "…", onValueChange = {}, readOnly = true, singleLine = true,
            label = { Text(label) }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth())
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { (v, name) ->
                DropdownMenuItem(text = { Text(name) }, onClick = { open = false; onPick(v) },
                    trailingIcon = if (v == selected) ({ Text("✓") }) else null,
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding)
            }
        }
    }
}
