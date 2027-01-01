package de.rezepte.app

import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

internal class IoBrokerAck(val callback: (Array<Any?>) -> Unit)

internal class IoBrokerSocket(
    private val address: String,
    private val query: String = "",
    /** Längste Wartezeit zwischen Wiederverbindungsversuchen (Hintergrunddienst: länger, spart Akku). */
    private val maxReconnectDelayMs: Long = 10_000L,
    /** Abstand der Lebenszeichen (Hintergrunddienst: 60 s statt 5 s, spart Akku). */
    private val pingIntervalMs: Long = 5_000L
) {
    /** Ohne Antwort so lange gilt die Verbindung als verloren; immer länger als zwei Lebenszeichen. */
    private val pongTimeoutMs = maxOf(60_000L, pingIntervalMs * 2 + 10_000L)
    private val main = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(0, TimeUnit.SECONDS)
        .build()
    private val ids = AtomicInteger(0)
    private val callbacks = ConcurrentHashMap<Int, (Array<Any?>) -> Unit>()
    private val callbackTimeouts = ConcurrentHashMap<Int, Runnable>()
    private val callbackTimeoutMs = 12_000L
    private val handlers = ConcurrentHashMap<String, MutableList<(Array<Any?>) -> Unit>>()
    @Volatile private var webSocket: WebSocket? = null
    /** Nummer des laufenden Verbindungsversuchs. Verspätete Meldungen älterer Verbindungen werden daran erkannt. */
    private val attempts = AtomicInteger(0)
    @Volatile private var isConnected = false
    @Volatile private var stopped = false
    @Volatile private var readyReceived = false
    @Volatile private var lastPong = System.currentTimeMillis()
    private var reconnectDelay = 1000L
    /** Meldung, wenn ioBroker die Anmeldung dieser Verbindung abgelehnt hat. */
    @Volatile private var loginRefused: String? = null
    private val loginRetry = Runnable { openAfterLoginWait() }
    private val pingTask = object : Runnable {
        override fun run() {
            if (stopped) return
            val ws = webSocket
            if (ws != null && isConnected) {
                if (System.currentTimeMillis() - lastPong > pongTimeoutMs) {
                    ws.close(1001, "Pong timeout")
                    onLost(attempts.get(), "Zeitüberschreitung bei der WebSocket-Verbindung")
                    return
                }
                ws.send(JSONArray().put(1).toString())
            }
            main.postDelayed(this, pingIntervalMs)
        }
    }

    fun on(event: String, handler: (Array<Any?>) -> Unit) {
        handlers.compute(event) { _, old ->
            (old ?: mutableListOf()).also { it.add(handler) }
        }
    }

    fun off() {
        handlers.clear()
    }

    fun connect() {
        stopped = false
        openSocket()
    }

    /** Nach einer abgelehnten Anmeldung erst wieder verbinden, wenn die Wartezeit um ist oder neue Zugangsdaten da sind. */
    private fun waitForLogin() {
        main.removeCallbacks(loginRetry)
        if (stopped) return
        IoBrokerLogin.addWaiting(loginRetry)
        main.postDelayed(loginRetry, IoBrokerLogin.waitMs().coerceAtLeast(1_000L))
    }

    private fun openAfterLoginWait() {
        main.removeCallbacks(loginRetry)
        IoBrokerLogin.removeWaiting(loginRetry)
        if (!stopped && !isConnected) openSocket()
    }

    private fun openSocket() {
        if (stopped) return
        readyReceived = false
        loginRefused = null
        if (IoBrokerLogin.waitMs() > 0L) {
            val message = IoBrokerLogin.problem ?: "ioBroker verlangt eine Anmeldung mit Benutzer und Passwort."
            main.post { if (!stopped) notifyHandlers("connect_error", arrayOf(message)) }
            waitForLogin()
            return
        }
        val loginRevision = IoBrokerLogin.revision
        val separator = if (address.contains("?")) "&" else "?"
        val sid = System.currentTimeMillis()
        val fullUrl = address + separator + "sid=" + sid +
            (if (query.isNotBlank()) "&" + query.trimStart('&', '?') else "") + IoBrokerLogin.query()
        val request = Request.Builder().url(fullUrl).build()
        // Nie zwei Verbindungen gleichzeitig: eine übrig gebliebene alte hart beenden.
        webSocket?.cancel()
        val attempt = attempts.incrementAndGet()
        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (attempt != attempts.get()) { webSocket.cancel(); return }
                lastPong = System.currentTimeMillis()
                reconnectDelay = 1000L
                main.removeCallbacks(pingTask)
                main.postDelayed(pingTask, pingIntervalMs)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (attempt != attempts.get()) { webSocket.cancel(); return }
                lastPong = System.currentTimeMillis()
                val frame = try { JSONArray(text) } catch (_: Exception) { return }
                when (frame.optInt(0, -1)) {
                    0 -> {
                        val name = frame.optString(2)
                        val args = frame.optJSONArray(3).toAnyArray()
                        if (name == "___ready___") {
                            isConnected = true
                            readyReceived = true
                            IoBrokerLogin.accepted()
                            reconnectDelay = 1000L
                            notifyHandlers("connect", emptyArray())
                        } else if (name == "reauthenticate") {
                            // Vor der Freigabe: Anmeldung abgelehnt. Danach: Zugang geändert, neu verbinden.
                            if (!readyReceived && loginRefused == null) loginRefused = IoBrokerLogin.refused(loginRevision)
                            webSocket.close(1000, "Login refused")
                        } else {
                            notifyHandlers(name, args)
                        }
                    }
                    1 -> webSocket.send(JSONArray().put(2).toString())
                    2 -> lastPong = System.currentTimeMillis()
                    3 -> {
                        val id = frame.optInt(1, -1)
                        val args = frame.optJSONArray(3).toAnyArray()
                        callbackTimeouts.remove(id)?.let { main.removeCallbacks(it) }
                        callbacks.remove(id)?.invoke(args)
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                onLost(attempt, reason.ifBlank { "WebSocket getrennt" })
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                onLost(attempt, t.message ?: "WebSocket-Verbindung fehlgeschlagen")
            }
        })
    }

    private fun JSONArray?.toAnyArray(): Array<Any?> {
        if (this == null) return emptyArray()
        return Array(length()) { index ->
            when (val value = opt(index)) {
                JSONObject.NULL -> null
                else -> value
            }
        }
    }

    private fun notifyHandlers(event: String, args: Array<Any?>) {
        handlers[event]?.toList()?.forEach { handler ->
            try { handler(args) } catch (_: Exception) { }
        }
    }

    /** Jede Verbindung wird höchstens einmal als verloren gemeldet; sonst entstünde neben der neuen noch eine weitere. */
    private fun onLost(attempt: Int, message: String) {
        if (!attempts.compareAndSet(attempt, attempt + 1)) return
        if (stopped) return
        val wasReady = isConnected || readyReceived
        val refusal = loginRefused
        loginRefused = null
        isConnected = false
        readyReceived = false
        main.removeCallbacks(pingTask)
        callbackTimeouts.values.toList().forEach { main.removeCallbacks(it) }
        callbackTimeouts.clear()
        callbacks.values.toList().forEach { it(arrayOf("disconnected")) }
        callbacks.clear()
        if (wasReady) notifyHandlers("disconnect", emptyArray())
        else notifyHandlers("connect_error", arrayOf(refusal ?: message))
        if (refusal != null) waitForLogin()
        else if (!stopped) {
            val wait = reconnectDelay
            reconnectDelay = (reconnectDelay * 2).coerceAtMost(maxReconnectDelayMs)
            main.postDelayed({ if (!stopped && !isConnected) openSocket() }, wait)
        }
    }

    fun emit(event: String, vararg values: Any?) {
        if (!isConnected) return
        val args = values.toMutableList()
        val ack = args.lastOrNull() as? IoBrokerAck
        if (ack != null) args.removeAt(args.lastIndex)
        val id = ids.incrementAndGet()
        val frame = JSONArray()
        if (ack != null) {
            frame.put(3).put(id).put(event).put(JSONArray(args))
            callbacks[id] = ack.callback
            val timeout = Runnable {
                val pending = callbacks.remove(id)
                callbackTimeouts.remove(id)
                pending?.invoke(arrayOf("timeout: ioBroker antwortet auf $event nicht innerhalb von 12 Sekunden"))
            }
            callbackTimeouts[id] = timeout
            main.postDelayed(timeout, callbackTimeoutMs)
        } else {
            frame.put(0).put(id).put(event)
            if (args.isNotEmpty()) frame.put(JSONArray(args))
        }
        if (webSocket?.send(frame.toString()) != true && ack != null) {
            callbackTimeouts.remove(id)?.let { main.removeCallbacks(it) }
            callbacks.remove(id)?.invoke(arrayOf("send failed: WebSocket konnte $event nicht senden"))
        }
    }

    fun connected(): Boolean = isConnected
    fun isActive(): Boolean = !stopped

    fun disconnect() {
        stopped = true
        main.removeCallbacks(loginRetry)
        IoBrokerLogin.removeWaiting(loginRetry)
        isConnected = false
        readyReceived = false
        main.removeCallbacks(pingTask)
        callbackTimeouts.values.toList().forEach { main.removeCallbacks(it) }
        callbackTimeouts.clear()
        callbacks.clear()
        webSocket?.close(1000, "Client disconnect")
        webSocket = null
    }

    fun close() = disconnect()
}
