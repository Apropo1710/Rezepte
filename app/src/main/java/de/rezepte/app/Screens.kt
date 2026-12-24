package de.rezepte.app

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType

@Composable
fun RezepteApp() {
    val screen = Nav.screen
    if (screen != Screen.Home) BackHandler { Nav.screen = if (screen == Screen.Labels) Screen.Settings else Screen.Home }
    Surface(Modifier.fillMaxSize(), color = Bg) {
        Box(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            when (screen) {
                Screen.Home -> HomeScreen()
                Screen.Settings -> SettingsScreen()
                Screen.Labels -> LabelsScreen()
                is Screen.Detail -> DetailScreen(screen.id)
                is Screen.Edit -> EditScreen(screen.draft)
            }
        }
    }
    ShareHandler()
}

/** Geteilter Link oder Text öffnet direkt den Import. */
@Composable
fun ShareHandler() {
    val shared = Nav.pendingShare ?: return
    ImportDialog(initial = shared, onClose = { Nav.pendingShare = null })
}

@Composable
fun HomeScreen() {
    val db = AppState.db
    var q by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf<String?>(null) }
    var meth by remember { mutableStateOf<String?>(null) }
    var favs by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    val list = Search.filter(db, q, cat, meth, favs)
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Rezepte", fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { favs = !favs }) {
                    Icon(if (favs) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "Favoriten", tint = Accent)
                }
                IconButton(onClick = { Nav.screen = Screen.Settings }) { Icon(Icons.Default.Settings, "Einstellungen", tint = Muted) }
            }
            if (Sync.connected) Text("● Sync mit ioBroker aktiv", color = Color(0xFF7BD88F), fontSize = 12.sp)
            OutlinedTextField(
                value = q, onValueChange = { q = it }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                placeholder = { Text("Suchen: Titel, Zutat, Notiz …") }, leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (q.isNotEmpty()) IconButton(onClick = { q = "" }) { Icon(Icons.Default.Close, "Leeren") } },
                shape = RoundedCornerShape(16.dp)
            )
            ChipRow(db.live().categories.map { it.id to "${it.emoji} ${it.name}".trim() }, cat, { cat = it }, "Alle Kategorien")
            ChipRow(db.live().methods.map { it.id to "${it.emoji} ${it.name}".trim() }, meth, { meth = it }, "Jede Zubereitung")
            if (list.isEmpty()) {
                Text(
                    if (db.recipes.none { !it.deleted }) "Noch keine Rezepte. Tippe unten rechts auf +, um das erste hinzuzufügen."
                    else "Nichts gefunden. Anderen Filter probieren.",
                    color = Muted, modifier = Modifier.padding(top = 24.dp)
                )
            }
            LazyVerticalGrid(GridCells.Fixed(2), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp)) {
                items(list, key = { it.id }) { r ->
                    Column(Modifier.background(Card, RoundedCornerShape(18.dp)).clickable { Nav.screen = Screen.Detail(r.id) }) {
                        Box(Modifier.fillMaxWidth().height(96.dp).background(colorFor(r), RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)),
                            contentAlignment = Alignment.Center) { Text(emojiFor(db, r), fontSize = 42.sp) }
                        Column(Modifier.padding(10.dp)) {
                            Text((if (r.favorite) "♥ " else "") + r.title, fontWeight = FontWeight.SemiBold, maxLines = 2)
                            val meta = (r.methodIds.mapNotNull { id -> db.methods.firstOrNull { it.id == id }?.name } + durText(r.minutes)).filter { it.isNotBlank() }
                            Text(meta.joinToString(" · "), color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp), maxLines = 2)
                        }
                    }
                }
            }
        }
        FloatingActionButton(
            onClick = { showImport = true }, containerColor = Accent, contentColor = Color(0xFF1A0D00),
            modifier = Modifier.align(Alignment.BottomEnd).padding(18.dp)
        ) { Icon(Icons.Default.Add, "Rezept hinzufügen") }
    }
    if (showImport) ImportDialog(initial = "", onClose = { showImport = false })
}

@Composable
fun ImportDialog(initial: String, onClose: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var drafts by remember { mutableStateOf<List<Draft>?>(null) }
    var copied by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    fun openEditor(r: Recipe) { onClose(); Nav.screen = Screen.Edit(r) }
    fun run() {
        val t = text.trim()
        if (t.isEmpty()) { error = "Bitte Link oder Text einfügen."; return }
        val ai = AiImport.parse(t)
        if (ai.isNotEmpty()) { drafts = ai; return }
        if (Importer.looksLikeUrl(t)) {
            busy = true; error = null
            scope.launch {
                val res = withContext(Dispatchers.IO) { Importer.fromUrl(t) }
                busy = false
                res.onSuccess { openEditor(it) }.onFailure { error = it.message ?: "Laden fehlgeschlagen" }
            }
        } else openEditor(TextImport.parse(t))
    }
    drafts?.let { list -> PreviewDialog(list, onBack = { drafts = null }, onDone = onClose); return }
    Dialog(onDismissRequest = onClose) {
        Column(Modifier.background(Bg, RoundedCornerShape(24.dp)).padding(18.dp).verticalScroll(rememberScrollState())) {
            Text("Rezept hinzufügen", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("Füge einen Link, einen Rezepttext oder die Antwort einer KI-App ein. Diktieren geht mit dem Mikrofon deiner Tastatur.",
                color = Muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
            OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 260.dp),
                placeholder = { Text("https://… oder Text") })
            error?.let { Text(it, color = Color(0xFFFF8A80), fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 10.dp))
            BigButton(if (busy) "Lade …" else "Weiter") { if (!busy) run() }
            BigButton(if (copied) "Kopiert. Jetzt in ChatGPT oder Claude einfügen" else "Anweisung für KI-App kopieren", secondary = true) {
                clipboard.setText(androidx.compose.ui.text.AnnotatedString(AiImport.prompt(AppState.db))); copied = true
            }
            Text("Gib der KI-App die Anweisung zusammen mit Link, Text oder Screenshot. Ihre Antwort fügst du hier ein oder teilst sie an diese App.",
                color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            BigButton("Leeres Rezept anlegen", secondary = true) { openEditor(Recipe(portions = 2)) }
            BigButton("Abbrechen", secondary = true) { onClose() }
        }
    }
}

@Composable
fun PreviewDialog(drafts: List<Draft>, onBack: () -> Unit, onDone: () -> Unit) {
    val db = AppState.db
    val dup = drafts.map { AiImport.isDuplicate(db, it) }
    var chosen by remember { mutableStateOf(drafts.indices.filter { !dup[it] }.toSet()) }
    Dialog(onDismissRequest = onBack) {
        Column(Modifier.background(Bg, RoundedCornerShape(24.dp)).padding(18.dp)) {
            Text("${drafts.size} Rezept${if (drafts.size == 1) "" else "e"} gefunden", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("Prüfe die Auswahl. Rezepte, die es schon gibt, sind abgewählt.", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
            LazyColumn(Modifier.heightIn(max = 380.dp)) {
                items(drafts.size) { i ->
                    val d = drafts[i]
                    RowCard(onClick = { chosen = if (i in chosen) chosen - i else chosen + i }) {
                        Column(Modifier.weight(1f)) {
                            Text(d.recipe.title, fontWeight = FontWeight.SemiBold)
                            Text(
                                listOf("${d.recipe.ingredients.size} Zutaten", "${d.recipe.steps.size} Schritte") .plus(d.categories + d.methods).joinToString(" · "),
                                color = Muted, fontSize = 12.sp
                            )
                            if (dup[i]) Text("Gibt es schon", color = Accent, fontSize = 12.sp)
                        }
                        Checkbox(checked = i in chosen, onCheckedChange = { chosen = if (it) chosen + i else chosen - i })
                    }
                }
            }
            BigButton("${chosen.size} übernehmen") {
                if (chosen.isNotEmpty()) { AppState.importDrafts(drafts.filterIndexed { i, _ -> i in chosen }); onDone() }
            }
            BigButton("Zurück", secondary = true) { onBack() }
        }
    }
}

@Composable
fun DetailScreen(id: String) {
    val db = AppState.db
    val r = db.recipes.firstOrNull { it.id == id && !it.deleted }
    if (r == null) { Nav.screen = Screen.Home; return }
    var portions by remember(id) { mutableIntStateOf(r.portions.coerceAtLeast(1)) }
    var cooking by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val k = portions.toDouble() / r.portions.coerceAtLeast(1)
    if (cooking) { CookMode(r) { cooking = false }; return }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { Nav.screen = Screen.Home }) { Icon(Icons.Default.ArrowBack, "Zurück", tint = Accent) }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { AppState.toggleFavorite(r) }) {
                Icon(if (r.favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "Favorit", tint = Accent)
            }
        }
        Box(Modifier.fillMaxWidth().height(150.dp).background(colorFor(r), RoundedCornerShape(22.dp)), contentAlignment = Alignment.Center) {
            Text(emojiFor(db, r), fontSize = 72.sp)
        }
        Text(r.title, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp))
        FlowRowTags(
            r.categoryIds.mapNotNull { c -> db.categories.firstOrNull { it.id == c }?.name }.map { it to false } +
                r.methodIds.mapNotNull { m -> db.methods.firstOrNull { it.id == m }?.name }.map { it to true } +
                listOfNotNull(durText(r.minutes).ifBlank { null }?.let { "⏱ $it" to false }, if (r.tempC > 0) "${r.tempC} °C" to false else null)
        )
        RowCard {
            Text("Portionen")
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { portions = (portions - 1).coerceAtLeast(1) }) { Icon(Icons.Default.Remove, "Weniger") }
                Text("$portions", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                IconButton(onClick = { portions++ }) { Icon(Icons.Default.Add, "Mehr") }
            }
        }
        if (r.ingredients.isNotEmpty()) SectionHead("Zutaten")
        r.ingredients.forEach { i ->
            val s = i.scaled(k)
            Row(Modifier.padding(vertical = 7.dp)) {
                Text(listOfNotNull(s.amount?.let { fmt(it) }, s.unit.ifBlank { null }).joinToString(" "), color = Accent, fontWeight = FontWeight.Bold,
                    modifier = Modifier.widthIn(min = 84.dp))
                Text(s.name)
            }
        }
        if (r.steps.isNotEmpty()) SectionHead("Zubereitung")
        r.steps.forEachIndexed { n, s -> StepRow(n + 1, s, 16.sp) }
        if (r.note.isNotBlank()) { SectionHead("Notiz"); Text(r.note, color = Muted) }
        if (r.source.isNotBlank()) Text("Quelle: ${r.source}", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
        BigButton("▶ Kochmodus") { cooking = true }
        BigButton("Bearbeiten", secondary = true) { Nav.screen = Screen.Edit(r) }
        BigButton("Löschen", secondary = true) { confirmDelete = true }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Rezept löschen?") }, text = { Text(r.title) },
        confirmButton = { TextButton(onClick = { AppState.deleteRecipe(r.id); confirmDelete = false; Nav.screen = Screen.Home }) { Text("Löschen") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Abbrechen") } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlowRowTags(tags: List<Pair<String, Boolean>>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 8.dp)) {
        tags.forEach { (t, a) -> Tag(t, a) }
    }
}

@Composable
fun StepRow(n: Int, text: String, size: androidx.compose.ui.unit.TextUnit) {
    Row(Modifier.padding(bottom = 12.dp)) {
        Box(Modifier.size(26.dp).background(AccentDim, androidx.compose.foundation.shape.CircleShape), contentAlignment = Alignment.Center) {
            Text("$n", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(12.dp))
        Text(text, fontSize = size, lineHeight = size * 1.35f)
    }
}

/** Große Schrift, Display bleibt an. */
@Composable
fun CookMode(r: Recipe, onClose: () -> Unit) {
    val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    BackHandler { onClose() }
    Column(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black).verticalScroll(rememberScrollState()).padding(20.dp)) {
        TextButton(onClick = onClose) { Text("✕ Beenden", color = Accent) }
        Text(r.title, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("Das Display bleibt an.", color = Muted, modifier = Modifier.padding(bottom = 16.dp))
        r.ingredients.forEach { i -> Text("• " + listOfNotNull(i.amount?.let { fmt(it) }, i.unit.ifBlank { null }, i.name).joinToString(" "), fontSize = 20.sp, modifier = Modifier.padding(bottom = 4.dp)) }
        Spacer(Modifier.height(16.dp))
        r.steps.forEachIndexed { n, s -> StepRow(n + 1, s, 22.sp) }
    }
}

private fun ingToText(i: Ingredient) = listOfNotNull(i.amount?.let { fmt(it) }, i.unit.ifBlank { null }, i.name).joinToString(" ")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditScreen(draft: Recipe) {
    val db = AppState.db.live()
    var title by remember { mutableStateOf(draft.title) }
    var cats by remember { mutableStateOf(draft.categoryIds.toSet()) }
    var meths by remember { mutableStateOf(draft.methodIds.toSet()) }
    var ings by remember { mutableStateOf(draft.ingredients.joinToString("\n") { ingToText(it) }) }
    var steps by remember { mutableStateOf(draft.steps.joinToString("\n")) }
    var minutes by remember { mutableStateOf(if (draft.minutes > 0) draft.minutes.toString() else "") }
    var temp by remember { mutableStateOf(if (draft.tempC > 0) draft.tempC.toString() else "") }
    var portions by remember { mutableStateOf(draft.portions.toString()) }
    var note by remember { mutableStateOf(draft.note) }
    var newCat by remember { mutableStateOf("") }
    var newMeth by remember { mutableStateOf("") }
    val back = { Nav.screen = if (AppState.db.recipes.any { it.id == draft.id && !it.deleted }) Screen.Detail(draft.id) else Screen.Home }
    BackHandler { back() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { back() }) { Text("‹ Abbrechen", color = Accent) }
        }
        Title(if (AppState.db.recipes.any { it.id == draft.id }) "Rezept bearbeiten" else "Neues Rezept")
        OutlinedTextField(title, { title = it }, label = { Text("Titel") }, modifier = Modifier.fillMaxWidth())
        SectionHead("Kategorien")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            db.categories.forEach { c -> FilterChip(c.id in cats, { cats = if (c.id in cats) cats - c.id else cats + c.id }, { Text("${c.emoji} ${c.name}".trim()) }) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(newCat, { newCat = it }, singleLine = true, label = { Text("Neue Kategorie") }, modifier = Modifier.weight(1f))
            TextButton(onClick = {
                val n = newCat.trim()
                if (n.isNotEmpty()) { val l = Label("c_" + java.util.UUID.randomUUID(), n); AppState.saveLabel(true, l); cats = cats + l.id; newCat = "" }
            }) { Text("Hinzufügen") }
        }
        SectionHead("Zubereitung (mehrere möglich)")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            db.methods.forEach { m -> FilterChip(m.id in meths, { meths = if (m.id in meths) meths - m.id else meths + m.id }, { Text("${m.emoji} ${m.name}".trim()) }) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(newMeth, { newMeth = it }, singleLine = true, label = { Text("Neue Zubereitungsart") }, modifier = Modifier.weight(1f))
            TextButton(onClick = {
                val n = newMeth.trim()
                if (n.isNotEmpty()) { val l = Label("m_" + java.util.UUID.randomUUID(), n); AppState.saveLabel(false, l); meths = meths + l.id; newMeth = "" }
            }) { Text("Hinzufügen") }
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val kb = KeyboardOptions(keyboardType = KeyboardType.Number)
            OutlinedTextField(minutes, { minutes = it.filter(Char::isDigit) }, label = { Text("Minuten") }, singleLine = true, keyboardOptions = kb, modifier = Modifier.weight(1f))
            OutlinedTextField(temp, { temp = it.filter(Char::isDigit) }, label = { Text("°C") }, singleLine = true, keyboardOptions = kb, modifier = Modifier.weight(1f))
            OutlinedTextField(portions, { portions = it.filter(Char::isDigit) }, label = { Text("Portionen") }, singleLine = true, keyboardOptions = kb, modifier = Modifier.weight(1f))
        }
        OutlinedTextField(ings, { ings = it }, label = { Text("Zutaten (eine pro Zeile, z. B. 2 EL Öl)") }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 120.dp))
        OutlinedTextField(steps, { steps = it }, label = { Text("Schritte (einer pro Zeile)") }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 140.dp))
        OutlinedTextField(note, { note = it }, label = { Text("Notiz") }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        BigButton("Speichern") {
            if (title.isBlank()) return@BigButton
            val r = draft.copy(
                title = title.trim(), categoryIds = cats.toList(), methodIds = meths.toList(),
                ingredients = ings.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { SchemaOrg.parseIngredient(it) },
                steps = steps.lines().map { it.trim() }.filter { it.isNotEmpty() },
                minutes = minutes.toIntOrNull() ?: 0, tempC = temp.toIntOrNull() ?: 0, portions = (portions.toIntOrNull() ?: 2).coerceAtLeast(1), note = note.trim()
            )
            AppState.saveRecipe(r)
            Nav.screen = Screen.Detail(r.id)
        }
    }
}

@Composable
fun SettingsScreen() {
    val c = LocalContext.current
    var on by remember { mutableStateOf(Sync.enabled(c)) }
    var url by remember { mutableStateOf(Sync.url(c)) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        TextButton(onClick = { Nav.screen = Screen.Home }) { Text("‹ Zurück", color = Accent) }
        Title("Einstellungen")
        SectionHead("Abgleich mit ioBroker")
        RowCard {
            Text("Sync einschalten")
            Switch(on, { on = it; Store.putBool(c, "sync_on", it); AppState.restartSync() })
        }
        OutlinedTextField(url, { url = it }, singleLine = true, label = { Text("Adresse, z. B. 192.168.0.10") }, modifier = Modifier.fillMaxWidth())
        BigButton("Adresse speichern und verbinden", secondary = true) {
            url = Sync.normalize(url); Store.putString(c, "iobroker_url", url); AppState.restartSync()
        }
        Text("Status: ${Sync.status}", color = Muted, modifier = Modifier.padding(top = 8.dp))
        Text("Der Abgleich läuft im Heimnetz. Alle Rezepte liegen zusätzlich auf jedem Handy und sind auch ohne Netz da.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        SectionHead("Verwalten")
        RowCard(onClick = { Nav.screen = Screen.Labels }) { Text("Kategorien und Zubereitungsarten"); Text("›") }
    }
}

@Composable
fun LabelsScreen() {
    val db = AppState.db.live()
    var editing by remember { mutableStateOf<Pair<Boolean, Label>?>(null) }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp)) {
        item {
            TextButton(onClick = { Nav.screen = Screen.Settings }) { Text("‹ Zurück", color = Accent) }
            Title("Kategorien und Zubereitung")
            SectionHead("Kategorien")
        }
        items(db.categories) { l -> RowCard(onClick = { editing = true to l }) { Text("${l.emoji} ${l.name}".trim()); Text("Bearbeiten", color = Muted, fontSize = 12.sp) } }
        item { SectionHead("Zubereitung") }
        items(db.methods) { l -> RowCard(onClick = { editing = false to l }) { Text("${l.emoji} ${l.name}".trim()); Text("Bearbeiten", color = Muted, fontSize = 12.sp) } }
    }
    editing?.let { (isCat, l) ->
        var name by remember(l.id) { mutableStateOf(l.name) }
        var emoji by remember(l.id) { mutableStateOf(l.emoji) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Bearbeiten") },
            text = { Column {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") })
                OutlinedTextField(emoji, { emoji = it.take(4) }, singleLine = true, label = { Text("Symbol (Emoji)") }, modifier = Modifier.padding(top = 8.dp))
            } },
            confirmButton = { TextButton(onClick = { if (name.isNotBlank()) AppState.saveLabel(isCat, l.copy(name = name.trim(), emoji = emoji.trim())); editing = null }) { Text("Speichern") } },
            dismissButton = { Row {
                TextButton(onClick = { AppState.deleteLabel(isCat, l); editing = null }) { Text("Löschen") }
                TextButton(onClick = { editing = null }) { Text("Abbrechen") }
            } }
        )
    }
}
