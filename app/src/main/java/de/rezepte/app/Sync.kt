package de.rezepte.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/**
 * Abgleich zwischen Handys über ioBroker (WebSocket-Adapter ws.0, wie bei Wendepunkt).
 * Die ganze Datenbank liegt als JSON im Datenpunkt 0_userdata.0.Rezepte.db.
 * Zusammengeführt wird pro Rezept (siehe Merge): Änderungen auf zwei Handys überschreiben sich nicht gegenseitig.
 */
object Sync {
    const val ROOT = "0_userdata.0.Rezepte"
    const val DB_ID = "$ROOT.db"
    /** Heimnetz-Adresse des ioBroker, wie in Wendepunkt. Eine in den Einstellungen gespeicherte Adresse hat Vorrang. */
    const val DEFAULT_URL = "ws://192.168.178.54:8084"
    private const val PHOTO_PREFIX = "$ROOT.photo_"
    private const val PHOTO_PATTERN = "$ROOT.photo_*"

    var status by mutableStateOf("Aus")
        private set
    var connected by mutableStateOf(false)
        private set
    /** Verständliche Fehlermeldung, null solange kein Fehler vorliegt. */
    var error by mutableStateOf<String?>(null)
        private set

    private fun friendly(raw: String): String = when {
        IoBrokerLogin.problem != null -> "${IoBrokerLogin.problem} Trage oben Benutzer und Passwort ein und verbinde neu."
        raw.contains("timeout", true) || raw.contains("timed out", true) ->
            "Keine Antwort vom ioBroker. Bist du im Heimnetz (WLAN) und stimmt die Adresse?"
        raw.contains("refused", true) || raw.contains("failed to connect", true) || raw.contains("unreachable", true) ->
            "Der ioBroker ist unter dieser Adresse nicht erreichbar. Prüfe Adresse, Port und ob der ws-Adapter läuft."
        raw.contains("unable to resolve", true) || raw.contains("unknown host", true) ->
            "Die Adresse ist unbekannt. Prüfe die Schreibweise."
        else -> "Verbindung fehlgeschlagen ($raw)."
    }

    private val main = Handler(Looper.getMainLooper())
    private var socket: IoBrokerSocket? = null
    private var local: () -> Db = { Defaults.db() }
    private var apply: (Db) -> Unit = {}
    private var appCtx: Context? = null

    /**
     * Erst wenn der Stand des ioBroker einmal gelesen und eingemischt wurde (oder der Datenpunkt nachweislich leer ist),
     * darf geschrieben werden. So überschreibt eine leere Neuinstallation nie vorhandene Rezepte,
     * auch nicht, wenn das Lesen fehlschlägt oder die Daten nicht lesbar sind.
     */
    private var synced = false

    private sealed class Read {
        object Empty : Read()
        data class Ok(val db: Db) : Read()
        object Unreadable : Read()
        data class Failed(val why: String) : Read()
    }
    private val inFlight = mutableSetOf<String>()

    fun enabled(c: Context) = Store.getBool(c, "sync_on", true)
    fun url(c: Context) = Store.getString(c, "iobroker_url", DEFAULT_URL)

    /** Macht aus `192.168.0.10`, `host:8084` oder `ws://host:8084` eine ws-URL. */
    fun normalize(input: String): String {
        var v = input.trim()
        if (v.isEmpty()) return ""
        if (v.startsWith("http://")) v = "ws://" + v.removePrefix("http://")
        if (v.startsWith("https://")) v = "wss://" + v.removePrefix("https://")
        if (!v.startsWith("ws://") && !v.startsWith("wss://")) v = "ws://$v"
        val hostPart = v.substringAfter("://").substringBefore("/")
        if (!hostPart.contains(":")) v = v.replaceFirst(hostPart, "$hostPart:8084")
        return v.trimEnd('/')
    }

    fun start(c: Context, current: () -> Db, onMerged: (Db) -> Unit) {
        stop()
        error = null
        synced = false
        local = current; apply = onMerged; appCtx = c.applicationContext; inFlight.clear()
        if (!enabled(c)) { status = "Aus"; return }
        val url = url(c)
        if (!url.startsWith("ws://") && !url.startsWith("wss://")) { status = "Keine ioBroker-Adresse hinterlegt"; return }
        status = "Verbinde mit $url …"
        val s = IoBrokerSocket(url)
        socket = s
        s.on("connect") { main.post { onConnected() } }
        s.on("disconnect") { main.post { connected = false; synced = false; status = "Verbindung getrennt, versuche erneut …" } }
        s.on("connect_error") { a -> main.post { connected = false; error = friendly(a.firstOrNull()?.toString() ?: "unbekannt"); status = "Keine Verbindung" } }
        s.on("stateChange") { a ->
            val id = a.getOrNull(0) as? String ?: return@on
            val st = a.getOrNull(1) as? JSONObject ?: return@on
            if (id.startsWith(PHOTO_PREFIX)) {
                val b64 = st.optString("val")
                main.post { receivePhoto(id.removePrefix(PHOTO_PREFIX), b64) }
                return@on
            }
            if (id != DB_ID) return@on
            val remote = parse(st.opt("val")) ?: return@on
            main.post { mergeIn(remote) }
        }
        s.connect()
        main.postDelayed({
            if (socket === s && !connected && error == null) error = friendly("timeout")
        }, 10_000)
    }

    fun stop() { socket?.disconnect(); socket = null; connected = false }

    private fun parse(raw: Any?): Db? {
        val o = when (raw) {
            is JSONObject -> raw
            is String -> runCatching { JSONObject(raw) }.getOrNull()
            else -> null
        } ?: return null
        return runCatching { DbJson.fromJson(o) }.getOrNull()
    }

    /** Fremden Stand einmischen. Nur wenn sich lokal etwas ändert, wird übernommen; nur wenn der Server etwas Neues braucht, wird geschrieben. */
    private fun mergeIn(remote: Db) {
        synced = true
        val mine = local()
        val merged = Merge.prune(Merge.db(mine, remote), System.currentTimeMillis())
        if (merged != Merge.db(mine, mine)) apply(merged)
        if (merged != Merge.db(remote, remote)) push(merged)
        syncPhotos(local())
    }

    private fun onConnected() {
        error = null
        status = "Verbunden, gleiche ab …"
        ensure { r ->
            when (r) {
                is Read.Empty -> { synced = true; connected = true; push(local()); status = "Verbunden und synchron" }
                is Read.Ok -> { connected = true; mergeIn(r.db); status = "Verbunden und synchron" }
                is Read.Unreadable -> {
                    connected = false
                    error = "Die Daten im ioBroker sind nicht lesbar. Zum Schutz wird nichts überschrieben, der Abgleich pausiert."
                    return@ensure
                }
                is Read.Failed -> {
                    connected = false
                    error = "Lesen aus dem ioBroker fehlgeschlagen (${r.why}). Zum Schutz wird nichts überschrieben."
                    return@ensure
                }
            }
            socket?.emit("subscribe", DB_ID)
            socket?.emit("subscribe", PHOTO_PATTERN)
            syncPhotos(local())
        }
    }

    private fun errText(e: Any?): String? = if (e == null || e == JSONObject.NULL) null else e.toString()

    /** Liest den Datenpunkt; legt ihn an, falls es ihn noch nicht gibt. Unterscheidet leer, lesbar, unlesbar und Fehler. */
    private fun ensure(done: (Read) -> Unit) {
        val s = socket ?: return
        s.emit("getObject", DB_ID, IoBrokerAck { a ->
            val objErr = errText(a.firstOrNull())
            val obj = a.getOrNull(1) as? JSONObject
            if (obj != null) {
                s.emit("getState", DB_ID, IoBrokerAck { b ->
                    val err = errText(b.firstOrNull())
                    val st = b.getOrNull(1) as? JSONObject
                    val raw = st?.opt("val")
                    val result = when {
                        err != null -> Read.Failed(err)
                        raw == null || raw == JSONObject.NULL || (raw is String && raw.isBlank()) -> Read.Empty
                        else -> parse(raw)?.let { Read.Ok(it) } ?: Read.Unreadable
                    }
                    main.post { done(result) }
                })
            } else if (objErr != null && !objErr.contains("not exists", true) && !objErr.contains("not found", true)) {
                main.post { done(Read.Failed(objErr)) }
            } else {
                val def = JSONObject().put("type", "state")
                    .put("common", JSONObject().put("name", "Rezepte: Datenbank").put("type", "string").put("role", "json").put("read", true).put("write", true))
                    .put("native", JSONObject())
                s.emit("setObject", DB_ID, def, IoBrokerAck { b ->
                    val err = errText(b.firstOrNull())
                    main.post { done(if (err != null) Read.Failed("Datenpunkt konnte nicht angelegt werden: $err") else Read.Empty) }
                })
            }
        })
    }

    /** Fotos einzeln abgleichen: fehlende holen, neue hochladen. Jedes Foto ist ein eigener Datenpunkt. */
    fun syncPhotos(db: Db) {
        val c = appCtx ?: return
        val s = socket ?: return
        if (!s.connected()) return
        val pushed = Store.getStringSet(c, "photos_pushed")
        for (id in db.recipes.filter { !it.deleted }.flatMap { it.allPhotoIds }.toSet()) {
            if (id in inFlight) continue
            val stateId = PHOTO_PREFIX + id
            if (Photos.has(c, id)) {
                if (id in pushed) continue
                val b64 = Photos.toBase64(c, id) ?: continue
                inFlight += id
                val def = JSONObject().put("type", "state")
                    .put("common", JSONObject().put("name", "Rezepte: Foto").put("type", "string").put("role", "state").put("read", true).put("write", true))
                    .put("native", JSONObject())
                s.emit("setObject", stateId, def, IoBrokerAck {
                    s.emit("setState", stateId, JSONObject().put("val", b64).put("ack", true), IoBrokerAck { a ->
                        val err = a.firstOrNull()
                        main.post {
                            inFlight -= id
                            if (err == null || err == JSONObject.NULL) Store.addToStringSet(c, "photos_pushed", id)
                        }
                    })
                })
            } else {
                inFlight += id
                s.emit("getState", stateId, IoBrokerAck { b ->
                    val v = (b.getOrNull(1) as? JSONObject)?.optString("val").orEmpty()
                    main.post {
                        inFlight -= id
                        if (v.isNotBlank() && Photos.saveBase64(c, id, v)) Store.addToStringSet(c, "photos_pushed", id)
                    }
                })
            }
        }
    }

    private fun receivePhoto(id: String, b64: String) {
        val c = appCtx ?: return
        if (b64.isBlank() || Photos.has(c, id)) return
        if (local().recipes.none { !it.deleted && id in it.allPhotoIds }) return
        if (Photos.saveBase64(c, id, b64)) Store.addToStringSet(c, "photos_pushed", id)
    }

    /** Nach jeder lokalen Änderung aufrufen. */
    fun push(db: Db) {
        if (!synced) return
        val s = socket ?: return
        if (!s.connected()) return
        s.emit("setState", DB_ID, JSONObject().put("val", DbJson.toJson(db).toString()).put("ack", true), IoBrokerAck { a ->
            val err = a.firstOrNull()
            if (err != null && err != JSONObject.NULL) main.post { status = "Schreiben fehlgeschlagen: $err" }
        })
    }
}
