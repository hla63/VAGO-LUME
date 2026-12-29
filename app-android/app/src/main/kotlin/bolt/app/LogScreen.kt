package bolt.app

import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bolt.core.tr

@Composable
internal fun LogScreen(logs: List<LogLine>, summary: String, canShareSound: Boolean, onShareLog: () -> Unit, onShareSound: () -> Unit,
                       onClear: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    // Suit les nouvelles lignes, sauf si on est remonté pour lire
    var follow by remember { mutableStateOf(true) }
    val dragged by list.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) { if (dragged) follow = false }
    LaunchedEffect(list) { snapshotFlow { !list.isScrollInProgress && !list.canScrollForward }.collect { if (it) follow = true } }
    LaunchedEffect(logs, follow) { if (follow && logs.isNotEmpty()) list.scrollToItem(logs.size - 1) }

    Column(modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Hint(summary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val pad = PaddingValues(horizontal = 8.dp)
            Button(onShareLog, Modifier.weight(1.3f), contentPadding = pad) { Text(tr("Partager", "Share"), maxLines = 1) }
            FilledTonalButton(onShareSound, Modifier.weight(1f), enabled = canShareSound, contentPadding = pad) { Text(tr("Son", "Sound"), maxLines = 1) }
            OutlinedButton(onClear, Modifier.weight(1f), enabled = logs.isNotEmpty(), contentPadding = pad) { Text(tr("Effacer", "Clear"), maxLines = 1) }
        }
        Surface(Modifier.weight(1f).fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = c.surfaceContainer) {
            Box(Modifier.fillMaxSize()) {
                if (logs.isEmpty()) Text(tr("Rien pour l'instant. Les échanges avec le Bolt s'afficheront ici.", "Nothing yet. Exchanges with the Bolt will appear here."),
                    Modifier.align(Alignment.Center).padding(32.dp), color = c.onSurfaceVariant)
                LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
                    items(logs, key = { it.id }) { (_, line) ->
                        val what = line.substringAfter("  ")
                        val color = when {
                            listOf("ERR", "REFUSÉ", "REFUSED").any { what.startsWith(it) } -> c.error
                            listOf("ATTENTION", "RÉGLAGE", "WARNING", "SETTING").any { what.startsWith(it) } -> c.tertiary
                            what.startsWith("TX") || what.startsWith("RX") || what.startsWith("MSG") -> c.onSurfaceVariant
                            else -> c.onSurface
                        }
                        Text(line, color = color, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp)
                    }
                }
                if (!follow) Button({ follow = true }, Modifier.align(Alignment.BottomCenter).padding(12.dp)) { Text(tr("Revenir à la fin", "Back to the end")) }
            }
        }
    }
}
