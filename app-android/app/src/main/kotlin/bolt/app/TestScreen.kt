package bolt.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import bolt.core.TestReport
import bolt.core.TestStep
import bolt.core.Verdict
import bolt.core.tr
import java.io.IOException

/** Test guidé en plein écran : une consigne à la fois, puis le bilan. */
@Composable
internal fun TestScreen(v: TestView, onGrantBluetooth: () -> Unit) {
    val view = LocalView.current
    DisposableEffect(view) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    BackHandler { GuidedTest.quit() }
    val scroll = rememberScrollState()
    LaunchedEffect(v.step) { scroll.scrollTo(0) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            val wide = maxWidth > maxHeight
            Column(Modifier.widthIn(max = if (wide) 1000.dp else 600.dp).fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (v.step == null) tr("Bilan", "Report") else tr("Étape ${v.step.ordinal + 1} sur ${TestStep.entries.size}", "Step ${v.step.ordinal + 1} of ${TestStep.entries.size}"), Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(GuidedTest::quit) { Text(if (v.step == null) tr("Fermer", "Close") else tr("Arrêter", "Stop")) }
                }
                if (v.step != null) LinearProgressIndicator(progress = { v.step.ordinal.toFloat() / TestStep.entries.size }, modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest)
                val body: @Composable (Modifier) -> Unit = { m ->
                    Column(m.verticalScroll(scroll).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (v.step == null) Report(v) else StepBody(v, v.step, onGrantBluetooth)
                    }
                }
                val buttons = @Composable { if (v.step == null) ReportButtons() else StepButtons(v) }
                // Téléphone couché sur son support : la consigne à gauche, les réponses à droite
                if (wide) Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    body(Modifier.weight(1f).fillMaxHeight())
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) { buttons() }
                } else { body(Modifier.weight(1f).fillMaxWidth()); buttons() }
            }
        }
    }
}

@Composable
private fun StepBody(v: TestView, step: TestStep, onGrantBluetooth: () -> Unit) {
    Text(step.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    if (v.result != null) {
        Text("${v.result.verdict.mark} ${v.result.verdict.label.replaceFirstChar { it.uppercase() }}", Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.titleLarge, color = verdictColor(v.result.verdict))
        if (v.result.detail.isNotEmpty()) Hint(v.result.detail.replaceFirstChar { it.uppercase() })
        return
    }
    Text(v.text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleLarge)
    if (v.listening) Level()
    if (step == TestStep.PERMISSIONS) Checks(onGrantBluetooth)
    if (v.hint.isNotEmpty()) Hint(v.hint)
}

@Composable
private fun Level() {
    val l by GuidedTest.level.collectAsState()
    LinearProgressIndicator(progress = { l }, modifier = Modifier.fillMaxWidth().heightIn(min = 12.dp),
        color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest)
}

@Composable
private fun StepButtons(v: TestView) = Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    v.choices.forEachIndexed { i, c ->
        if (i == 0) MainButton(c) { GuidedTest.answer(v.id, i) }
        else OutlinedButton({ GuidedTest.answer(v.id, i) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(c) }
    }
    if (v.result == null && v.step != TestStep.PERMISSIONS) TextButton(GuidedTest::skip, Modifier.align(Alignment.CenterHorizontally)) { Text(tr("Passer cette étape", "Skip this step")) }
}

@Composable
internal fun MainButton(text: String, onClick: () -> Unit) = Button(onClick, Modifier.fillMaxWidth().heightIn(min = 60.dp), shape = CircleShape,
    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer)) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun verdictColor(v: Verdict) = when (v) {
    Verdict.FAIL -> MaterialTheme.colorScheme.error
    Verdict.WARN -> MaterialTheme.colorScheme.tertiary
    Verdict.SKIPPED -> MaterialTheme.colorScheme.onSurfaceVariant
    Verdict.OK -> MaterialTheme.colorScheme.onSurface
}

/** Autorisations du téléphone, relues à chaque retour dans l'appli. */
@Composable
private fun Checks(onGrantBluetooth: () -> Unit) {
    val ctx = LocalContext.current
    var list by remember { mutableStateOf(GuidedTest.checks(ctx)) }
    LifecycleResumeEffect(Unit) { list = GuidedTest.checks(ctx); onPauseOrDispose { } }
    var asked by remember { mutableStateOf(emptySet<PhoneCheck.Kind>()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { list = GuidedTest.checks(ctx) }
    // Refusée pour de bon, Android ne repose plus la question : au deuxième essai, on ouvre la fiche de l'appli
    fun request(k: PhoneCheck.Kind, vararg p: String) {
        if (k in asked) ctx.openSettings(appSettings(ctx)) else { asked = asked + k; ask.launch(arrayOf(*p)) }
    }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            list.forEach { c ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = c.ok != true, role = Role.Button) {
                    when (c.kind) {
                        PhoneCheck.Kind.BLUETOOTH -> onGrantBluetooth()
                        PhoneCheck.Kind.NOTIFY -> if (Build.VERSION.SDK_INT >= 33) request(c.kind, Manifest.permission.POST_NOTIFICATIONS)
                        PhoneCheck.Kind.CONTACTS -> request(c.kind, Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)
                        PhoneCheck.Kind.OVERLAY -> ctx.openSettings(overlaySettings(ctx))
                        PhoneCheck.Kind.VENDOR -> openVendorPermissions(ctx)
                        PhoneCheck.Kind.BATTERY -> ctx.openSettings(appSettings(ctx))
                        PhoneCheck.Kind.GOOGLE -> ctx.openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", GuidedTest.GOOGLE_APP, null)))
                    }
                }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(c.kind.label, Modifier.weight(1f))
                    Text(when (c.ok) { true -> "✓"; false -> tr("Corriger", "Fix"); null -> tr("À vérifier", "To check") }, style = MaterialTheme.typography.labelLarge,
                        color = when (c.ok) { true -> MaterialTheme.colorScheme.onSurfaceVariant; false -> MaterialTheme.colorScheme.error; null -> MaterialTheme.colorScheme.tertiary })
                }
            }
        }
    }
}

@Composable
private fun Report(v: TestView) {
    Text(TestReport.summary(v.results).replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TestStep.entries.forEach { s ->
                val r = v.results[s]
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(r?.verdict?.mark ?: "–", Modifier.widthIn(min = 16.dp), fontWeight = FontWeight.Bold, color = verdictColor(r?.verdict ?: Verdict.SKIPPED))
                    Column {
                        Text(s.title)
                        val d = if (r == null) tr("pas fait", "not done") else r.detail.ifEmpty { r.verdict.label }
                        Text(d.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    Hint(tr("Le fichier partagé contient ce bilan et le journal du test, sans tes paroles, ni noms, ni messages, ni clé Gemini.", "The shared file contains this report and the test log, without your words, names, messages or Gemini key."))
    Hint(tr("Reste à essayer à la main : un appel, la musique, la navigation, et couper puis remettre le contact.", "Still to be tried by hand: a call, music, navigation, and turning the ignition off and on again."))
}

@Composable
private fun ReportButtons() {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MainButton(tr("Partager le bilan", "Share the report")) {
            try { share(ctx, GuidedTest.export(ctx), "text/plain") } catch (e: IOException) { BoltEngine.log(tr("ERR export : ${e.message}", "ERR export: ${e.message}")) }
        }
        OutlinedButton({
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(tr("Bilan du Bolt", "Bolt report"), GuidedTest.summaryText(ctx)))
        }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(tr("Copier sans le journal", "Copy without the log")) }
    }
}
