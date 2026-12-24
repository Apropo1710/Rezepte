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
    const val DB_ID = "0_userdata.0.Rezepte.db"
    const val DEFAULT_URL = ""

    var status by mutableStateOf("Aus")
        private set
    var connected by mutableStateOf(false)
        private set

    private val main = Handler(Looper.getMainLooper())
    private var socket: IoBrokerSocket? = null
    private var local: () -> Db = { Defaults.db() }
    private var apply: (Db) -> Unit = {}

    fun enabled(c: Context) = Store.getBool(c, "sync_on", false)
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
        local = current; apply = onMerged
        if (!enabled(c)) { status = "Aus"; return }
        val url = url(c)
        if (!url.startsWith("ws://") && !url.startsWith("wss://")) { status = "Keine ioBroker-Adresse hinterlegt"; return }
        status = "Verbinde mit $url …"
        val s = IoBrokerSocket(url)
        socket = s
        s.on("connect") { main.post { onConnected() } }
        s.on("disconnect") { main.post { connected = false; status = "Verbindung getrennt, versuche erneut …" } }
        s.on("connect_error") { a -> main.post { connected = false; status = "Keine Verbindung: " + (a.firstOrNull()?.toString() ?: "unbekannt") } }
        s.on("stateChange") { a ->
            val id = a.getOrNull(0) as? String ?: return@on
            if (id != DB_ID) return@on
            val st = a.getOrNull(1) as? JSONObject ?: return@on
            val remote = parse(st.opt("val")) ?: return@on
            main.post { mergeIn(remote) }
        }
        s.connect()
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
        val mine = local()
        val merged = Merge.prune(Merge.db(mine, remote), System.currentTimeMillis())
        if (merged != Merge.db(mine, mine)) apply(merged)
        if (merged != Merge.db(remote, remote)) push(merged)
    }

    private fun onConnected() {
        connected = true
        status = "Verbunden, gleiche ab …"
        ensure { remote ->
            if (remote == null) push(local()) else mergeIn(remote)
            socket?.emit("subscribe", DB_ID)
            status = "Verbunden und synchron"
        }
    }

    /** Liest den Datenpunkt; legt ihn an, falls es ihn noch nicht gibt. */
    private fun ensure(done: (Db?) -> Unit) {
        val s = socket ?: return
        s.emit("getObject", DB_ID, IoBrokerAck { a ->
            val obj = a.getOrNull(1) as? JSONObject
            if (obj != null) {
                s.emit("getState", DB_ID, IoBrokerAck { b ->
                    val st = b.getOrNull(1) as? JSONObject
                    main.post { done(parse(st?.opt("val"))) }
                })
            } else {
                val def = JSONObject().put("type", "state")
                    .put("common", JSONObject().put("name", "Rezepte: Datenbank").put("type", "string").put("role", "json").put("read", true).put("write", true))
                    .put("native", JSONObject())
                s.emit("setObject", DB_ID, def, IoBrokerAck { b ->
                    val err = b.firstOrNull()
                    main.post {
                        if (err != null && err != JSONObject.NULL) status = "Datenpunkt $DB_ID konnte nicht angelegt werden: $err"
                        done(null)
                    }
                })
            }
        })
    }

    /** Nach jeder lokalen Änderung aufrufen. */
    fun push(db: Db) {
        val s = socket ?: return
        if (!s.connected()) return
        s.emit("setState", DB_ID, JSONObject().put("val", DbJson.toJson(db).toString()).put("ack", true), IoBrokerAck { a ->
            val err = a.firstOrNull()
            if (err != null && err != JSONObject.NULL) main.post { status = "Schreiben fehlgeschlagen: $err" }
        })
    }
}
