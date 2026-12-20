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

enum class OcrLanguage(val tessCode: String?) {
    LATIN(null),
    URDU("urd"),
    ARABIC("ara"),
    HINDI("hin"),
    BENGALI("ben"),
}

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
    ): String = recognizePages(ctx, file, language, onProgress)
        .filter { it.isNotBlank() }
        .joinToString("\n\n")

    /** One entry per PDF page (blank when a page has no text), so a searchable PDF can map text to pages. */
    suspend fun recognizePages(
        ctx: Context,
        file: File,
        language: OcrLanguage = OcrLanguage.LATIN,
        onProgress: (Float) -> Unit = {},
    ): List<String> = if (language == OcrLanguage.LATIN) recognizeLatinPages(file, onProgress)
    else recognizeTesseractPages(ctx, file, language, onProgress)

    private suspend fun recognizeLatinPages(file: File, onProgress: (Float) -> Unit): List<String> = withContext(Dispatchers.Default) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val pages = PdfTools.pageCount(file)
            if (pages == 0) return@withContext emptyList()
            val out = mutableListOf<String>()
            for (i in 0 until pages) {
                val bmp = PdfTools.renderPage(file, i, 200)
                try {
                    out += recognizer.process(InputImage.fromBitmap(bmp, 0)).awaitTask().text
                } finally {
                    bmp.recycle()
                }
                onProgress((i + 1f) / pages)
            }
            out
        } finally {
            recognizer.close()
        }
    }

    private suspend fun recognizeTesseractPages(
        ctx: Context,
        file: File,
        language: OcrLanguage,
        onProgress: (Float) -> Unit,
    ): List<String> = withContext(Dispatchers.Default) {
        val code = language.tessCode ?: error("No Tesseract model for $language")
        // TessBaseAPI wants a data root that contains a "tessdata" subfolder.
        val dataRoot = ctx.filesDir
        val dataDir = File(dataRoot, "tessdata").apply { mkdirs() }
        val model = File(dataDir, "$code.traineddata")
        if (!model.isFile) ctx.assets.open("tessdata/$code.traineddata").use { input ->
            model.outputStream().use { output -> input.copyTo(output) }
        }
        val api = TessBaseAPI()
        try {
            if (!api.init(dataRoot.absolutePath, code)) error("OCR model '$code' could not be loaded")
            val pages = PdfTools.pageCount(file)
            if (pages == 0) return@withContext emptyList()
            val out = mutableListOf<String>()
            for (i in 0 until pages) {
                // 300 dpi is Tesseract's recommended input; resolution matters for complex scripts.
                val bmp = PdfTools.renderPage(file, i, 300)
                try {
                    api.setImage(bmp)
                    out += api.getUTF8Text().orEmpty()
                } finally {
                    bmp.recycle()
                }
                onProgress((i + 1f) / pages)
            }
            out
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
