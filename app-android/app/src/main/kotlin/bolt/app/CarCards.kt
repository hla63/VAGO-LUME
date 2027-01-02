package bolt.app

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import bolt.core.appLocale
import bolt.core.tr
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun date(ms: Long) = DateTimeFormatter.ofPattern(tr("EEEE d MMMM, HH:mm", "EEEE, MMMM d, h:mm a"), appLocale()).format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

private fun describe(p: Car.Parked, date: String) = if (p.spot == null) tr("Aucun endroit retenu pour l'instant.", "No spot saved yet.")
    else tr("Garée le $date", "Parked on $date") + if (p.spot.accuracy > 0) tr(", à ${p.spot.accuracy} m près.", ", within ${p.spot.accuracy} m.") else "."

@Composable
internal fun CarCard() {
    val ctx = LocalContext.current
    val p by Car.state.collectAsState()
    LaunchedEffect(Unit) { Car.load(ctx) }
    Section(tr("Ma voiture", "My car")) {
        ToggleRow(tr("Retenir où je me gare", "Remember where I park"), p.on) { Car.setOn(ctx, it) }
        if (p.on) {
            if (!Where.always(ctx)) Hint(tr("Autorise la position précise et « Toujours autoriser », dans la carte Actions par la voix ou les réglages Android de l'appli.", "Allow precise location and “Allow all the time”, under Voice actions or in the Android settings for the app."))
            Text(if (p.busy) tr("Lecture de la position…", "Reading the location…") else describe(p, p.spot?.let { date(it.time) }.orEmpty()))
            if (p.missed > 0) Hint(tr("Position introuvable au dernier arrêt, le ${date(p.missed)}.", "Location not found at the last stop, on ${date(p.missed)}."))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !p.busy && Where.allowed(ctx), onClick = { Car.note(ctx.applicationContext) }) { Text(tr("Noter ici", "Save this spot")) }
                if (p.spot != null) TextButton(onClick = { Car.forget(ctx) }) { Text(tr("Oublier", "Forget")) }
            }
            Hint(tr("L'endroit est noté quand le contact est coupé. Il reste dans le téléphone et n'est donné à Maps que si tu demandes l'itinéraire.", "The spot is saved when the ignition is turned off. It stays on the phone and is only given to Maps if you ask for directions."))
        }
    }
}

/** Sur l'accueil, Bolt déconnecté. */
@Composable
internal fun ParkedCard() {
    val ctx = LocalContext.current
    val p by Car.state.collectAsState()
    LaunchedEffect(Unit) { Car.load(ctx) }
    val s = p.spot ?: return
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("Ma voiture", "My car"), style = MaterialTheme.typography.titleMedium)
            Hint(describe(p, date(s.time)) + if (p.missed > 0) tr(" Position introuvable au dernier arrêt, le ${date(p.missed)} : cet endroit est peut-être l'ancien.", " Location not found at the last stop, on ${date(p.missed)}: this spot may be the previous one.") else "")
            FilledTonalButton(onClick = { if (!Car.go(ctx)) Toast.makeText(ctx, tr("Aucune appli de cartes ne répond.", "No maps app is responding."), Toast.LENGTH_LONG).show() },
                Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(tr("Retrouver ma voiture", "Find my car")) }
        }
    }
}
