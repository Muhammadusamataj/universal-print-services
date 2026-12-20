package app.uprint.android

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

enum class OcrLanguage { LATIN, URDU }

/**
 * Offline OCR of saved PDFs. Latin text uses ML Kit's bundled recognizer; Urdu uses Tesseract
 * with the `urd` LSTM model in assets (ML Kit has no Urdu/Arabic-script recognizer).
 * Pages are rendered one at a time and nothing leaves the phone.
 */
internal object OcrEngine {
    suspend fun recognize(
        ctx: Context,
        file: File,
        language: OcrLanguage = OcrLanguage.LATIN,
        onProgress: (Float) -> Unit = {},
    ): String = when (language) {
        OcrLanguage.LATIN -> recognizeLatin(file, onProgress)
        OcrLanguage.URDU -> recognizeUrdu(ctx, file, onProgress)
    }

    private suspend fun recognizeLatin(file: File, onProgress: (Float) -> Unit): String = withContext(Dispatchers.Default) {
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

    private suspend fun recognizeUrdu(ctx: Context, file: File, onProgress: (Float) -> Unit): String = withContext(Dispatchers.Default) {
        // TessBaseAPI wants a data root that contains a "tessdata" subfolder.
        val dataRoot = ctx.filesDir
        val dataDir = File(dataRoot, "tessdata").apply { mkdirs() }
        val model = File(dataDir, "urd.traineddata")
        if (!model.isFile) ctx.assets.open("tessdata/urd.traineddata").use { input ->
            model.outputStream().use { output -> input.copyTo(output) }
        }
        val api = TessBaseAPI()
        try {
            if (!api.init(dataRoot.absolutePath, "urd")) error("Urdu OCR model could not be loaded")
            val pages = PdfTools.pageCount(file)
            if (pages == 0) return@withContext ""
            val out = StringBuilder()
            for (i in 0 until pages) {
                // 300 dpi is Tesseract's recommended input; resolution matters for Nastaliq.
                val bmp = PdfTools.renderPage(file, i, 300)
                try {
                    api.setImage(bmp)
                    val text = api.getUTF8Text().orEmpty()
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
            runCatching { api.recycle() }
        }
    }
}

private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { c ->
    addOnSuccessListener { if (c.isActive) c.resume(it) }
    addOnFailureListener { if (c.isActive) c.resumeWithException(it) }
    addOnCanceledListener { c.cancel() }
}
