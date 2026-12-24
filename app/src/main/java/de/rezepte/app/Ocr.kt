package de.rezepte.app

import android.content.Context
import android.net.Uri
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Texterkennung auf dem Handy (ML Kit, Modell steckt in der App). Läuft ohne Internet und ohne Kosten.
 * Mehrere Bilder werden in der gewählten Reihenfolge zu einem Text zusammengefügt, etwa die Teile eines
 * langen Screenshots.
 */
object Ocr {
    suspend fun recognize(c: Context, uris: List<Uri>): String = withContext(Dispatchers.Default) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            uris.map { uri -> recognizer.process(InputImage.fromFilePath(c, uri)).await().text.trim() }
                .filter { it.isNotBlank() }
                .joinToString("\n")
        } finally {
            recognizer.close()
        }
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { cont.resume(it) }
        addOnFailureListener { cont.resumeWithException(it) }
    }
}
