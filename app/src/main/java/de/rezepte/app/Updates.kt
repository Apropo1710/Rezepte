package de.rezepte.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Updates kommen aus dem öffentlichen GitHub-Release "latest" von Apropo1710/Rezepte (Datei Rezepte.apk,
 * Versionsnummer im Release-Text nach "Rezepte-Version:"). Das Repository ist öffentlich, es ist keine Anmeldung nötig.
 * Android prüft bei der Installation, dass die neue APK mit demselben Schlüssel signiert ist.
 */
internal object GithubUpdates {
    data class Release(val version: String, val assetId: Long)

    private const val REPO = "Apropo1710/Rezepte"

    suspend fun latestRelease(): Release = withContext(Dispatchers.IO) {
        val json = get("https://api.github.com/repos/$REPO/releases/tags/latest")
        val version = Regex("Rezepte-Version:\\s*([0-9]+(?:\\.[0-9]+)*)")
            .find(json.optString("body"))?.groupValues?.get(1) ?: error("Release-Version konnte nicht gelesen werden.")
        val assets = json.optJSONArray("assets") ?: error("Keine Release-Dateien gefunden.")
        var assetId = -1L
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            if (asset.optString("name") == "Rezepte.apk") { assetId = asset.getLong("id"); break }
        }
        if (assetId < 0) error("Rezepte.apk fehlt im Release.")
        Release(version, assetId)
    }

    suspend fun download(context: Context, assetId: Long): File = withContext(Dispatchers.IO) {
        val c = URL("https://api.github.com/repos/$REPO/releases/assets/$assetId").openConnection() as HttpURLConnection
        c.connectTimeout = 20000
        c.readTimeout = 60000
        c.instanceFollowRedirects = true
        c.setRequestProperty("Accept", "application/octet-stream")
        try {
            if (c.responseCode !in 200..299) error("APK-Download fehlgeschlagen (HTTP ${c.responseCode}).")
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val file = File(dir, "Rezepte.apk")
            c.inputStream.use { input -> file.outputStream().use { output -> input.copyTo(output) } }
            if (file.length() < 1_000_000L) { file.delete(); error("APK-Download ist unvollständig.") }
            file
        } finally { c.disconnect() }
    }

    private fun get(url: String): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 20000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        try {
            val status = c.responseCode
            val stream = if (status in 200..299) c.inputStream else c.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
            if (status !in 200..299) error("GitHub-API HTTP $status: " + runCatching { JSONObject(body).optString("message") }.getOrDefault(""))
            return JSONObject(body)
        } finally { c.disconnect() }
    }

    /** Positiv, wenn [latest] neuer ist als [current]. Vergleicht Zahl für Zahl. */
    fun compare(latest: String, current: String): Int {
        val a = latest.split(".").map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val b = current.split(".").map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val d = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }
}

/** Ergebnis der letzten Prüfung, auch für den Hinweis auf dem Startbildschirm. */
object UpdateState {
    var newer by mutableStateOf<String?>(null)
        private set
    var latest by mutableStateOf<String?>(null)
        private set
    internal var assetId by mutableStateOf<Long?>(null)
        private set
    var message by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set

    /** Die Testversion (Debug) aktualisiert sich nicht selbst, sie hat eine andere App-Kennung. */
    val supported get() = !BuildConfig.DEBUG

    suspend fun check() {
        if (!supported || busy) return
        busy = true
        message = "Suche nach Updates …"
        try {
            val r = GithubUpdates.latestRelease()
            latest = r.version; assetId = r.assetId
            val cmp = GithubUpdates.compare(r.version, BuildConfig.VERSION_NAME)
            newer = if (cmp > 0) r.version else null
            message = if (cmp > 0) "Neue Version ${r.version} verfügbar." else "Du verwendest bereits die aktuelle Version."
        } catch (e: Exception) {
            message = "Update-Prüfung fehlgeschlagen: " + (e.message ?: e.javaClass.simpleName)
        } finally { busy = false }
    }

    suspend fun install(context: Context) {
        val id = assetId ?: return
        busy = true
        try {
            message = "APK wird heruntergeladen …"
            val file = GithubUpdates.download(context, id)
            val archive = context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
                ?: error("Die heruntergeladene Datei ist keine gültige Android-APK.")
            if (archive.packageName != context.packageName) error("Die APK gehört zu einer anderen App: " + archive.packageName)
            val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                clipData = ClipData.newUri(context.contentResolver, "Rezepte APK", uri)
            }
            message = "Der Android-Installationsdialog öffnet sich. Bitte dort die Installation bestätigen."
            context.startActivity(intent)
        } catch (e: Exception) {
            message = "Update fehlgeschlagen: " + (e.message ?: e.javaClass.simpleName)
        } finally { busy = false }
    }
}

@Composable
fun UpdateCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { if (UpdateState.latest == null) UpdateState.check() }
    Column(Modifier.fillMaxWidth().background(Card, RoundedCornerShape(14.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Installiert: ${BuildConfig.VERSION_NAME}", fontWeight = FontWeight.SemiBold)
        if (!UpdateState.supported) {
            Text("Das ist die Testversion. Neue Testversionen lädst du von der Release-Seite auf GitHub.", color = Muted, fontSize = 13.sp)
            return@Column
        }
        val ok = UpdateState.newer != null || UpdateState.message.startsWith("Du verwendest")
        Text(UpdateState.message, color = if (ok) Color(0xFF7BD88F) else Muted, fontSize = 13.sp)
        UpdateState.latest?.let { Text("Verfügbar: $it", color = Muted, fontSize = 13.sp) }
        OutlinedButton(onClick = { scope.launch { UpdateState.check() } }, enabled = !UpdateState.busy, modifier = Modifier.fillMaxWidth()) { Text("Nach Updates suchen") }
        if (UpdateState.newer != null) {
            Button(onClick = { scope.launch { UpdateState.install(context) } }, enabled = !UpdateState.busy, modifier = Modifier.fillMaxWidth()) { Text("Update laden und installieren") }
        }
        if (UpdateState.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}
