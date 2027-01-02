package bolt.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val Yellow = Color(0xFFFFD21F)
private val Ink = Color(0xFF17181A)

private val Dark = darkColorScheme(
    primary = Yellow, onPrimary = Ink, primaryContainer = Yellow, onPrimaryContainer = Ink,
    secondary = Color(0xFFC9CBD0), onSecondary = Ink, secondaryContainer = Color(0xFF34363B), onSecondaryContainer = Color(0xFFF1F1EE),
    tertiary = Color(0xFFFF9248), onTertiary = Ink,
    background = Color(0xFF101113), onBackground = Color(0xFFF1F1EE), surface = Color(0xFF101113), onSurface = Color(0xFFF1F1EE),
    surfaceVariant = Color(0xFF292B2F), onSurfaceVariant = Color(0xFFABAEB5),
    surfaceContainerLowest = Color(0xFF0B0C0D), surfaceContainerLow = Color(0xFF17181B), surfaceContainer = Color(0xFF1B1C20),
    surfaceContainerHigh = Color(0xFF232529), surfaceContainerHighest = Color(0xFF2C2E33),
    outline = Color(0xFF7D8087), outlineVariant = Color(0xFF383A40), error = Color(0xFFFF8A80), onError = Ink
)

private val Light = lightColorScheme(
    primary = Ink, onPrimary = Color.White, primaryContainer = Yellow, onPrimaryContainer = Ink,
    secondary = Color(0xFF55585F), onSecondary = Color.White, secondaryContainer = Color(0xFFE4E4DF), onSecondaryContainer = Ink,
    tertiary = Color(0xFFB04A00), onTertiary = Color.White,
    background = Color(0xFFF4F4F1), onBackground = Ink, surface = Color(0xFFF4F4F1), onSurface = Ink,
    surfaceVariant = Color(0xFFE4E4DF), onSurfaceVariant = Color(0xFF5A5D63),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White, surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFEBEBE7), surfaceContainerHighest = Color(0xFFE2E2DD),
    outline = Color(0xFF7B7E84), outlineVariant = Color(0xFFD5D5CF), error = Color(0xFFB3261E), onError = Color.White
)

private val BoltShapes = Shapes(
    small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(24.dp)
)

/** Suit le mode clair ou sombre du téléphone, ou celui choisi dans Réglages ([Appearance]). Jaune : actif. Orange : micro coupé, comme le voyant du Bolt. */
@Composable
internal fun BoltTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (dark) Dark else Light, shapes = BoltShapes, content = content)

/** Groupe de réglages : un titre, puis une surface arrondie. */
@Composable
internal fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.padding(start = 4.dp).semantics { heading() },
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
}

/** Texte d'aide sous un réglage. */
@Composable
internal fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
internal fun ToggleRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    // Toute la ligne se touche, pas seulement l'interrupteur
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = null)
    }
}
