package de.rezepte.app

import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Holt eine Webseite und liest das Rezept daraus. Blockierend, daher nur im Hintergrund aufrufen. */
object Importer {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()

    fun fromUrl(url: String): Result<Recipe> = runCatching {
        val req = Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) Rezepte/1.0")
            .header("Accept-Language", "de").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Seite antwortet mit Fehler ${resp.code}")
            val html = resp.body?.string().orEmpty()
            SchemaOrg.parse(html, url) ?: error("Auf der Seite wurde kein Rezept gefunden. Kopiere den Rezepttext und füge ihn ein.")
        }
    }

    fun looksLikeUrl(s: String) = Regex("^https?://\\S+$").matches(s.trim())
}
