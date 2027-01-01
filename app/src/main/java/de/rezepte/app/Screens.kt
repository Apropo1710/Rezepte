package de.rezepte.app

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
    val sys = androidx.compose.ui.platform.LocalDensity.current
    val scaled = androidx.compose.ui.unit.Density(sys.density, sys.fontScale * AppState.textScale)
    CompositionLocalProvider(LocalBaseDensity provides sys, androidx.compose.ui.platform.LocalDensity provides scaled) { RezepteAppContent() }
}

@Composable
fun RezepteAppContent() {
    LaunchedEffect(Unit) { UpdateState.check() }
    val screen = Nav.screen
    var askExit by remember { mutableStateOf(false) }
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    if (screen != Screen.Home) BackHandler { Nav.screen = if (screen == Screen.Labels) Screen.Settings else Screen.Home }
    else BackHandler { askExit = true }
    if (askExit) AlertDialog(
        onDismissRequest = { askExit = false },
        title = { Text("App beenden?") },
        confirmButton = { TextButton(onClick = { askExit = false; activity?.finish() }) { Text("Beenden") } },
        dismissButton = { TextButton(onClick = { askExit = false }) { Text("Abbrechen") } }
    )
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
    val shared = Nav.pendingShare
    val images = Nav.pendingShareImages
    if (shared != null) ImportDialog(initial = shared, onClose = { Nav.pendingShare = null })
    else if (images.isNotEmpty()) ImportDialog(initial = "", initialImages = images, onClose = { Nav.pendingShareImages = emptyList() })
    else if (Nav.pendingDrafts.isNotEmpty() && Nav.screen !is Screen.Edit) {
        PreviewDialog(Nav.pendingDrafts, onBack = { Nav.pendingDrafts = emptyList() }, onDone = { Nav.pendingDrafts = emptyList() },
            onOpen = { d -> val r = AppState.prepareDraft(d); Nav.pendingDrafts = Nav.pendingDrafts - d; Nav.screen = Screen.Edit(r) })
    }
}

@Composable
fun HomeScreen() {
    val db = AppState.db
    var f by remember { mutableStateOf(Filters(sort = AppState.sortBy)) }
    var showSort by remember { mutableStateOf(false) }
    var showImport by rememberSaveable { mutableStateOf(false) }
    var showFilter by remember { mutableStateOf(false) }
    val list = Search.filter(db, f)
    val names = (db.categories + db.methods + db.meals).associate { it.id to it.name }
    val active = (f.mealIds + f.categoryIds + f.methodIds).mapNotNull { id -> names[id]?.let { id to it } }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Rezepte", fontSize = 28.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.weight(1f))
                if (UpdateState.newer != null) AssistChip(onClick = { Nav.screen = Screen.Settings }, label = { Text("Update ${UpdateState.newer}", fontSize = 12.sp) })
                Box {
                    IconButton(onClick = { showSort = true }) { Icon(Icons.Default.SwapVert, "Sortieren", tint = Muted) }
                    DropdownMenu(expanded = showSort, onDismissRequest = { showSort = false }) {
                        SortBy.values().forEach { o ->
                            DropdownMenuItem(
                                text = { Text((if (f.sort == o) "✓  " else "     ") + o.label + if (o == SortBy.TITLE) " (A bis Z)" else "") },
                                onClick = { f = f.copy(sort = o); AppState.changeSort(o); showSort = false }
                            )
                        }
                    }
                }
                IconButton(onClick = { AppState.changeListView(!AppState.listView) }) {
                    Icon(if (AppState.listView) Icons.Default.GridView else Icons.Default.ViewList, if (AppState.listView) "Als Kacheln anzeigen" else "Als Liste anzeigen", tint = Muted)
                }
                if (Sync.connected) Text("●", color = Color(0xFF7BD88F), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 2.dp))
                IconButton(onClick = { Nav.screen = Screen.Settings }) { Icon(Icons.Default.Settings, "Einstellungen", tint = Muted) }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = f.query, onValueChange = { f = f.copy(query = it) }, singleLine = true, modifier = Modifier.weight(1f),
                    placeholder = { Text("Rezept suchen", maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }, leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = { if (f.query.isNotEmpty()) IconButton(onClick = { f = f.copy(query = "") }) { Icon(Icons.Default.Close, "Leeren") } },
                    shape = RoundedCornerShape(16.dp)
                )
                Spacer(Modifier.width(8.dp))
                FilledTonalIconButton(onClick = { f = f.copy(onlyFavorites = !f.onlyFavorites) }, modifier = Modifier.size(52.dp)) {
                    Icon(if (f.onlyFavorites) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "Favoriten", tint = Accent)
                }
                Spacer(Modifier.width(8.dp))
                BadgedBox(badge = { if (f.count > 0) Badge(containerColor = Accent, contentColor = Color(0xFF1A0D00)) { Text("${f.count}") } }) {
                    FilledTonalIconButton(onClick = { showFilter = true }, modifier = Modifier.size(52.dp)) { Icon(Icons.Default.FilterList, "Filter") }
                }
            }
            if (f.count > 0) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                    items(active) { (id, name) ->
                        AssistChip(onClick = { f = f.copy(mealIds = f.mealIds - id, categoryIds = f.categoryIds - id, methodIds = f.methodIds - id) },
                            label = { Text("$name  ✕", fontSize = 12.sp) })
                    }
                    if (f.onlyFavorites) item { AssistChip(onClick = { f = f.copy(onlyFavorites = false) }, label = { Text("♥ Favoriten  ✕", fontSize = 12.sp) }) }
                    if (f.maxMinutes > 0) item { AssistChip(onClick = { f = f.copy(maxMinutes = 0) }, label = { Text("⏱ bis ${f.maxMinutes} Min.  ✕", fontSize = 12.sp) }) }
                }
            }
            if (list.isEmpty()) {
                Text(
                    if (db.recipes.none { !it.deleted }) "Noch keine Rezepte. Tippe unten rechts auf +, um das erste hinzuzufügen."
                    else "Nichts gefunden. Filter lockern oder ein Rezept hinzufügen.",
                    color = Muted, modifier = Modifier.padding(top = 24.dp)
                )
            }
            if (AppState.listView) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp)) {
                    items(list, key = { it.id }) { r -> RecipeRowItem(r, db, names) }
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp)) {
                    items(list.chunked(2), key = { it.first().id }) { pair ->
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            pair.forEach { r -> RecipeTile(r, db, names, Modifier.weight(1f).fillMaxHeight()) }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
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
    if (showFilter) FilterSheet(f, list.size, onChange = { if (it.sort != f.sort) AppState.changeSort(it.sort); f = it }, onClose = { showFilter = false })
}

private fun metaLine(r: Recipe, names: Map<String, String>) =
    ((r.mealIds.take(1) + r.methodIds.take(1)).mapNotNull { names[it] } + durText(r.minutes)).filter { it.isNotBlank() }.joinToString(" · ")

/** Titel mit deutscher Silbentrennung, damit lange Wörter nicht mitten im Wort brechen. */
private val TitleStyle = androidx.compose.ui.text.TextStyle(
    hyphens = androidx.compose.ui.text.style.Hyphens.Auto,
    lineBreak = androidx.compose.ui.text.style.LineBreak.Heading,
    localeList = androidx.compose.ui.text.intl.LocaleList("de")
)

/** Flache Kachel: Foto im Format 16:9, darunter Titel und die Angaben. Nichts wird abgeschnitten, Kacheln einer Reihe sind gleich hoch. */
@Composable
fun RecipeTile(r: Recipe, db: Db, names: Map<String, String>, modifier: Modifier = Modifier) {
    Column(modifier.background(Card, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp)).clickable { Nav.screen = Screen.Detail(r.id) }) {
        RecipeImage(r, db, Modifier.fillMaxWidth().aspectRatio(16f / 9f), emojiSize = 34.sp, sample = 2)
        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            Text((if (r.favorite) "♥ " else "") + r.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, style = TitleStyle.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp))
            val meta = metaLine(r, names)
            if (meta.isNotBlank()) Text(meta, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

/** Listenzeile: kleines Foto links, rechts Titel und Angaben, nichts abgeschnitten. */
@Composable
fun RecipeRowItem(r: Recipe, db: Db, names: Map<String, String>) {
    Row(
        Modifier.fillMaxWidth().background(Card, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp)).clickable { Nav.screen = Screen.Detail(r.id) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        RecipeImage(r, db, Modifier.width(84.dp).aspectRatio(4f / 3f), emojiSize = 24.sp, sample = 4)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text((if (r.favorite) "♥ " else "") + r.title, style = TitleStyle.copy(fontWeight = FontWeight.SemiBold))
            val meta = metaLine(r, names)
            if (meta.isNotBlank()) Text(meta, color = Muted, fontSize = 13.sp)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FilterSheet(f: Filters, count: Int, onChange: (Filters) -> Unit, onClose: () -> Unit) {
    val db = AppState.db.live()
    ModalBottomSheet(onDismissRequest = onClose, containerColor = Bg) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Filter", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { onChange(Filters(query = f.query, sort = f.sort)) }) { Text("Zurücksetzen") }
            }
            @Composable
            fun group(title: String, labels: List<Label>, sel: Set<String>, set: (Set<String>) -> Unit) {
                if (labels.isEmpty()) return
                SectionHead(title)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    labels.forEach { l ->
                        FilterChip(l.id in sel, { set(if (l.id in sel) sel - l.id else sel + l.id) }, { Text("${l.emoji} ${l.name}".trim()) })
                    }
                }
            }
            group("Mahlzeit", db.meals, f.mealIds) { onChange(f.copy(mealIds = it)) }
            group("Kategorie", db.categories, f.categoryIds) { onChange(f.copy(categoryIds = it)) }
            group("Zubereitung", db.methods, f.methodIds) { onChange(f.copy(methodIds = it)) }
            SectionHead("Weiteres")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(f.onlyFavorites, { onChange(f.copy(onlyFavorites = !f.onlyFavorites)) }, { Text("♥ Nur Favoriten") })
                FilterChip(f.maxMinutes == 30, { onChange(f.copy(maxMinutes = if (f.maxMinutes == 30) 0 else 30)) }, { Text("⏱ Bis 30 Minuten") })
            }
            SectionHead("Sortieren")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SortBy.values().forEach { o -> FilterChip(f.sort == o, { onChange(f.copy(sort = o)) }, { Text(o.label) }) }
            }
            BigButton("$count Rezepte anzeigen") { onClose() }
            BigButton("Mahlzeiten und Kategorien bearbeiten", secondary = true) { onClose(); Nav.screen = Screen.Labels }
        }
    }
}

@Composable
fun ImportDialog(initial: String, onClose: () -> Unit, initialImages: List<android.net.Uri> = emptyList()) {
    var text by rememberSaveable { mutableStateOf(initial) }
    var info by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var copied by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    fun openEditor(r: Recipe) { onClose(); Nav.screen = Screen.Edit(r) }
    /** Ein neues Rezept geht direkt in den Editor zur Prüfung, mehrere oder bekannte erst in die Auswahl. */
    fun showDrafts(ai: List<Draft>) {
        if (ai.size == 1 && !AiImport.isDuplicate(AppState.db, ai[0])) openEditor(AppState.prepareDraft(ai[0])) else { onClose(); Nav.pendingDrafts = ai }
    }
    var sent by rememberSaveable { mutableStateOf(false) }
    var lastImages by rememberSaveable(stateSaver = androidx.compose.runtime.saveable.listSaver<List<android.net.Uri>, String>(
        save = { l -> l.map { it.toString() } }, restore = { l -> l.map { android.net.Uri.parse(it) } }
    )) { mutableStateOf<List<android.net.Uri>>(emptyList()) }
    fun sendImages(uris: List<android.net.Uri>) {
        busy = true; error = null; info = null
        scope.launch {
            val prepared = withContext(Dispatchers.IO) { AiShare.prepare(ctx, uris) }
            busy = false
            if (prepared.isEmpty()) { error = "Die Bilder konnten nicht gelesen werden."; return@launch }
            val p = AiImport.prompt(AppState.db)
            clipboard.setText(androidx.compose.ui.text.AnnotatedString(p))
            lastImages = prepared; sent = true
            runCatching { AiShare.send(ctx, prepared, p) }.onFailure { error = "Teilen ist nicht möglich: " + (it.message ?: it.javaClass.simpleName) }
        }
    }
    val pickImages = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia(10)
    ) { uris -> if (uris.isNotEmpty()) sendImages(uris) }
    var camUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val cam = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.TakePicture()) { ok ->
        val u = camUri
        if (ok && u != null) sendImages(listOf(u))
    }
    LaunchedEffect(Unit) { if (initialImages.isNotEmpty()) sendImages(initialImages) }
    fun pasteAnswer() {
        val t = clipboard.getText()?.text?.trim().orEmpty()
        val ai = if (t.isEmpty()) emptyList() else AiImport.parse(t)
        if (ai.isNotEmpty()) { error = null; showDrafts(ai) }
        else error = "In der Zwischenablage ist keine Rezept-Antwort. Kopiere zuerst die Antwort der KI-App (Kopieren-Symbol unter ihrer Antwort) und tippe dann nochmal hier."
    }
    fun run() {
        val t = text.trim()
        if (t.isEmpty()) { error = "Bitte Link oder Text einfügen."; return }
        val ai = AiImport.parse(t)
        if (ai.isNotEmpty()) { showDrafts(ai); return }
        if (Importer.looksLikeUrl(t)) {
            busy = true; error = null
            scope.launch {
                val res = withContext(Dispatchers.IO) { Importer.fromUrl(ctx, t) }
                busy = false
                res.onSuccess { openEditor(it) }.onFailure { error = it.message ?: "Laden fehlgeschlagen" }
            }
        } else openEditor(TextImport.parse(t))
    }
    Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false)) {
        Column(Modifier.background(Bg, RoundedCornerShape(24.dp)).padding(18.dp).verticalScroll(rememberScrollState())) {
            Text("Rezept hinzufügen", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("So geht es am schnellsten: Bilder an eine KI-App wie ChatGPT oder Claude senden, ihre Antwort kopieren und hier einfügen.",
                color = Muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
            BigButton(if (busy) "Bitte warten …" else "Bilder wählen und an KI-App senden") {
                if (!busy) pickImages.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            BigButton("Foto aufnehmen und senden", secondary = true) {
                if (!busy) {
                    val f = java.io.File(ctx.cacheDir, "photos").apply { mkdirs() }.let { java.io.File(it, "kamera_ki.jpg") }
                    val u = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
                    camUri = u; cam.launch(u)
                }
            }
            if (sent) {
                Text("Die Anweisung liegt zusätzlich in der Zwischenablage. Falls die KI-App sie nicht übernommen hat, füge sie dort in das Textfeld ein. Wenn die Antwort fertig ist: Antwort kopieren, zurück zu dieser App, \"Antwort einfügen\" tippen.",
                    color = Color(0xFF7BD88F), fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                if (lastImages.isNotEmpty()) BigButton("Bilder nochmal senden", secondary = true) {
                    runCatching { AiShare.send(ctx, lastImages, AiImport.prompt(AppState.db)) }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 10.dp))
            BigButton("📋 Antwort einfügen") { pasteAnswer() }
            error?.let { Text(it, color = Color(0xFFFF8A80), fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
            Text("Oder Link beziehungsweise Rezepttext:", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
            OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4,
                placeholder = { Text("https://… oder Text") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Send),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = { if (!busy) run() }))
            BigButton("Weiter", secondary = true) { if (!busy) run() }
            BigButton(if (copied) "Kopiert. Jetzt in ChatGPT oder Claude einfügen" else "Nur die Anweisung kopieren", secondary = true) {
                clipboard.setText(androidx.compose.ui.text.AnnotatedString(AiImport.prompt(AppState.db))); copied = true
            }
            BigButton("Leeres Rezept anlegen", secondary = true) { openEditor(Recipe(portions = 2)) }
            BigButton("Abbrechen", secondary = true) { onClose() }
        }
    }
}

@Composable
fun PreviewDialog(drafts: List<Draft>, onBack: () -> Unit, onDone: () -> Unit, onOpen: (Draft) -> Unit) {
    val db = AppState.db
    val ctx = LocalContext.current
    val dup = drafts.map { AiImport.isDuplicate(db, it) }
    Dialog(onDismissRequest = onBack, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false)) {
        CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides TextC) {
        Column(Modifier.background(Bg, RoundedCornerShape(24.dp)).padding(18.dp)) {
            Text("${drafts.size} Rezept${if (drafts.size == 1) "" else "e"} gefunden", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("Tippe bei einem Rezept auf „Prüfen“, um es anzusehen, zu ändern und zu speichern. Danach kommst du hierher zurück.", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
            LazyColumn(Modifier.heightIn(max = 380.dp)) {
                items(drafts.size) { i ->
                    val d = drafts[i]
                    RowCard(onClick = { onOpen(d) }) {
                        Column(Modifier.weight(1f)) {
                            Text(d.recipe.title, fontWeight = FontWeight.SemiBold)
                            Text(
                                listOf("${d.recipe.ingredients.count { !it.heading }} Zutaten", "${d.recipe.steps.size} Schritte") .plus(d.meals + d.categories + d.methods).joinToString(" · "),
                                color = Muted, fontSize = 12.sp
                            )
                            if (dup[i]) Text("Gibt es schon", color = Accent, fontSize = 12.sp)
                        }
                        Button(onClick = { onOpen(d) }, shape = RoundedCornerShape(12.dp)) { Text("Prüfen", fontWeight = FontWeight.Bold) }
                    }
                }
            }
            BigButton("Fertig, Rest verwerfen", secondary = true) { onBack() }
        }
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
    var viewing by remember { mutableStateOf<String?>(null) }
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
        RecipeImage(r, db, Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(22.dp)), emojiSize = 72.sp)
        Text(r.title, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp))
        FlowRowTags(
            r.mealIds.mapNotNull { m -> db.meals.firstOrNull { it.id == m }?.name }.map { it to true } +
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
            if (s.heading) { Text(s.name, color = Accent, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp, bottom = 2.dp)); return@forEach }
            Row(Modifier.padding(vertical = 7.dp)) {
                Text(listOfNotNull(s.amount?.let { fmt(it) }, s.unit.ifBlank { null }).joinToString(" "), color = Accent, fontWeight = FontWeight.Bold,
                    modifier = Modifier.widthIn(min = 84.dp).padding(end = 12.dp))
                Text(s.name, modifier = Modifier.weight(1f))
            }
        }
        if (r.steps.isNotEmpty()) SectionHead("Zubereitung")
        r.steps.forEachIndexed { n, st -> StepRow(n + 1, st, 16.sp) }
        val extra = r.photos.filter { it != r.photo && it.isNotBlank() }
        if (extra.isNotEmpty()) {
            SectionHead("Bilder")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(extra, key = { it }) { id ->
                    PhotoImage(id, Modifier.width(240.dp).aspectRatio(4f / 3f).clip(RoundedCornerShape(16.dp)).clickable { viewing = id }, sample = 2)
                }
            }
        }
        viewing?.let { id ->
            androidx.compose.ui.window.Dialog(onDismissRequest = { viewing = null }, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
                Box(Modifier.fillMaxSize().background(Color(0xE6000000)).clickable { viewing = null }, contentAlignment = Alignment.Center) {
                    PhotoImage(id, Modifier.fillMaxWidth().aspectRatio(4f / 3f), fit = true)
                }
            }
        }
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
fun StepRow(n: Int, step: Step, size: androidx.compose.ui.unit.TextUnit, bigDevice: Boolean = false) {
    Row(Modifier.padding(bottom = if (bigDevice) 32.dp else 18.dp)) {
        Box(Modifier.size(26.dp).background(AccentDim, androidx.compose.foundation.shape.CircleShape), contentAlignment = Alignment.Center) {
            Text("$n", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(12.dp))
        Column {
            if (step.hasDevice) {
                Box(Modifier.padding(bottom = 6.dp).background(AccentDim, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text(step.deviceLine(), color = Accent, fontWeight = FontWeight.Bold, fontSize = if (bigDevice) 26.sp else 15.sp)
                }
            }
            Text(step.text, fontSize = size, lineHeight = size * 1.35f)
        }
    }
}

/** Große Schrift, Display bleibt an. */
@Composable
fun CookMode(r: Recipe, onClose: () -> Unit) {
    CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides LocalBaseDensity.current) { CookModeInner(r, onClose) }
}

@Composable
fun CookModeInner(r: Recipe, onClose: () -> Unit) {
    val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    BackHandler { onClose() }
    Column(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black).verticalScroll(rememberScrollState()).padding(20.dp)) {
        TextButton(onClick = onClose) { Text("✕ Beenden", color = Accent) }
        Text(r.title, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("Das Display bleibt an.", color = Muted, modifier = Modifier.padding(bottom = 16.dp))
        r.ingredients.forEach { i ->
            if (i.heading) Text(i.name, color = Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
            else Text("• " + listOfNotNull(i.amount?.let { fmt(it) }, i.unit.ifBlank { null }, i.name).joinToString(" "), fontSize = 20.sp, modifier = Modifier.padding(bottom = 4.dp))
        }
        Spacer(Modifier.height(16.dp))
        r.steps.forEachIndexed { n, st -> StepRow(n + 1, st, 22.sp, bigDevice = true) }
    }
}

private fun ingToText(i: Ingredient) = if (i.heading) "## " + i.name else listOfNotNull(i.amount?.let { fmt(it) }, i.unit.ifBlank { null }, i.name).joinToString(" ")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditScreen(draft: Recipe) {
    val db = AppState.db.live()
    var title by remember { mutableStateOf(draft.title) }
    var cats by remember { mutableStateOf(draft.categoryIds.toSet()) }
    var mealSel by remember { mutableStateOf(draft.mealIds.toSet()) }
    var newMeal by remember { mutableStateOf("") }
    val photos = remember { mutableStateListOf<String>().apply { addAll(draft.allPhotoIds) } }
    var photo by remember { mutableStateOf(draft.photo.ifBlank { photos.firstOrNull() ?: "" }) }
    var photoBusy by remember { mutableStateOf(false) }
    var photoError by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    /** Fügt Bilder nacheinander hinzu. Das erste wird Titelbild, wenn es noch keins gibt. */
    fun takeAll(loads: List<() -> String?>) {
        photoBusy = true; photoError = false
        scope.launch {
            for (load in loads) {
                val id = withContext(Dispatchers.IO) { load() }
                if (id != null) { photos.add(id); if (photo.isBlank()) photo = id } else photoError = true
            }
            photoBusy = false
        }
    }
    fun takeFrom(load: () -> String?) = takeAll(listOf(load))
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        if (uris.isNotEmpty()) takeAll(uris.map { u -> { Photos.fromUri(ctx, u) } })
    }
    var camUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val cam = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.TakePicture()) { ok ->
        val u = camUri
        if (ok && u != null) takeFrom { Photos.fromUri(ctx, u) }
    }
    var meths by remember { mutableStateOf(draft.methodIds.toSet()) }
    var ings by remember { mutableStateOf(draft.ingredients.joinToString("\n") { ingToText(it) }) }
    val steps = remember { mutableStateListOf<Step>().apply { addAll(draft.steps.ifEmpty { listOf(Step("")) }) } }
    var minutes by remember { mutableStateOf(if (draft.minutes > 0) draft.minutes.toString() else "") }
    var temp by remember { mutableStateOf(if (draft.tempC > 0) draft.tempC.toString() else "") }
    var portions by remember { mutableStateOf(draft.portions.toString()) }
    var note by remember { mutableStateOf(draft.note) }
    var newCat by remember { mutableStateOf("") }
    var newMeth by remember { mutableStateOf("") }
    fun build() = draft.copy(
        title = title.trim(), categoryIds = cats.toList(), methodIds = meths.toList(), mealIds = mealSel.toList(), photo = photo, photos = photos.filter { it != photo },
        ingredients = SchemaOrg.mergeBroken(ings.lines()).map {
            if (it.trimStart().startsWith("##")) Ingredient(null, "", it.trimStart().trimStart('#').trim(), heading = true) else SchemaOrg.parseIngredient(it)
        }.filter { it.name.isNotBlank() },
        steps = steps.map { it.copy(text = it.text.trim(), level = it.level.trim()) }.filter { it.text.isNotEmpty() },
        minutes = minutes.toIntOrNull() ?: 0, tempC = temp.toIntOrNull() ?: 0, portions = (portions.toIntOrNull() ?: 2).coerceAtLeast(1), note = note.trim()
    )
    LaunchedEffect(title, cats, meths, mealSel, photo, photos.toList(), ings, steps.toList(), minutes, temp, portions, note) { UiState.saveWip(ctx, build()) }
    val back = { Nav.screen = if (AppState.db.recipes.any { it.id == draft.id && !it.deleted }) Screen.Detail(draft.id) else Screen.Home }
    BackHandler { back() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { back() }) { Text("‹ Abbrechen", color = Accent) }
        }
        Title(if (AppState.db.recipes.any { it.id == draft.id }) "Rezept bearbeiten" else "Neues Rezept")
        Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(18.dp))) {
            RecipeImage(draft.copy(photo = photo), db, Modifier.fillMaxSize(), emojiSize = 56.sp)
            if (photoBusy) CircularProgressIndicator(Modifier.align(Alignment.Center))
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val f = java.io.File(ctx.cacheDir, "photos").apply { mkdirs() }.let { java.io.File(it, "kamera.jpg") }
                val u = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
                camUri = u; cam.launch(u)
            }, modifier = Modifier.weight(1f)) { Text("Kamera") }
            OutlinedButton(onClick = {
                pick.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
            }, modifier = Modifier.weight(1f)) { Text("Galerie") }
        }
        OutlinedButton(onClick = {
            val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val clip = cm.primaryClip
            val uris = (0 until (clip?.itemCount ?: 0)).mapNotNull { clip?.getItemAt(it)?.uri }
            if (uris.isEmpty()) { photoError = true; android.widget.Toast.makeText(ctx, "In der Zwischenablage ist kein Bild. Kopiere zuerst ein Bild, zum Beispiel mit langem Tippen darauf.", android.widget.Toast.LENGTH_LONG).show() }
            else takeAll(uris.map { u -> { Photos.fromUri(ctx, u) } })
        }, modifier = Modifier.fillMaxWidth()) { Text("Bild aus Zwischenablage einfügen") }
        if (photos.isNotEmpty()) {
            Text("Bilder (${photos.size}). Tippe ein Bild an, um es zum Titelbild zu machen. Die anderen erscheinen im Rezept.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp, bottom = 6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(photos.toList(), key = { it }) { id ->
                    Box(Modifier.width(112.dp).aspectRatio(4f / 3f).clip(RoundedCornerShape(12.dp))
                        .then(if (id == photo) Modifier.border(3.dp, Accent, RoundedCornerShape(12.dp)) else Modifier)
                        .clickable { photo = id }) {
                        PhotoImage(id, Modifier.fillMaxSize(), sample = 4)
                        if (id == photo) Text("★ Titelbild", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A0D00),
                            modifier = Modifier.align(Alignment.BottomStart).padding(5.dp).background(Accent, RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
                        Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(28.dp).background(Color(0xB3000000), androidx.compose.foundation.shape.CircleShape)
                            .clickable { photos.remove(id); if (photo == id) photo = photos.firstOrNull() ?: "" }, contentAlignment = Alignment.Center) {
                            Text("✕", fontSize = 13.sp, color = TextC)
                        }
                    }
                }
            }
        }
        if (photoError) Text("Das Bild konnte nicht gelesen werden.", color = Color(0xFFFF8A80), fontSize = 13.sp)
        Text("Fotos werden automatisch mittig im Format 4:3 zugeschnitten und verkleinert. Du kannst mehrere Bilder hinzufügen.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))
        OutlinedTextField(title, { title = it }, label = { Text("Titel") }, modifier = Modifier.fillMaxWidth())
        SectionHead("Mahlzeit (mehrere möglich)")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            db.meals.forEach { m -> FilterChip(m.id in mealSel, { mealSel = if (m.id in mealSel) mealSel - m.id else mealSel + m.id }, { Text("${m.emoji} ${m.name}".trim()) }) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(newMeal, { newMeal = it }, singleLine = true, label = { Text("Neue Mahlzeit") }, modifier = Modifier.weight(1f))
            TextButton(onClick = {
                val n = newMeal.trim()
                if (n.isNotEmpty()) { val l = Label("t_" + java.util.UUID.randomUUID(), n); AppState.saveLabel(LabelKind.MEAL, l); mealSel = mealSel + l.id; newMeal = "" }
            }) { Text("Hinzufügen") }
        }
        SectionHead("Kategorien")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            db.categories.forEach { c -> FilterChip(c.id in cats, { cats = if (c.id in cats) cats - c.id else cats + c.id }, { Text("${c.emoji} ${c.name}".trim()) }) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(newCat, { newCat = it }, singleLine = true, label = { Text("Neue Kategorie") }, modifier = Modifier.weight(1f))
            TextButton(onClick = {
                val n = newCat.trim()
                if (n.isNotEmpty()) { val l = Label("c_" + java.util.UUID.randomUUID(), n); AppState.saveLabel(LabelKind.CATEGORY, l); cats = cats + l.id; newCat = "" }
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
                if (n.isNotEmpty()) { val l = Label("m_" + java.util.UUID.randomUUID(), n); AppState.saveLabel(LabelKind.METHOD, l); meths = meths + l.id; newMeth = "" }
            }) { Text("Hinzufügen") }
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val kb = KeyboardOptions(keyboardType = KeyboardType.Number)
            OutlinedTextField(minutes, { minutes = it.filter(Char::isDigit) }, label = { Text("Minuten") }, singleLine = true, keyboardOptions = kb, modifier = Modifier.weight(1f))
            OutlinedTextField(temp, { temp = it.filter(Char::isDigit) }, label = { Text("°C") }, singleLine = true, keyboardOptions = kb, modifier = Modifier.weight(1f))
            OutlinedTextField(portions, { portions = it.filter(Char::isDigit) }, label = { Text("Portionen") }, singleLine = true, keyboardOptions = kb, modifier = Modifier.weight(1f))
        }
        OutlinedTextField(ings, { ings = it }, label = { Text("Zutaten (eine pro Zeile, z. B. 2 EL Öl)") }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 120.dp))
        TextButton(onClick = { ings = (if (ings.isEmpty() || ings.endsWith("\n")) ings else ings + "\n") + "## " }) { Text("+ Zwischenüberschrift (z. B. Für den Teig)", color = Accent) }
        SectionHead("Schritte")
        steps.forEachIndexed { i, st ->
            StepEditCard(
                i, st, onChange = { steps[i] = it }, onDelete = { steps.removeAt(i) },
                onUp = { if (i > 0) { val x = steps.removeAt(i); steps.add(i - 1, x) } },
                onDown = { if (i < steps.lastIndex) { val x = steps.removeAt(i); steps.add(i + 1, x) } }
            )
        }
        TextButton(onClick = { steps.add(Step("")) }) { Text("+ Schritt hinzufügen", color = Accent) }
        OutlinedTextField(note, { note = it }, label = { Text("Notiz") }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        BigButton("Speichern") {
            if (title.isBlank()) return@BigButton
            val r = build()
            AppState.saveRecipe(r)
            android.widget.Toast.makeText(ctx, "Rezept gespeichert", android.widget.Toast.LENGTH_SHORT).show()
            Nav.screen = Screen.Detail(r.id)
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen() {
    val c = LocalContext.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    var on by remember { mutableStateOf(Sync.enabled(c)) }
    var url by remember { mutableStateOf(Sync.url(c)) }
    var ioUser by remember { mutableStateOf(IoBrokerLogin.username) }
    var ioPassword by remember { mutableStateOf("") }
    var loginError by remember { mutableStateOf("") }
    val working = on && !Sync.connected && Sync.error == null
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        TextButton(onClick = { Nav.screen = Screen.Home }) { Text("‹ Zurück", color = Accent) }
        Title("Einstellungen")
        SectionHead("Abgleich mit ioBroker")
        RowCard {
            Text("Sync einschalten")
            Switch(on, { on = it; Store.putBool(c, "sync_on", it); AppState.restartSync() })
        }
        OutlinedTextField(url, { url = it }, singleLine = true, label = { Text("Adresse, z. B. 192.168.0.10") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(ioUser, { ioUser = it }, singleLine = true, label = { Text("ioBroker-Benutzer (leer = ohne Anmeldung)") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            ioPassword, { ioPassword = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text(if (IoBrokerLogin.username.isBlank()) "ioBroker-Passwort" else "ioBroker-Passwort (leer = unverändert)") },
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password)
        )
        if (loginError.isNotEmpty()) Text(loginError, color = Color(0xFFFF8A80), fontSize = 13.sp)
        BigButton(if (working) "Verbinde …" else "Speichern und verbinden", secondary = true) {
            if (working) return@BigButton
            focus.clearFocus(); keyboard?.hide()
            url = Sync.normalize(url); Store.putString(c, "iobroker_url", url)
            // Leeres Passwort bei unverändertem Benutzer heißt: gespeicherte Anmeldung behalten.
            val keep = ioPassword.isEmpty() && ioUser.trim() == IoBrokerLogin.username
            loginError = when {
                keep -> ""
                ioUser.isNotBlank() && ioPassword.isEmpty() -> "Bitte auch das ioBroker-Passwort eingeben."
                ioUser.isBlank() && ioPassword.isNotEmpty() -> "Bitte auch den ioBroker-Benutzer eingeben."
                !IoBrokerLogin.save(ioUser, ioPassword) -> "Die Zugangsdaten konnten nicht sicher gespeichert werden."
                else -> { ioPassword = ""; "" }
            }
            IoBrokerLogin.retryNow()
            on = true; Store.putBool(c, "sync_on", true)
            AppState.restartSync()
        }
        Spacer(Modifier.height(10.dp))
        when {
            !on -> Text("Sync ist aus. Die Rezepte bleiben nur auf diesem Handy.", color = Muted)
            Sync.error != null -> Row(
                Modifier.fillMaxWidth().background(Color(0xFF3A1A18), RoundedCornerShape(14.dp)).padding(14.dp), verticalAlignment = Alignment.Top
            ) {
                Icon(Icons.Default.Error, null, tint = Color(0xFFFF8A80))
                Spacer(Modifier.width(10.dp))
                Text(Sync.error ?: "", color = Color(0xFFFF8A80))
            }
            Sync.connected -> Row(
                Modifier.fillMaxWidth().background(Color(0xFF163322), RoundedCornerShape(14.dp)).padding(14.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.CheckCircle, null, tint = Color(0xFF7BD88F))
                Spacer(Modifier.width(10.dp))
                Column {
                    Text("Verbunden", color = Color(0xFF7BD88F), fontWeight = FontWeight.Bold)
                    Text("Adresse gespeichert, Rezepte werden abgeglichen.", color = Muted, fontSize = 12.sp)
                }
            }
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(Sync.status, color = Muted)
            }
        }
        Text("Der Abgleich läuft im Heimnetz. Alle Rezepte liegen zusätzlich auf jedem Handy und sind auch ohne Netz da.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
        SectionHead("Schriftgröße")
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextScales.forEach { (label, v) ->
                FilterChip(AppState.textScale == v, { AppState.changeTextScale(v) }, { Text(label) })
            }
        }
        RowCard(Modifier.padding(top = 10.dp)) {
            Column {
                Text("Vorschau", fontWeight = FontWeight.SemiBold)
                Text("200 g Mehl, 2 EL Öl, 1 Prise Salz", color = Muted)
            }
        }
        Text("Gilt für die ganze App außer dem Kochmodus und nur auf diesem Handy. Die Schriftgröße des Handys wird zusätzlich berücksichtigt.", color = Muted, fontSize = 13.sp)
        SectionHead("Verwalten")
        RowCard(onClick = { Nav.screen = Screen.Labels }) { Text("Mahlzeiten, Kategorien, Zubereitung"); Text("›") }
        SectionHead("Über die App")
        UpdateCard()
        Text("Gebaut am ${BuildConfig.BUILD_TIME}", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
fun LabelsScreen() {
    val db = AppState.db.live()
    val ctxL = LocalContext.current
    var editing by remember { mutableStateOf<Pair<LabelKind, Label>?>(null) }
    fun groupItems(scope: androidx.compose.foundation.lazy.LazyListScope, title: String, kind: LabelKind, list: List<Label>, prefix: String) {
        scope.item { SectionHead(title) }
        scope.items(list) { l -> RowCard(onClick = { editing = kind to l }) { Text("${l.emoji} ${l.name}".trim()); Text("Bearbeiten", color = Muted, fontSize = 12.sp) } }
        scope.item { TextButton(onClick = { editing = kind to Label(prefix + java.util.UUID.randomUUID(), "") }) { Text("+ Neu hinzufügen", color = Accent) } }
    }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp)) {
        item {
            TextButton(onClick = { Nav.screen = Screen.Settings }) { Text("‹ Zurück", color = Accent) }
            Title("Mahlzeiten, Kategorien, Zubereitung")
        }
        groupItems(this, "Mahlzeit", LabelKind.MEAL, db.meals, "t_")
        groupItems(this, "Kategorien", LabelKind.CATEGORY, db.categories, "c_")
        groupItems(this, "Zubereitung", LabelKind.METHOD, db.methods, "m_")
    }
    editing?.let { (kind, l) ->
        var name by remember(l.id) { mutableStateOf(l.name) }
        var emoji by remember(l.id) { mutableStateOf(l.emoji) }
        val isNew = db.meals.none { it.id == l.id } && db.categories.none { it.id == l.id } && db.methods.none { it.id == l.id }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (isNew) "Neu hinzufügen" else "Bearbeiten") },
            text = { Column {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") })
                OutlinedTextField(emoji, { emoji = it.take(4) }, singleLine = true, label = { Text("Symbol (Emoji)") }, modifier = Modifier.padding(top = 8.dp))
            } },
            confirmButton = { TextButton(onClick = { if (name.isNotBlank()) { AppState.saveLabel(kind, l.copy(name = name.trim(), emoji = emoji.trim())); android.widget.Toast.makeText(ctxL, "Gespeichert", android.widget.Toast.LENGTH_SHORT).show() }; editing = null }) { Text("Speichern") } },
            dismissButton = { Row {
                if (!isNew) TextButton(onClick = { AppState.deleteLabel(kind, l); editing = null }) { Text("Löschen") }
                TextButton(onClick = { editing = null }) { Text("Abbrechen") }
            } }
        )
    }
}

@Composable
fun StepEditCard(index: Int, st: Step, onChange: (Step) -> Unit, onDelete: () -> Unit, onUp: () -> Unit, onDown: () -> Unit) {
    var device by remember { mutableStateOf(st.hasDevice) }
    val kb = KeyboardOptions(keyboardType = KeyboardType.Number)
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp).background(Card, RoundedCornerShape(16.dp)).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Schritt ${index + 1}", color = Accent, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = onUp) { Icon(Icons.Default.KeyboardArrowUp, "Nach oben") }
            IconButton(onClick = onDown) { Icon(Icons.Default.KeyboardArrowDown, "Nach unten") }
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "Schritt löschen") }
        }
        OutlinedTextField(st.text, { onChange(st.copy(text = it)) }, modifier = Modifier.fillMaxWidth(), minLines = 2, placeholder = { Text("Was ist zu tun?") })
        TextButton(onClick = { device = !device }) { Text(if (device) "Geräteangaben ausblenden" else "+ Zeit, Temperatur, Stufe, Linkslauf", color = Accent) }
        if (device) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField((st.seconds / 60).takeIf { it > 0 }?.toString() ?: "", { onChange(st.copy(seconds = (it.filter(Char::isDigit).toIntOrNull() ?: 0) * 60 + st.seconds % 60)) },
                    label = { Text("Min.") }, singleLine = true, keyboardOptions = kb, modifier = Modifier.weight(1f))
                OutlinedTextField((st.seconds % 60).takeIf { it > 0 }?.toString() ?: "", { onChange(st.copy(seconds = st.seconds / 60 * 60 + (it.filter(Char::isDigit).toIntOrNull() ?: 0).coerceAtMost(59))) },
                    label = { Text("Sek.") }, singleLine = true, keyboardOptions = kb, modifier = Modifier.weight(1f))
                OutlinedTextField(st.tempC.takeIf { it > 0 }?.toString() ?: "", { onChange(st.copy(tempC = it.filter(Char::isDigit).toIntOrNull() ?: 0)) },
                    label = { Text("°C") }, singleLine = true, keyboardOptions = kb, modifier = Modifier.weight(1f))
            }
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(st.level, { onChange(st.copy(level = it.take(20))) }, label = { Text("Stufe") }, singleLine = true, modifier = Modifier.weight(1f))
                Checkbox(st.reverse, { onChange(st.copy(reverse = it)) })
                Text("Linkslauf")
            }
        }
    }
}
