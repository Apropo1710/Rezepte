package de.rezepte.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/**
 * Rezeptfotos. Jedes Foto wird beim Hinzufügen automatisch gedreht (nach EXIF), mittig auf 4:3 zugeschnitten,
 * auf 800 x 600 verkleinert und als JPEG gespeichert (meist 50 bis 120 KB). So sehen alle Fotos gleich aus
 * und lassen sich einzeln über ioBroker abgleichen. Eine Foto-Id gehört genau zu einem Bild: Wird das Bild
 * ersetzt, entsteht eine neue Id.
 */
object Photos {
    const val W = 800
    const val H = 600
    private const val MAX_BYTES = 130_000

    /** Zählt hoch, wenn ein neues Foto auf dem Gerät ankommt, damit die Oberfläche neu zeichnet. */
    var version by mutableIntStateOf(0)
        private set

    private fun dir(c: Context) = File(c.filesDir, "photos").apply { mkdirs() }
    fun file(c: Context, id: String) = File(dir(c), "$id.jpg")
    fun has(c: Context, id: String) = id.isNotBlank() && file(c, id).exists()

    fun fromUri(c: Context, uri: Uri): String? {
        val bytes = runCatching { c.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull() ?: return null
        return fromBytes(c, bytes)
    }

    /** Gibt die neue Foto-Id zurück oder null, wenn das Bild nicht gelesen werden kann. Blockierend, im Hintergrund aufrufen. */
    fun fromBytes(c: Context, bytes: ByteArray): String? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= H) sample *= 2
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return@runCatching null
        val rotated = applyOrientation(raw, orientation(bytes))
        val cropped = cropTo43(rotated)
        val scaled = Bitmap.createScaledBitmap(cropped, W, H, true)
        var q = 82
        var out: ByteArray
        do {
            val bos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, q, bos)
            out = bos.toByteArray()
            q -= 8
        } while (out.size > MAX_BYTES && q >= 50)
        val id = UUID.randomUUID().toString()
        file(c, id).writeBytes(out)
        version++
        id
    }.getOrNull()

    private fun orientation(bytes: ByteArray): Int =
        runCatching { ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
            .getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    private fun applyOrientation(b: Bitmap, o: Int): Bitmap {
        val m = Matrix()
        when (o) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return b
        }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    /** Mittiger Ausschnitt im Seitenverhältnis 4:3, egal ob das Foto hoch oder quer ist. */
    private fun cropTo43(b: Bitmap): Bitmap {
        val target = W.toFloat() / H
        val ratio = b.width.toFloat() / b.height
        val (w, h) = if (ratio > target) (b.height * target).toInt() to b.height else b.width to (b.width / target).toInt()
        val x = (b.width - w) / 2
        val y = (b.height - h) / 2
        return Bitmap.createBitmap(b, x, y, w.coerceAtLeast(1), h.coerceAtLeast(1))
    }

    fun bitmap(c: Context, id: String, sample: Int = 1): ImageBitmap? {
        if (!has(c, id)) return null
        return runCatching {
            BitmapFactory.decodeFile(file(c, id).path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
        }.getOrNull()
    }

    fun toBase64(c: Context, id: String): String? =
        runCatching { Base64.encodeToString(file(c, id).readBytes(), Base64.NO_WRAP) }.getOrNull()

    /** Speichert ein von einem anderen Handy geholtes Foto, wenn es ein lesbares Bild ist. */
    fun saveBase64(c: Context, id: String, b64: String): Boolean = runCatching {
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return@runCatching false
        file(c, id).writeBytes(bytes)
        version++
        true
    }.getOrDefault(false)

    /** Löscht Fotodateien, die kein Rezept mehr benutzt. */
    fun cleanup(c: Context, db: Db) {
        val keep = db.recipes.filter { !it.deleted }.flatMap { it.allPhotoIds }.toSet()
        dir(c).listFiles()?.forEach { f -> if (f.nameWithoutExtension !in keep) f.delete() }
    }
}
