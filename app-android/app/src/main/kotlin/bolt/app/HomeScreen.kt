package bolt.app

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bolt.core.tr

/** Ce que l'accueil met en avant, dans le même ordre de priorité que les voyants du Bolt. */
internal enum class Phase(private val fr: String, private val en: String) {
    OFF("Déconnecté", "Disconnected"), CONNECTING("Connexion", "Connecting"), IDLE("Prêt", "Ready"), MUTED("Micro coupé", "Microphone muted"), LISTENING("Je t'écoute", "Listening"),
    THINKING("Gemini réfléchit", "Gemini is thinking"), SPEAKING("Gemini répond", "Gemini is answering"), ERROR("Petit souci", "Something went wrong");

    val title get() = tr(fr, en)
}

internal fun phase(running: Boolean, ready: Boolean, muted: Boolean, streaming: Boolean,
                   thinking: Boolean, busy: Boolean, error: Boolean) = when {
    !running -> Phase.OFF
    !ready -> Phase.CONNECTING
    muted -> Phase.MUTED
    streaming -> Phase.LISTENING
    thinking -> Phase.THINKING
    busy -> Phase.SPEAKING
    error -> Phase.ERROR
    else -> Phase.IDLE
}

internal data class HomeState(
    val phase: Phase = Phase.OFF,
    /** Détail de la connexion ou de l'erreur, sous le titre. */
    val detail: String = "",
    val granted: Boolean = true,
    val hasDevice: Boolean = true,
    val controlUp: Boolean = false,
    val geminiReady: Boolean = true,
    val heard: String = "",
    val said: String = "",
    /** Étapes de la mise en route encore à faire. */
    val missing: List<SetupStep> = emptyList()
)

internal class HomeActions(
    val connect: () -> Unit = {}, val disconnect: () -> Unit = {}, val talk: () -> Unit = {}, val endTalk: () -> Unit = {},
    val silence: () -> Unit = {}, val mute: (Boolean) -> Unit = {}, val setup: () -> Unit = {}
)

@Composable
internal fun HomeScreen(s: HomeState, a: HomeActions, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        if (maxWidth > maxHeight) {
            // Téléphone couché sur son support : état à gauche, commandes à droite
            Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) { Status(s, 150) }
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) { Commands(s, a); if (s.phase == Phase.OFF) ParkedCard(); Talk(s, a) }
            }
        } else Column(
            Modifier.widthIn(max = 600.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(Modifier.height(16.dp))
            Status(s, 220)
            Spacer(Modifier.height(4.dp))
            Commands(s, a)
            if (s.phase == Phase.OFF) ParkedCard()
            Talk(s, a)
        }
    }
}

@Composable
private fun Status(s: HomeState, size: Int) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Ring(s.phase, Modifier.size(size.dp))
        Spacer(Modifier.height(8.dp))
        Text(s.phase.title, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(s.detail, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

/** L'anneau reprend celui du Bolt. Il ne bouge que s'il se passe quelque chose. */
@Composable
private fun Ring(p: Phase, modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    val color = when (p) {
        Phase.OFF -> c.outline
        Phase.MUTED -> c.tertiary
        Phase.ERROR -> c.error
        else -> c.primaryContainer
    }
    val track = c.surfaceContainerHighest
    val active = p == Phase.CONNECTING || p == Phase.THINKING || p == Phase.LISTENING || p == Phase.SPEAKING
    Box(modifier, contentAlignment = Alignment.Center) {
        if (active) MovingRing(p, color, track) else Canvas(Modifier.fillMaxSize()) {
            val w = 10.dp.toPx(); val r = size.minDimension / 2 * 0.8f
            drawCircle(if (p == Phase.OFF) track else color, r, style = Stroke(w))
        }
        Icon(painterResource(if (p == Phase.MUTED) R.drawable.ic_mic_off else if (p == Phase.LISTENING) R.drawable.ic_mic else R.drawable.ic_bolt),
            contentDescription = null, modifier = Modifier.fillMaxSize(0.34f), tint = if (color == c.primaryContainer) c.primary else color)
    }
}

@Composable
private fun MovingRing(p: Phase, color: Color, track: Color) {
    val turning = p == Phase.CONNECTING || p == Phase.THINKING
    val t = rememberInfiniteTransition(label = "anneau")
    // Lue seulement au moment du dessin : l'écran n'est pas recomposé à chaque image
    val x = t.animateFloat(0f, 1f, infiniteRepeatable(tween(if (turning) 1300 else if (p == Phase.LISTENING) 1400 else 2000, easing = LinearEasing)), label = "tour")
    Canvas(Modifier.fillMaxSize()) {
        val w = 10.dp.toPx(); val r = size.minDimension / 2 * 0.8f
        if (turning) {
            drawCircle(track, r, style = Stroke(w))
            drawArc(color, x.value * 360f - 90f, 100f, false, Offset(center.x - r, center.y - r), Size(2 * r, 2 * r), style = Stroke(w, cap = StrokeCap.Round))
        } else {
            drawCircle(color.copy(alpha = 0.5f * (1f - x.value)), r + (size.minDimension / 2 - r) * x.value, style = Stroke(w / 2))
            drawCircle(color, r, style = Stroke(w))
        }
    }
}

@Composable
private fun BigButton(text: String, icon: Int?, onClick: () -> Unit, enabled: Boolean = true) {
    val c = MaterialTheme.colorScheme
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 68.dp), enabled, shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = c.primaryContainer, contentColor = c.onPrimaryContainer)) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.padding(end = 10.dp).size(26.dp))
        Text(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Commands(s: HomeState, a: HomeActions) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (s.phase) {
            Phase.OFF -> when {
                !s.granted || !s.hasDevice -> BigButton(tr("Continuer la mise en route", "Continue setup"), null, a.setup)
                else -> BigButton(tr("Connecter", "Connect"), R.drawable.ic_bolt, a.connect)
            }
            Phase.CONNECTING -> {}
            Phase.MUTED -> BigButton(tr("Rétablir le micro", "Unmute microphone"), R.drawable.ic_mic, { a.mute(false) })
            Phase.LISTENING -> BigButton(tr("J'ai fini de parler", "I'm done talking"), R.drawable.ic_stop, a.endTalk)
            Phase.THINKING, Phase.SPEAKING -> BigButton(tr("Faire taire", "Silence"), R.drawable.ic_stop, a.silence)
            Phase.IDLE, Phase.ERROR -> BigButton(tr("Parler", "Talk"), R.drawable.ic_mic, a.talk, s.controlUp)
        }
        if (s.phase != Phase.OFF) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (s.phase != Phase.CONNECTING && s.phase != Phase.MUTED)
                FilledTonalButton({ a.mute(true) }, Modifier.weight(1f).heightIn(min = 52.dp)) { Text(tr("Couper le micro", "Mute mic")) }
            OutlinedButton(a.disconnect, Modifier.weight(1f).heightIn(min = 52.dp)) { Text(tr("Déconnecter", "Disconnect")) }
        }
    }
}

internal fun stepsLeft(n: Int) = if (n == 1) tr("Il reste 1 étape", "1 step left") else tr("Il reste $n étapes", "$n steps left")

@Composable
private fun Talk(s: HomeState, a: HomeActions) {
    if (s.missing.isNotEmpty()) {
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stepsLeft(s.missing.size), style = MaterialTheme.typography.titleMedium)
                s.missing.forEach { Text("○ ${it.todo}") }
                if (SetupStep.GEMINI in s.missing) Hint(tr("Sans Gemini, le Bolt ne peut pas répondre à tes questions.", "Without Gemini, the Bolt can't answer your questions."))
                // Sinon le gros bouton le fait déjà
                if (s.phase != Phase.OFF || s.granted && s.hasDevice) TextButton(a.setup, Modifier.align(Alignment.End)) { Text(tr("Continuer", "Continue")) }
            }
        }
    }
    if (!s.geminiReady) return
    val c = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (s.heard.isNotBlank()) Bubble(s.heard, c.secondaryContainer, c.onSecondaryContainer, Modifier.align(Alignment.End), true)
        if (s.said.isNotBlank()) Bubble(s.said, c.surfaceContainer, c.onSurface, Modifier.align(Alignment.Start), false)
    }
}

@Composable
private fun Bubble(text: String, color: Color, on: Color, modifier: Modifier, mine: Boolean) {
    Surface(modifier.widthIn(max = 320.dp), color = color, contentColor = on,
        shape = RoundedCornerShape(20.dp, 20.dp, if (mine) 6.dp else 20.dp, if (mine) 20.dp else 6.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(if (mine) tr("Toi", "You") else "Gemini", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(text.trim(), style = MaterialTheme.typography.bodyLarge)
        }
    }
}
