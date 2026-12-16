package vault.app

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** A background choice: its colour, the slightly lighter colour for fields and cards, and whether text is dark. */
class Background(val name: String, val color: Color, val surface: Color, val light: Boolean = false)

class Accent(val name: String, val color: Color)

val BACKGROUNDS = listOf(
    Background("Black", Color(0xFF000000), Color(0xFF1A1A1A)),
    Background("Graphite", Color(0xFF1C1B1F), Color(0xFF2B2930)),
    Background("Navy", Color(0xFF0D1B2A), Color(0xFF1B2B3E)),
    Background("Forest", Color(0xFF0F1E17), Color(0xFF1C2F25)),
    Background("Plum", Color(0xFF1E1220), Color(0xFF2E1F31)),
    Background("Light", Color(0xFFF7F5FA), Color(0xFFE8E5EE), light = true),
)

val ACCENTS = listOf(
    Accent("Lavender", Color(0xFFD0BCFF)),
    Accent("Blue", Color(0xFF64B5F6)),
    Accent("Teal", Color(0xFF4DD0C4)),
    Accent("Green", Color(0xFF81C784)),
    Accent("Amber", Color(0xFFFFC857)),
    Accent("Coral", Color(0xFFFF8A65)),
    Accent("Pink", Color(0xFFF48FB1)),
)

/** Look of the app. Only colour choices are kept here, never anything from the vault. */
class ThemePrefs(context: Context) {
    private val prefs = context.getSharedPreferences("look", Context.MODE_PRIVATE)
    var background by mutableIntStateOf(prefs.getInt("background", 1).coerceIn(BACKGROUNDS.indices))
        private set
    var accent by mutableIntStateOf(prefs.getInt("accent", 0).coerceIn(ACCENTS.indices))
        private set

    fun chooseBackground(i: Int) { background = i; prefs.edit().putInt("background", i).apply() }
    fun chooseAccent(i: Int) { accent = i; prefs.edit().putInt("accent", i).apply() }

    fun scheme(): ColorScheme {
        val bg = BACKGROUNDS[background]
        val a = ACCENTS[accent].color
        // On a light background a pale accent is hard to read, so darken it.
        val accentColor = if (bg.light) Color(a.red * 0.55f, a.green * 0.55f, a.blue * 0.55f) else a
        val onAccent = if (bg.light) Color.White else Color.Black
        val base = if (bg.light) lightColorScheme() else darkColorScheme()
        return base.copy(
            primary = accentColor, onPrimary = onAccent,
            secondary = accentColor, onSecondary = onAccent,
            tertiary = accentColor, onTertiary = onAccent,
            secondaryContainer = bg.surface, onSecondaryContainer = accentColor,
            background = bg.color, surface = bg.color,
            surfaceVariant = bg.surface, surfaceContainer = bg.surface,
            surfaceContainerLow = bg.surface, surfaceContainerHigh = bg.surface,
            surfaceContainerHighest = bg.surface, surfaceContainerLowest = bg.color,
        )
    }
}
