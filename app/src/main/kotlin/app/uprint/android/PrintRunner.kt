package app.uprint.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.OpenableColumns
import app.uprint.core.*
import java.io.File
import java.io.InputStream
import java.io.OutputStream

internal fun copyBounded(input: InputStream, output: OutputStream, cancel: CancellationToken, limit: Long = 100L * 1024 * 1024) {
    val buffer = ByteArray(32768)
    var total = 0L
    while (true) {
        cancel.throwIfCancelled()
        val count = input.read(buffer)
        if (count < 0) break
        total += count
        if (total > limit) throw PrintException(ErrorKind.BAD_INPUT, "Document exceeds ${limit / 1024 / 1024} MB limit")
        output.write(buffer, 0, count)
    }
}

/** Shared local-only rendering and submission path. */
class PrintRunner(private val ctx: Context) {
    private val engine = PrintEngine(ctx.cacheDir)

    fun open(uri: Uri, mime: String?, paper: PaperSize, dpi: Int, cancel: CancellationToken = CancellationToken()): Pair<PageSource, AutoCloseable> {
        val type = mime ?: ctx.contentResolver.getType(uri)
        val file = File.createTempFile("input", ".bin", ctx.cacheDir)
        try {
            val input = ctx.contentResolver.openInputStream(uri) ?: throw PrintException(ErrorKind.BAD_INPUT, "Cannot open document")
            val unhook = cancel.onCancel { runCatching { input.close() } }
            try { input.use { i -> file.outputStream().use { o -> copyBounded(i, o, cancel) } } } finally { unhook() }
            return when {
                type == "application/pdf" -> pdf(file, paper, dpi)
                type?.startsWith("image/") == true -> ImageRasterSource(file, paper, dpi) to AutoCloseable { file.delete() }
                type == "text/plain" -> {
                    if (file.length() > 1024 * 1024) throw PrintException(ErrorKind.BAD_INPUT, "Plain text limit is 1 MB")
                    val textPdf = File.createTempFile("text", ".pdf", ctx.cacheDir)
                    try { TextPdf.create(file.readText(), paper, textPdf); file.delete(); pdf(textPdf, paper, dpi) }
                    catch (e: Exception) { textPdf.delete(); throw e }
                }
                else -> throw PrintException(ErrorKind.BAD_INPUT, "Unsupported type ($type). Choose PDF, image or plain text.")
            }
        } catch (e: Exception) { file.delete(); if (cancel.isCancelled) cancel.throwIfCancelled(); throw e }
    }
    fun testDocument(paper: PaperSize, dpi: Int): Pair<PageSource, AutoCloseable> {
        val file = File.createTempFile("test", ".pdf", ctx.cacheDir)
        try { AndroidTestPage.create(paper, file); return pdf(file, paper, dpi) }
        catch (e: Exception) { file.delete(); throw e }
    }
    fun openPdf(file: File, paper: PaperSize, dpi: Int, nativeLayout: Boolean = false) = pdf(file, paper, dpi, if (nativeLayout) 0 else 48)
    private fun pdf(file: File, paper: PaperSize, dpi: Int, insetPx300: Int = 48): Pair<PageSource, AutoCloseable> {
        val source = PdfRasterSource(file, paper, dpi, insetPx300 = insetPx300)
        return source to AutoCloseable { try { source.close() } finally { file.delete() } }
    }
    fun print(printer: SavedPrinter, source: PageSource, opts: PrintOptions, cancel: CancellationToken, listener: JobListener = object : JobListener {}): JobResult =
        engine.print(printer.endpoint, printer.profile, source, opts, cancel, listener)

    /** File name shown to the user (history is on-device only; it is never sent to analytics). */
    fun displayName(uri: Uri): String = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment ?: "document"

    companion object {
        /** Low-resolution dpi for on-screen preview; uses the same raster/dither path as the real job. */
        const val PREVIEW_DPI = 60

        /** Converts a 1-bit page (1 = black) to a displayable bitmap: exactly what the printer will receive. */
        fun toBitmap(p: Mono1Page): Bitmap {
            val px = IntArray(p.widthPx * p.heightPx)
            val rb = p.rowBytes
            for (y in 0 until p.heightPx) for (x in 0 until p.widthPx) {
                val black = (p.data[y * rb + (x ushr 3)].toInt() shr (7 - (x and 7))) and 1 == 1
                px[y * p.widthPx + x] = if (black) Color.BLACK else Color.WHITE
            }
            return Bitmap.createBitmap(px, p.widthPx, p.heightPx, Bitmap.Config.ARGB_8888)
        }
    }
}
