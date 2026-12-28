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

/** A single recognized line with normalized coordinates (0..1 of the page image). */
data class OcrLine(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/** Full-page OCR text plus per-line bounding boxes for accurate searchable PDF placement. */
data class OcrPageResult(
    val text: String,
    val lines: List<OcrLine>,
)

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

    /** OCR on a single cropped normalized rectangle ([left],[top],[right],[bottom] in 0..1) of one PDF page. */
    suspend fun recognizeRegion(
        ctx: Context,
        file: File,
        pageIndex: Int,
        region: android.graphics.RectF,
        language: OcrLanguage = OcrLanguage.LATIN,
    ): String = withContext(Dispatchers.Default) {
        val dpi = if (language == OcrLanguage.LATIN) 220 else 300
        val full = PdfTools.renderPage(file, pageIndex, dpi)
        val cropped = try {
            val l = (region.left * full.width).toInt().coerceIn(0, full.width - 1)
            val t = (region.top * full.height).toInt().coerceIn(0, full.height - 1)
            val r = (region.right * full.width).toInt().coerceIn(l + 1, full.width)
            val b = (region.bottom * full.height).toInt().coerceIn(t + 1, full.height)
            android.graphics.Bitmap.createBitmap(full, l, t, r - l, b - t)
        } finally {
            full.recycle()
        }
        try {
            if (language == OcrLanguage.LATIN) {
                val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                try {
                    recognizer.process(InputImage.fromBitmap(cropped, 0)).awaitTask().text.trim()
                } finally {
                    recognizer.close()
                }
            } else {
                val code = language.tessCode ?: error("No Tesseract model for $language")
                val dataRoot = ctx.filesDir
                val dataDir = File(dataRoot, "tessdata").apply { mkdirs() }
                val model = File(dataDir, "$code.traineddata")
                if (!model.isFile) ctx.assets.open("tessdata/$code.traineddata").use { input ->
                    model.outputStream().use { output -> input.copyTo(output) }
                }
                val api = TessBaseAPI()
                try {
                    if (!api.init(dataRoot.absolutePath, code)) error("OCR model '$code' could not be loaded")
                    api.setImage(cropped)
                    api.getUTF8Text().orEmpty().trim()
                } finally {
                    runCatching { api.recycle() }
                }
            }
        } finally {
            cropped.recycle()
        }
    }

    /** One entry per PDF page (blank when a page has no text), so a searchable PDF can map text to pages. */
    suspend fun recognizePages(
        ctx: Context,
        file: File,
        language: OcrLanguage = OcrLanguage.LATIN,
        onProgress: (Float) -> Unit = {},
    ): List<String> = recognizePagesWithBoxes(ctx, file, language, onProgress).map { it.text }

    /** Like [recognizePages], but also keeps normalized line bounding boxes for searchable PDFs. */
    suspend fun recognizePagesWithBoxes(
        ctx: Context,
        file: File,
        language: OcrLanguage = OcrLanguage.LATIN,
        onProgress: (Float) -> Unit = {},
    ): List<OcrPageResult> = if (language == OcrLanguage.LATIN) recognizeLatinPagesWithBoxes(file, onProgress)
    else recognizeTesseractPagesWithBoxes(ctx, file, language, onProgress)

    private suspend fun recognizeLatinPagesWithBoxes(file: File, onProgress: (Float) -> Unit): List<OcrPageResult> = withContext(Dispatchers.Default) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val pages = PdfTools.pageCount(file)
            if (pages == 0) return@withContext emptyList()
            val out = mutableListOf<OcrPageResult>()
            for (i in 0 until pages) {
                val bmp = PdfTools.renderPage(file, i, 200)
                try {
                    val w = bmp.width.toFloat().coerceAtLeast(1f)
                    val h = bmp.height.toFloat().coerceAtLeast(1f)
                    val vision = recognizer.process(InputImage.fromBitmap(bmp, 0)).awaitTask()
                    val lines = vision.textBlocks.flatMap { it.lines }.mapNotNull { line ->
                        val box = line.boundingBox ?: return@mapNotNull null
                        val txt = line.text.trim()
                        if (txt.isEmpty()) return@mapNotNull null
                        OcrLine(
                            text = txt,
                            left = (box.left / w).coerceIn(0f, 1f),
                            top = (box.top / h).coerceIn(0f, 1f),
                            right = (box.right / w).coerceIn(0f, 1f),
                            bottom = (box.bottom / h).coerceIn(0f, 1f),
                        )
                    }
                    out += OcrPageResult(vision.text, lines)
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

    private suspend fun recognizeTesseractPagesWithBoxes(
        ctx: Context,
        file: File,
        language: OcrLanguage,
        onProgress: (Float) -> Unit,
    ): List<OcrPageResult> = withContext(Dispatchers.Default) {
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
            val out = mutableListOf<OcrPageResult>()
            for (i in 0 until pages) {
                // 300 dpi is Tesseract's recommended input; resolution matters for complex scripts.
                val bmp = PdfTools.renderPage(file, i, 300)
                try {
                    val w = bmp.width.toFloat().coerceAtLeast(1f)
                    val h = bmp.height.toFloat().coerceAtLeast(1f)
                    api.setImage(bmp)
                    val text = api.getUTF8Text().orEmpty()
                    val lines = mutableListOf<OcrLine>()
                    runCatching {
                        val iter = api.resultIterator
                        if (iter != null) {
                            iter.begin()
                            val level = TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE
                            do {
                                val lineText = iter.getUTF8Text(level)?.trim().orEmpty()
                                val box = iter.getBoundingBox(level)
                                if (lineText.isNotEmpty() && box != null && box.size == 4) {
                                    lines += OcrLine(
                                        text = lineText,
                                        left = (box[0] / w).coerceIn(0f, 1f),
                                        top = (box[1] / h).coerceIn(0f, 1f),
                                        right = (box[2] / w).coerceIn(0f, 1f),
                                        bottom = (box[3] / h).coerceIn(0f, 1f),
                                    )
                                }
                            } while (iter.next(level))
                            iter.delete()
                        }
                    }
                    out += OcrPageResult(text, lines)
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
