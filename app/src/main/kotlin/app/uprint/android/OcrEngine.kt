package app.uprint.android

import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Offline OCR of saved PDFs with ML Kit's bundled Latin recognizer. Pages are rendered one at a
 * time and recognised on-device; nothing leaves the phone. (ML Kit ships no Urdu/Arabic-script
 * recognizer, so Urdu text is not recognised - English/Latin text is.)
 */
internal object OcrEngine {
    suspend fun recognize(file: File, onProgress: (Float) -> Unit = {}): String = withContext(Dispatchers.Default) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val pages = PdfTools.pageCount(file)
            if (pages == 0) return@withContext ""
            val out = StringBuilder()
            for (i in 0 until pages) {
                val bmp = PdfTools.renderPage(file, i, 200)
                try {
                    val text = recognizer.process(InputImage.fromBitmap(bmp, 0)).awaitTask().text
                    if (text.isNotBlank()) {
                        if (out.isNotEmpty()) out.append("\n\n")
                        out.append(text)
                    }
                } finally {
                    bmp.recycle()
                }
                onProgress((i + 1f) / pages)
            }
            out.toString()
        } finally {
            recognizer.close()
        }
    }
}

private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { c ->
    addOnSuccessListener { if (c.isActive) c.resume(it) }
    addOnFailureListener { if (c.isActive) c.resumeWithException(it) }
    addOnCanceledListener { c.cancel() }
}
