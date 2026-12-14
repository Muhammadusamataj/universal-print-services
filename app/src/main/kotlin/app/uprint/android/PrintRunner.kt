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

/** Thrown for Word/Excel/PowerPoint files: the app explains how to print them through their own app's Print menu. */
class OfficeDocumentException : Exception("Office document")

/** Shared local-only rendering and submission path. */
class PrintRunner(private val ctx: Context) {
    private val engine = PrintEngine(ctx.cacheDir) { ep, kind ->
        when (kind) {
            TransportKind.USB -> UsbPrinterTransport(ctx, ep.host)
            TransportKind.BLUETOOTH -> BluetoothPrinterTransport(ctx, ep.host)
            else -> defaultTransport(ep, kind)
        }
    }

    fun open(uri: Uri, mime: String?, paper: PaperSize, dpi: Int, cancel: CancellationToken = CancellationToken()): Pair<ConfigurableSource, AutoCloseable> {
        val type = mime ?: ctx.contentResolver.getType(uri)
        if (isOfficeType(type, uri)) throw OfficeDocumentException()
        val file = File.createTempFile("input", ".bin", ctx.cacheDir)
        try {
            val input = ctx.contentResolver.openInputStream(uri) ?: throw PrintException(ErrorKind.BAD_INPUT, "Cannot open document")
            val unhook = cancel.onCancel { runCatching { input.close() } }
            try { input.use { i -> file.outputStream().use { o -> copyBounded(i, o, cancel) } } } finally { unhook() }
            return when {
                // ID card copies are photos of a card: error diffusion keeps their design and tones on a mono printer,
                // and the ink saver curve stops the coloured background from printing as a solid black block.
                type == "application/pdf" -> if (ScanStore.idCardLayout(ctx, uri) != null)
                    pdf(file, paper, dpi, mode = Dither.Mode.ERROR_DIFFUSION, inkSaver = true)
                else pdf(file, paper, dpi)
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
    fun testDocument(paper: PaperSize, dpi: Int): Pair<ConfigurableSource, AutoCloseable> {
        val file = File.createTempFile("test", ".pdf", ctx.cacheDir)
        try { AndroidTestPage.create(paper, file); return pdf(file, paper, dpi) }
        catch (e: Exception) { file.delete(); throw e }
    }
    fun openPdf(file: File, paper: PaperSize, dpi: Int, nativeLayout: Boolean = false) = pdf(file, paper, dpi, if (nativeLayout) 0 else 48)
    private fun pdf(file: File, paper: PaperSize, dpi: Int, insetPx300: Int = 48, mode: Dither.Mode = Dither.Mode.ORDERED,
                    inkSaver: Boolean = false): Pair<ConfigurableSource, AutoCloseable> {
        val source = PdfRasterSource(file, paper, dpi, mode = mode, insetPx300 = insetPx300, inkSaver = inkSaver)
        return source to AutoCloseable { try { source.close() } finally { file.delete() } }
    }
    fun print(printer: SavedPrinter, source: PageSource, opts: PrintOptions, cancel: CancellationToken, listener: JobListener = object : JobListener {}): JobResult =
        PrinterQueues.withPrinter(printer.endpoint.id) {
            NetworkUtil.onPrinterNetwork(ctx, printer.endpoint.host) { engine.print(printer.endpoint, printer.profile, source, opts, cancel, listener) }
        }

    /** File name shown to the user (history is on-device only; it is never sent to analytics). */
    fun displayName(uri: Uri): String = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment ?: "document"

    /** A fresh file + shareable URI for the camera to write a document scan into. */
    fun newScanTarget(): Pair<File, Uri> {
        val dir = File(ctx.cacheDir, "scans").apply { mkdirs(); listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000 }?.forEach { it.delete() } }
        val f = File(dir, "scan-${System.currentTimeMillis()}.jpg")
        return f to androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.exports", f)
    }

    /** Asks the printer how it is (paper, jam, toner...). Blocking; call off the main thread. */
    fun printerStatus(p: SavedPrinter): PrinterStatus = NetworkUtil.onPrinterNetwork(ctx, p.endpoint.host) { statusNow(p) }
    private fun statusNow(p: SavedPrinter): PrinterStatus = try {
        val ep = p.endpoint
        when (ep.transportOrder.first()) {
            TransportKind.IPP -> StatusProbe.fromIpp(IppClient(ep.ippUri!!).attributes())
            TransportKind.RAW_9100, TransportKind.LPD -> StatusProbe.pjl(ep.host, ep.rawPort)
            TransportKind.USB -> if (UsbPrinters.find(ctx, ep.host) != null) PrinterStatus(PrinterStatus.State.READY, "Connected by USB") else PrinterStatus(PrinterStatus.State.OFFLINE, "USB printer not connected")
            TransportKind.BLUETOOTH -> PrinterStatus(PrinterStatus.State.UNKNOWN, "Bluetooth printers do not report status")
        }
    } catch (e: Exception) { PrinterStatus(PrinterStatus.State.OFFLINE, e.message ?: "Printer not reachable") }

    /** Asks the printer to cancel an IPP job already submitted. Best effort: pages already printed cannot be undone. */
    fun cancelIppJob(p: SavedPrinter, jobId: Int): Boolean {
        val uri = p.endpoint.ippUri ?: return false
        return NetworkUtil.onPrinterNetwork(ctx, p.endpoint.host) {
            runCatching { IppClient(uri).cancelJob(jobId); true }.getOrDefault(false)
        }
    }

    /** Follows an IPP job until it finishes (or [maxMs]); [onUpdate] gets every change. */
    fun followIppJob(p: SavedPrinter, jobId: Int, cancel: CancellationToken, maxMs: Long = 180_000, onUpdate: (JobProgress) -> Unit): JobProgress? =
        NetworkUtil.onPrinterNetwork(ctx, p.endpoint.host) { followIpp(p, jobId, cancel, maxMs, onUpdate) }
    private fun followIpp(p: SavedPrinter, jobId: Int, cancel: CancellationToken, maxMs: Long, onUpdate: (JobProgress) -> Unit): JobProgress? {
        val client = IppClient(p.endpoint.ippUri ?: return null)
        val t0 = System.currentTimeMillis(); var last: JobProgress? = null
        while (!cancel.isCancelled && System.currentTimeMillis() - t0 < maxMs) {
            val now = runCatching { StatusProbe.jobFromIpp(client.jobState(jobId)) }.getOrNull()
            if (now != null && now != last) { last = now; onUpdate(now) }
            if (now?.finished == true) break
            Thread.sleep(2500)
        }
        return last
    }

    /** For RAW/LPD + PJL printers: polls status while the printer is busy with our job, until ready or an error. */
    fun followPjlPrinter(p: SavedPrinter, cancel: CancellationToken, maxMs: Long = 90_000, onUpdate: (PrinterStatus) -> Unit): PrinterStatus? =
        NetworkUtil.onPrinterNetwork(ctx, p.endpoint.host) { followPjl(p, cancel, maxMs, onUpdate) }
    private fun followPjl(p: SavedPrinter, cancel: CancellationToken, maxMs: Long, onUpdate: (PrinterStatus) -> Unit): PrinterStatus? {
        val t0 = System.currentTimeMillis(); var last: PrinterStatus? = null; var sawPrinting = false
        Thread.sleep(1500)
        while (!cancel.isCancelled && System.currentTimeMillis() - t0 < maxMs) {
            val s = StatusProbe.pjl(p.endpoint.host, p.endpoint.rawPort)
            if (s != last) { last = s; onUpdate(s) }
            when (s.state) {
                PrinterStatus.State.PRINTING -> sawPrinting = true
                PrinterStatus.State.ERROR, PrinterStatus.State.OFFLINE, PrinterStatus.State.UNKNOWN -> return s
                PrinterStatus.State.READY -> if (sawPrinting || System.currentTimeMillis() - t0 > 12_000) return s
                else -> {}
            }
            Thread.sleep(3000)
        }
        return last
    }

    companion object {
        /** Low-resolution dpi for on-screen preview; uses the same raster/dither path as the real job. */
        const val PREVIEW_DPI = 60

        private val OFFICE_EXT = setOf("doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "rtf")
        fun isOfficeType(type: String?, uri: Uri): Boolean =
            type != null && (type.startsWith("application/vnd.openxmlformats-officedocument") || type.startsWith("application/vnd.ms-") ||
                type == "application/msword" || type.startsWith("application/vnd.oasis.opendocument") || type == "application/rtf") ||
                uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase() in OFFICE_EXT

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
        fun toBitmap(p: RgbPage): Bitmap {
            val px = IntArray(p.widthPx * p.heightPx) { i -> Color.rgb(p.data[i * 3].toInt() and 255, p.data[i * 3 + 1].toInt() and 255, p.data[i * 3 + 2].toInt() and 255) }
            return Bitmap.createBitmap(px, p.widthPx, p.heightPx, Bitmap.Config.ARGB_8888)
        }
    }
}
