package de.rezepte.app

import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Holt eine Webseite und liest das Rezept daraus. Blockierend, daher nur im Hintergrund aufrufen. */
object Importer {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()

    fun fromUrl(c: android.content.Context, url: String): Result<Recipe> = runCatching {
        val req = Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) Rezepte/1.0")
            .header("Accept-Language", "de").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Seite antwortet mit Fehler ${resp.code}")
            val html = resp.body?.string().orEmpty()
            val r = SchemaOrg.parse(html, url) ?: error("Auf der Seite wurde kein Rezept gefunden. Kopiere den Rezepttext und füge ihn ein.")
            val img = SchemaOrg.imageUrl(html, url)?.let { downloadPhoto(c, it) }
            if (img != null) r.copy(photo = img) else r
        }
    }

    /** Lädt das Bild der Seite und macht ein einheitliches Foto daraus. Fehler werden still übergangen. */
    private fun downloadPhoto(c: android.content.Context, url: String): String? = runCatching {
        val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Linux; Android 14) Rezepte/1.0").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val body = resp.body ?: return@use null
            if (body.contentLength() > 12_000_000) return@use null
            Photos.fromBytes(c, body.bytes())
        }
    }.getOrNull()

    fun looksLikeUrl(s: String) = Regex("^https?://\\S+$").matches(s.trim())
}
