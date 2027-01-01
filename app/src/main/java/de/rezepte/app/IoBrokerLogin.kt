package de.rezepte.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.net.URLEncoder
import java.security.KeyStore
import java.util.concurrent.CopyOnWriteArraySet
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Wartezeit nach einer abgelehnten Anmeldung. ioBroker zählt falsche Passwörter je Benutzer und sperrt ihn
 * nach fünf Fehlversuchen für alle Geräte. Deshalb darf die App ein abgelehntes Passwort nicht im Sekundentakt
 * wiederholen: einmal nach 10 Minuten, danach nur noch alle 65 Minuten (ioBroker vergisst Fehlversuche nach 60).
 * Ohne Zugangsdaten zählt ioBroker nichts, dann reichen 5 Minuten.
 */
internal class IoBrokerLoginGate(private val now: () -> Long) {
    private var until = 0L
    private var refusals = 0

    @Synchronized fun refused(withLogin: Boolean) {
        // Zwei Verbindungen derselben App scheitern gleichzeitig: zählt als eine Ablehnung.
        if (remaining() > 0L) return
        refusals = if (withLogin) refusals + 1 else 0
        val minutes = when { !withLogin -> 5L; refusals <= 1 -> 10L; else -> 65L }
        until = now() + minutes * 60_000L
    }

    @Synchronized fun reset() { until = 0L; refusals = 0 }

    /** Verbleibende Wartezeit in Millisekunden, 0 = Verbindung erlaubt. */
    @Synchronized fun remaining(): Long = (until - now()).coerceIn(0L, 65 * 60_000L)
}

internal fun ioBrokerLoginQuery(user: String, password: String): String =
    "&user=" + URLEncoder.encode(user, "UTF-8") + "&pass=" + URLEncoder.encode(password, "UTF-8")

/**
 * Anmeldung am ioBroker-WebSocket-Adapter (ws.0) mit Benutzer und Passwort. Ohne hinterlegte Zugangsdaten
 * verbindet sich die App wie ohne Anmeldung; das klappt, solange in ws.0 keine Authentifizierung eingeschaltet ist.
 * Die Zugangsdaten liegen nur auf diesem Handy, verschlüsselt mit einem Schlüssel aus dem Android-Keystore.
 */
internal object IoBrokerLogin {
    private const val PREFS = "rezepte_iobroker_login"
    private const val KEY_DATA = "login"
    private const val KEY_ALIAS = "rezepte_iobroker_login"

    private data class Credentials(val user: String, val password: String)

    private val main = Handler(Looper.getMainLooper())
    private val gate = IoBrokerLoginGate { android.os.SystemClock.elapsedRealtime() }
    private val waiting = CopyOnWriteArraySet<Runnable>()
    @Volatile private var app: Context? = null
    @Volatile private var credentials: Credentials? = null
    /** Steigt mit jeder Änderung; eine späte Ablehnung alter Zugangsdaten sperrt so nicht die neuen. */
    @Volatile var revision = 0
        private set
    /** Grund der letzten Ablehnung, null solange die Anmeldung nicht beanstandet wurde. */
    var problem by mutableStateOf<String?>(null)
        private set
    var username by mutableStateOf("")
        private set

    @Synchronized fun init(context: Context) {
        if (app != null) return
        val c = context.applicationContext
        app = c
        credentials = runCatching {
            val raw = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_DATA, null) ?: return@runCatching null
            val bytes = Base64.decode(raw, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key() ?: return@runCatching null, GCMParameterSpec(128, bytes, 0, 12))
            val json = JSONObject(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
            Credentials(json.getString("user"), json.getString("password"))
        }.getOrNull()
        username = credentials?.user.orEmpty()
    }

    /** Speichert die Zugangsdaten und verbindet sofort neu; beide Felder leer = Anmeldung entfernen. */
    fun save(user: String, password: String): Boolean {
        val c = app ?: return false
        val next = if (user.isBlank() && password.isEmpty()) null else Credentials(user.trim(), password)
        val prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = runCatching {
            if (next == null) prefs.edit().clear().commit()
            else {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key() ?: createKey())
                val plain = JSONObject().put("user", next.user).put("password", next.password).toString().toByteArray(Charsets.UTF_8)
                val bytes = cipher.iv + cipher.doFinal(plain)
                prefs.edit().clear().putString(KEY_DATA, Base64.encodeToString(bytes, Base64.NO_WRAP)).commit()
            }
        }.getOrDefault(false)
        if (!stored) return false
        credentials = next
        username = next?.user.orEmpty()
        revision++
        retryNow()
        return true
    }

    /** Anhang für die Verbindungsadresse; leer ohne Zugangsdaten. */
    fun query(): String = credentials?.let { ioBrokerLoginQuery(it.user, it.password) }.orEmpty()

    /** Wartezeit bis zum nächsten erlaubten Versuch, 0 = sofort. */
    fun waitMs(): Long = gate.remaining()

    /** ioBroker hat die Verbindung abgelehnt. [attempt] ist die [revision] beim Verbindungsaufbau. */
    fun refused(attempt: Int): String {
        val withLogin = credentials != null
        val message = if (withLogin) "ioBroker lehnt Benutzer oder Passwort der ioBroker-Anmeldung ab."
            else "ioBroker verlangt eine Anmeldung mit Benutzer und Passwort."
        if (attempt == revision) {
            gate.refused(withLogin)
            problem = message
        }
        return message
    }

    fun accepted() {
        gate.reset()
        if (problem != null) problem = null
    }

    /** Hebt die Wartezeit auf und stößt wartende Verbindungen an (neue Zugangsdaten oder Knopfdruck). */
    fun retryNow() {
        gate.reset()
        problem = null
        waiting.toList().forEach { main.post(it) }
    }

    fun addWaiting(retry: Runnable) { waiting.add(retry) }
    fun removeWaiting(retry: Runnable) { waiting.remove(retry) }

    private fun key(): SecretKey? =
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(KEY_ALIAS, null) as? SecretKey

    private fun createKey(): SecretKey =
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
        }.generateKey()
}
