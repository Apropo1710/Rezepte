package de.rezepte.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Die Dichte ohne die Schriftstufe der App, damit der Kochmodus unverändert bleibt. */
val LocalBaseDensity = compositionLocalOf<androidx.compose.ui.unit.Density> { error("LocalBaseDensity fehlt") }

val TextScales = listOf("Normal" to 1f, "Groß" to 1.2f, "Sehr groß" to 1.4f)

/** Einfache Navigation ohne Zusatzbibliothek. Der Stand wird mitgeschrieben, damit er ein Beenden der App im Hintergrund überlebt. */
object Nav {
    private var current by mutableStateOf<Screen>(Screen.Home)
    var screen: Screen
        get() = current
        set(v) { current = v; UiState.onScreen(v) }

    var pendingShare by mutableStateOf<String?>(null)

    private var drafts by mutableStateOf<List<Draft>>(emptyList())
    /** Gefundene KI-Rezepte, die noch geprüft werden. Bleiben erhalten, bis sie gespeichert oder verworfen sind. */
    var pendingDrafts: List<Draft>
        get() = drafts
        set(v) { drafts = v; UiState.onDrafts(v) }

    var pendingShareImages by mutableStateOf<List<android.net.Uri>>(emptyList())

    fun restore(s: Screen, d: List<Draft>) { current = s; drafts = d }
}

/** Merkt sich Bildschirm, offene Prüfliste und das halb bearbeitete Rezept, falls Android die App im Hintergrund beendet. */
object UiState {
    const val WIP = "wip_edit"
    private const val SCREEN = "ui_screen"
    private const val DRAFTS = "ui_drafts"

    fun onScreen(v: Screen) {
        val c = AppState.context ?: return
        Store.putString(c, SCREEN, when (v) {
            is Screen.Detail -> "detail:" + v.id
            is Screen.Edit -> "edit"
            Screen.Settings -> "settings"
            Screen.Labels -> "labels"
            else -> ""
        })
        if (v !is Screen.Edit) Store.putString(c, WIP, "")
    }

    fun onDrafts(l: List<Draft>) {
        val c = AppState.context ?: return
        Store.putString(c, DRAFTS, if (l.isEmpty()) "" else AiImport.toJson(l))
    }

    fun saveWip(c: android.content.Context, r: Recipe) = Store.putString(c, WIP, DbJson.recipeToJson(r).toString())

    /** Nur nach einem Neustart durch Android aufrufen, nicht bei einem normalen Start. */
    fun restore(c: android.content.Context) {
        val screen = Store.getString(c, SCREEN)
        val restored: Screen = when {
            screen.startsWith("detail:") -> screen.removePrefix("detail:").let { id ->
                if (AppState.db.recipes.any { it.id == id && !it.deleted }) Screen.Detail(id) else Screen.Home
            }
            screen == "settings" -> Screen.Settings
            screen == "labels" -> Screen.Labels
            screen == "edit" -> runCatching { Screen.Edit(DbJson.recipeFromJson(org.json.JSONObject(Store.getString(c, WIP)))) }.getOrDefault(Screen.Home)
            else -> Screen.Home
        }
        val raw = Store.getString(c, DRAFTS)
        val drafts = if (raw.isBlank()) emptyList() else AiImport.parse(raw)
        Nav.restore(restored, drafts)
    }
}

sealed class Screen {
    object Home : Screen()
    object Settings : Screen()
    object Labels : Screen()
    data class Detail(val id: String) : Screen()
    data class Edit(val draft: Recipe) : Screen()
}

val RecipeColors = listOf(0xFF4A2418, 0xFF4A3418, 0xFF3B3A18, 0xFF3D2A18, 0xFF183A4A, 0xFF4A1F2A).map { Color(it) }
fun colorFor(r: Recipe) = RecipeColors[(r.id.hashCode().and(0x7fffffff)) % RecipeColors.size]
fun emojiFor(db: Db, r: Recipe): String =
    (r.mealIds + r.methodIds + r.categoryIds).firstNotNullOfOrNull { id -> (db.meals + db.methods + db.categories).firstOrNull { it.id == id }?.emoji?.ifBlank { null } } ?: "🍽️"

fun durText(m: Int) = when {
    m <= 0 -> ""
    m >= 60 -> "${m / 60} Std." + if (m % 60 > 0) " ${m % 60} Min." else ""
    else -> "$m Min."
}

fun fmt(n: Double): String {
    val r = Math.round(n * 100) / 100.0
    return (if (r == Math.floor(r)) r.toLong().toString() else r.toString()).replace('.', ',')
}

@Composable
fun Title(text: String) = Text(text, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 12.dp))

@Composable
fun SectionHead(text: String) = Text(text.uppercase(), color = Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
    modifier = Modifier.padding(top = 18.dp, bottom = 8.dp))

@Composable
fun Tag(text: String, accent: Boolean = false) = Box(
    Modifier.background(if (accent) AccentDim else Card2, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 5.dp)
) { Text(text, fontSize = 12.sp, color = if (accent) Accent else Muted) }

@Composable
fun ChipRow(options: List<Pair<String, String>>, selected: String?, onSelect: (String?) -> Unit, allLabel: String = "Alle") {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 6.dp)) {
        item { FilterChip(selected = selected == null, onClick = { onSelect(null) }, label = { Text(allLabel) }) }
        items(options) { (id, label) ->
            FilterChip(selected = selected == id, onClick = { onSelect(if (selected == id) null else id) }, label = { Text(label) })
        }
    }
}

@Composable
fun BigButton(text: String, secondary: Boolean = false, onClick: () -> Unit) {
    Button(
        onClick = onClick, modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(52.dp), shape = RoundedCornerShape(16.dp),
        colors = if (secondary) ButtonDefaults.buttonColors(containerColor = Card2, contentColor = TextC) else ButtonDefaults.buttonColors()
    ) { Text(text, fontWeight = FontWeight.Bold, fontSize = 16.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
}

@Composable
fun RowCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().padding(bottom = 8.dp).background(Card, RoundedCornerShape(14.dp))
            .let { if (onClick != null) it.clickable { onClick() } else it }.padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, content = content
    )
}

/** Ein einzelnes Foto nach Id, ohne Foto eine graue Fläche. */
@Composable
fun PhotoImage(id: String, modifier: Modifier, sample: Int = 1, fit: Boolean = false) {
    val c = androidx.compose.ui.platform.LocalContext.current
    val v = Photos.version
    val bmp = remember(id, v, sample) { Photos.bitmap(c, id, sample) }
    if (bmp != null) androidx.compose.foundation.Image(bmp, null, modifier,
        contentScale = if (fit) androidx.compose.ui.layout.ContentScale.Fit else androidx.compose.ui.layout.ContentScale.Crop)
    else Box(modifier.background(Card2))
}

/** Foto des Rezepts im Format 4:3, ohne Foto ein Symbol auf Farbfläche. */
@Composable
fun RecipeImage(r: Recipe, db: Db, modifier: Modifier, emojiSize: androidx.compose.ui.unit.TextUnit, sample: Int = 1) {
    val c = androidx.compose.ui.platform.LocalContext.current
    val v = Photos.version
    val bmp = remember(r.photo, v, sample) { if (r.photo.isBlank()) null else Photos.bitmap(c, r.photo, sample) }
    if (bmp != null) {
        androidx.compose.foundation.Image(bmp, null, modifier, contentScale = androidx.compose.ui.layout.ContentScale.Crop)
    } else {
        Box(modifier.background(colorFor(r)), contentAlignment = Alignment.Center) { Text(emojiFor(db, r), fontSize = emojiSize) }
    }
}
