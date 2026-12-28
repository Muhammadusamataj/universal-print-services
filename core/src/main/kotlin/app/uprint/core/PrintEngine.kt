package app.uprint.core

import java.io.File

data class Attempt(val transport: String, val error: String?)
data class JobResult(val success: Boolean, val transportUsed: String?, val bytes: Long, val language: PageLanguage, val attempts: List<Attempt>, val finalError: PrintException?,
                     /** IPP job-id when the printer returned one: lets the app follow the job until it is printed. */
                     val remoteJobId: Int? = null)

interface JobListener {
    fun onRendering(page: Int, total: Int) {}
    fun onSending(bytes: Long, total: Long) {}
}

/**
 * Same engine for in-app printing and the Android PrintService:
 * render pages -> encode to printer language in a spool file -> try transports in order (only when no document bytes could have been sent).
 * "Success" means the transport submitted all bytes; it cannot prove paper came out.
 */
class PrintEngine(private val spoolDir: File, private val transportFor: (PrinterEndpoint, TransportKind) -> Transport = ::defaultTransport) {
    fun print(ep: PrinterEndpoint, profile: DriverProfile, src: PageSource, requested: PrintOptions, cancel: CancellationToken = CancellationToken(), listener: JobListener = object : JobListener {}): JobResult {
        // Never send duplex/colour commands to a printer not known to support them.
        val opts = requested.copy(
            duplex = if (profile.supportsDuplex) requested.duplex else Duplex.NONE,
            color = if (profile.supportsColor && src.supportsColor) requested.color else ColorMode.MONO)
        require(src.pageCount in 1..500) { "Document must contain 1..500 pages" }
        val requestedLang = ep.forcedLanguage ?: profile.languages.first()
        cancel.throwIfCancelled()
        // If PDF pass-through was chosen but the source has no raw PDF (e.g. image or N-up layout), fall back cleanly.
        val lang = if (requestedLang == PageLanguage.PDF && src.rawPdfFile?.isFile != true) {
            if (PageLanguage.PWG_RASTER in profile.languages && ep.transportOrder.all { it == TransportKind.IPP }) PageLanguage.PWG_RASTER
            else PageLanguage.POSTSCRIPT_RASTER
        } else requestedLang
        require(lang != PageLanguage.PWG_RASTER || ep.transportOrder.all { it == TransportKind.IPP }) { "PWG Raster requires IPP transport" }
        require(lang != PageLanguage.PDF || ep.transportOrder.all { it == TransportKind.IPP }) { "Direct PDF requires IPP transport" }
        require(ep.transportOrder.isNotEmpty()) { "no transport selected" }
        require(profile.languages.contains(requestedLang) || ep.forcedLanguage != null)
        val spool = File.createTempFile("job", ".bin", spoolDir)
        val attempts = mutableListOf<Attempt>()
        try {
            spool.outputStream().use { fos ->
                val bounded = object : java.io.FilterOutputStream(fos) {
                    var written = 0L
                    private fun reserve(count: Int) { written += count; if (written > 256L * 1024 * 1024) throw PrintException(ErrorKind.BAD_INPUT, "Encoded job exceeds 256 MB limit") }
                    override fun write(value: Int) { reserve(1); out.write(value) }
                    override fun write(bytes: ByteArray, offset: Int, length: Int) { reserve(length); out.write(bytes, offset, length) }
                }
                if (lang == PageLanguage.PDF) {
                    val pdf = requireNotNull(src.rawPdfFile)
                    listener.onRendering(1, 1)
                    pdf.inputStream().buffered().use { it.copyTo(bounded) }
                } else {
                    val driver = if (lang == PageLanguage.PWG_RASTER) RasterDriver { _, s, o, out, c, cb -> PwgRasterEncoder(ep.sheetBack, profile.rasterDpi).encode(s, o, out, c, cb) }
                        else DriverRegistry().driver(lang)
                    driver.encode(profile, src, opts, bounded, cancel) { p, t -> listener.onRendering(p, t) }
                }
            }
            val total = spool.length()
            var last: PrintException? = null
            for (kind in ep.transportOrder) {
                val t = transportFor(ep.copy(forcedLanguage = lang), kind)
                (t as? IppTransport)?.options = opts
                cancel.throwIfCancelled()
                try {
                    t.send(spool, opts.jobName, cancel) { listener.onSending(it, total) }
                    cancel.throwIfCancelled()
                    attempts += Attempt(t.name, null)
                    return JobResult(true, t.name, total, lang, attempts, null, (t as? IppTransport)?.lastJobId)
                } catch (e: PrintException) {
                    attempts += Attempt(t.name, e.message); last = e
                    if (e.kind == ErrorKind.CANCELLED) throw e
                    if (e.delivery != DeliveryState.NOT_SENT) {
                        val uncertain = PrintException(e.kind,
                            "Delivery uncertain; some pages may have printed. Automatic resend stopped. Check printer before manually retrying. ${e.message}", e)
                        return JobResult(false, null, total, lang, attempts, uncertain)
                    }
                }
            }
            return JobResult(false, null, total, lang, attempts, last)
        } catch (e: PrintException) {
            if (e.kind == ErrorKind.CANCELLED) throw e
            return JobResult(false, null, 0, lang, attempts, e)
        } finally { spool.delete() }
    }
}

fun defaultTransport(ep: PrinterEndpoint, kind: TransportKind): Transport = when (kind) {
    TransportKind.RAW_9100 -> RawTcpTransport(ep.host, ep.rawPort)
    TransportKind.LPD -> LpdTransport(ep.host, ep.lpdPort, ep.lpdQueue)
    TransportKind.IPP -> IppTransport(requireNotNull(ep.ippUri) { "IPP URI required" },
        ep.forcedLanguage ?: DriverProfiles.byId(ep.profileId)?.languages?.first() ?: PageLanguage.PWG_RASTER, ep.dpi ?: 300)
    TransportKind.USB, TransportKind.BLUETOOTH ->
        throw PrintException(ErrorKind.BAD_INPUT, "$kind printing needs the Android app's transport", delivery = DeliveryState.NOT_SENT)
}
