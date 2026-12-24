package de.rezepte.app

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.File

/**
 * Bringt Bilder und die Anweisung zusammen in eine KI-App (ChatGPT, Claude, Gemini ...) über das Teilen-Menü
 * von Android. Es läuft keine KI in dieser App und es entstehen keine Kosten.
 */
object AiShare {
    /** Längste Seite höchstens 8000 px, kürzeste höchstens 1600 px: Text bleibt lesbar, auch bei langen Screenshots. */
    private const val MAX_SHORT = 1600
    private const val MAX_LONG = 8000

    private fun dir(c: Context) = File(c.cacheDir, "photos").apply { mkdirs() }

    /** Verkleinert die Bilder in den Cache und gibt Freigabe-Adressen zurück. Blockierend, im Hintergrund aufrufen. */
    fun prepare(c: Context, uris: List<Uri>): List<Uri> {
        dir(c).listFiles()?.forEach { if (it.name.startsWith("ki_")) it.delete() }
        return uris.mapIndexedNotNull { i, uri ->
            runCatching {
                val bytes = c.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
                var sample = 1
                while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SHORT) sample *= 2
                val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?: return@runCatching null
                val rotated = rotate(raw, bytes)
                val k = minOf(1f, MAX_SHORT.toFloat() / minOf(rotated.width, rotated.height), MAX_LONG.toFloat() / maxOf(rotated.width, rotated.height))
                val out = if (k < 1f) Bitmap.createScaledBitmap(rotated, (rotated.width * k).toInt().coerceAtLeast(1), (rotated.height * k).toInt().coerceAtLeast(1), true) else rotated
                val f = File(dir(c), "ki_${i + 1}.jpg")
                f.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                FileProvider.getUriForFile(c, c.packageName + ".fileprovider", f)
            }.getOrNull()
        }
    }

    private fun rotate(b: Bitmap, bytes: ByteArray): Bitmap {
        val o = runCatching { ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
            .getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val m = Matrix()
        when (o) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            else -> return b
        }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    /** Öffnet das Teilen-Menü mit Bildern und Anweisung. Diese App steht dort nicht zur Auswahl. */
    fun send(c: Context, images: List<Uri>, prompt: String) {
        val intent = Intent(if (images.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/*"
            putExtra(Intent.EXTRA_TEXT, prompt)
            if (images.size == 1) putExtra(Intent.EXTRA_STREAM, images[0])
            else putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(images))
            clipData = ClipData.newRawUri(null, images[0]).also { cd -> images.drop(1).forEach { cd.addItem(ClipData.Item(it)) } }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "An KI-App senden")
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(c, MainActivity::class.java)))
        c.startActivity(chooser)
    }
}
