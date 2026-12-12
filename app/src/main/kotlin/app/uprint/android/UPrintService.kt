package app.uprint.android

import android.os.ParcelFileDescriptor
import android.print.*
import android.printservice.PrintJob
import android.printservice.PrintService
import android.printservice.PrinterDiscoverySession
import app.uprint.core.*
import kotlinx.coroutines.*
import java.io.File

/** All Android print framework objects are accessed on the main thread. */
class UPrintService : PrintService() {
    // A failure in one job or status probe must never crash the whole print service.
    private val crashGuard = CoroutineExceptionHandler { _, e -> android.util.Log.w("UPrintService", "Background task failed", e) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + crashGuard)
    private val tokens = mutableMapOf<PrintJobId, CancellationToken>()
    /** IPP URI + job-id of submitted jobs, so Android's Cancel button can also cancel them on the printer. */
    private val remoteJobs = mutableMapOf<PrintJobId, Pair<String, Int>>()
    private val store by lazy { PrinterStore(applicationContext) }
    private val runner by lazy { PrintRunner(applicationContext) }
    private val history by lazy { PrintHistory(applicationContext) }
    private val analytics by lazy { Analytics(applicationContext) }

    override fun onDisconnected() { tokens.values.forEach { it.cancel() }; remoteJobs.clear(); super.onDisconnected() }
    override fun onDestroy() { tokens.values.forEach { it.cancel() }; remoteJobs.clear(); scope.cancel(); super.onDestroy() }

    override fun onCreatePrinterDiscoverySession(): PrinterDiscoverySession = object : PrinterDiscoverySession() {
        private val session = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + crashGuard)
        private var discovery: Job? = null
        private val published = mutableSetOf<PrinterId>()
        private val tracking = mutableMapOf<PrinterId, Job>()
        private var destroyed = false

        private fun observe() {
            if (discovery != null) return
            discovery = session.launch {
                store.flow.collect { saved ->
                    val ids = saved.map { generatePrinterId(it.endpoint.id) }.toSet()
                    val removed = published - ids
                    if (removed.isNotEmpty()) removePrinters(removed.toList())
                    published.clear(); published.addAll(ids)
                    addPrinters(saved.map { info(it, PrinterInfo.STATUS_IDLE) })
                }
            }
        }
        override fun onStartPrinterDiscovery(priority: MutableList<PrinterId>) { observe() }
        override fun onStopPrinterDiscovery() { discovery?.cancel(); discovery = null }
        override fun onValidatePrinters(ids: MutableList<PrinterId>) {
            session.launch { ids.forEach { runCatching { update(it) }.onFailure { e -> if (e is CancellationException) throw e } } }
        }
        private suspend fun update(id: PrinterId) {
            val printer = store.all().firstOrNull { generatePrinterId(it.endpoint.id) == id }
            if (printer == null) { if (!destroyed) removePrinters(listOf(id)); published.remove(id); return }
            val ports = printer.endpoint.transportOrder.mapNotNull {
                when (it) {
                    TransportKind.RAW_9100 -> printer.endpoint.rawPort; TransportKind.LPD -> printer.endpoint.lpdPort
                    TransportKind.IPP -> java.net.URI(printer.endpoint.ippUri!!).port.let { port -> if (port < 0) 631 else port }
                    TransportKind.USB, TransportKind.BLUETOOTH -> null
                }
            }.distinct()
            val up = when (printer.endpoint.transportOrder.first()) {
                TransportKind.USB -> UsbPrinters.find(applicationContext, printer.endpoint.host) != null
                TransportKind.BLUETOOTH -> BluetoothPrinters.hasPermission(applicationContext) // no cheap reachability check for SPP
                else -> withContext(Dispatchers.IO) { NetworkUtil.onPrinterNetwork(applicationContext, printer.endpoint.host) { PortProbe.probe(printer.endpoint.host, ports, 1200).any { it.open } } }
            }
            if (!destroyed) addPrinters(listOf(info(printer, if (up) PrinterInfo.STATUS_IDLE else PrinterInfo.STATUS_UNAVAILABLE)))
        }
        override fun onStartPrinterStateTracking(id: PrinterId) {
            tracking.remove(id)?.cancel()
            tracking[id] = session.launch { while (isActive) { runCatching { update(id) }.onFailure { if (it is CancellationException) throw it }; delay(15000) } }
        }
        override fun onStopPrinterStateTracking(id: PrinterId) { tracking.remove(id)?.cancel() }
        override fun onDestroy() { destroyed = true; session.cancel(); published.clear(); tracking.clear() }
    }

    private fun info(p: SavedPrinter, status: Int): PrinterInfo {
        val id = generatePrinterId(p.endpoint.id)
        val prof = p.profile
        val caps = PrinterCapabilitiesInfo.Builder(id).apply {
            // Advertised IPP sizes win; the profile's fixed list is only the fallback.
            val papers = p.endpoint.mediaSizes.takeIf { it.isNotEmpty() } ?: prof.papers.toList()
            papers.forEachIndexed { i, ps -> addMediaSize(media(ps), i == 0) }
            addResolution(PrintAttributes.Resolution("r${prof.rasterDpi}", "${prof.rasterDpi} dpi", prof.rasterDpi, prof.rasterDpi), true)
            val mil = prof.insetPx300 * 1000 / 300
            setMinMargins(PrintAttributes.Margins(mil, mil, mil, mil))
            if (prof.supportsColor) setColorModes(PrintAttributes.COLOR_MODE_MONOCHROME or PrintAttributes.COLOR_MODE_COLOR, PrintAttributes.COLOR_MODE_MONOCHROME)
            else setColorModes(PrintAttributes.COLOR_MODE_MONOCHROME, PrintAttributes.COLOR_MODE_MONOCHROME)
            val modes = if (prof.supportsDuplex) PrintAttributes.DUPLEX_MODE_NONE or PrintAttributes.DUPLEX_MODE_LONG_EDGE or PrintAttributes.DUPLEX_MODE_SHORT_EDGE else PrintAttributes.DUPLEX_MODE_NONE
            setDuplexModes(modes, PrintAttributes.DUPLEX_MODE_NONE)
        }.build()
        return PrinterInfo.Builder(id, p.endpoint.name, status).setCapabilities(caps).build()
    }

    private fun media(p: PaperSize): PrintAttributes.MediaSize = PrintAttributes.MediaSize(
        "uprint-${p.name}", p.name, (p.widthMm / 25.4 * 1000).toInt(), (p.heightMm / 25.4 * 1000).toInt())
    private fun paperOf(m: PrintAttributes.MediaSize?): PaperSize = PaperSize.entries.firstOrNull {
        m != null && kotlin.math.abs(it.widthMm / 25.4 * 1000 - minOf(m.widthMils, m.heightMils)) < 15 &&
            kotlin.math.abs(it.heightMm / 25.4 * 1000 - maxOf(m.widthMils, m.heightMils)) < 15
    } ?: PaperSize.A4

    private fun record(info: PrintJobInfo, printer: SavedPrinter?, ok: Boolean, msg: String, result: JobResult?, kind: ErrorKind? = null) {
        scope.launch {
            runCatching {
                history.add(HistoryEntry(System.currentTimeMillis(), printer?.endpoint?.name ?: "?", info.label, info.pages?.takeIf { r -> r.none { it.end == Int.MAX_VALUE } }?.sumOf { it.end - it.start + 1 } ?: 0,
                    info.copies, ok, msg, "system"))
                analytics.log("print_result", mapOf("source" to "system", "ok" to ok, "profile" to printer?.profileId,
                    "transport" to result?.transportUsed?.substringBefore(' '), "error" to (kind ?: result?.finalError?.kind)?.name, "copies" to info.copies))
            }
        }
    }

    override fun onRequestCancelPrintJob(job: PrintJob) {
        tokens[job.id]?.cancel() ?: job.cancel()
        val remote = remoteJobs.remove(job.id)
        if (remote != null) scope.launch {
            withContext(Dispatchers.IO) { runCatching { IppClient(remote.first).cancelJob(remote.second) } }
            job.setStatus("Cancelling locally; cancel request sent to the printer")
        } else job.setStatus("Cancelling; pages already received by printer may still print")
    }

    override fun onPrintJobQueued(job: PrintJob) {
        if (tokens.containsKey(job.id)) return
        val token = CancellationToken().also { tokens[job.id] = it }
        val jobInfo = job.info
        if (!job.start()) { tokens.remove(job.id); return }
        val pfd = job.document.data
        val documentPages = job.document.info.pageCount
        scope.launch {
            var copy: File? = null
            try {
                val target = store.all().firstOrNull { generatePrinterId(it.endpoint.id) == jobInfo.printerId }
                    ?: throw PrintException(ErrorKind.BAD_INPUT, "Printer was removed from PrintScan Pro")
                if (pfd == null) throw PrintException(ErrorKind.BAD_INPUT, "No document data")
                val paper = paperOf(jobInfo.attributes?.mediaSize)
                val result = withContext(Dispatchers.IO) {
                    token.throwIfCancelled()
                    val f = File.createTempFile("sys", ".pdf", cacheDir).also { copy = it }
                    val unhook = token.onCancel { runCatching { pfd.close() } }
                    try {
                        ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input -> f.outputStream().use { output ->
                            copyBounded(input, output, token)
                        } }
                    } finally { unhook() }
                    val (source, closer) = runner.openPdf(f, paper, target.profile.rasterDpi, nativeLayout = true)
                    closer.use {
                        val selected = selectPages(source, jobInfo.pages?.map { it.start..it.end }, documentPages)
                        runner.print(target, selected, PrintOptions(paper, jobInfo.copies,
                            when (jobInfo.attributes?.duplexMode) {
                                PrintAttributes.DUPLEX_MODE_LONG_EDGE -> Duplex.LONG_EDGE
                                PrintAttributes.DUPLEX_MODE_SHORT_EDGE -> Duplex.SHORT_EDGE
                                else -> Duplex.NONE
                            }, jobInfo.label,
                            color = if (jobInfo.attributes?.colorMode == PrintAttributes.COLOR_MODE_COLOR) ColorMode.COLOR else ColorMode.MONO), token, object : JobListener {
                            override fun onRendering(page: Int, total: Int) { scope.launch { job.setStatus("Rendering $page/$total"); job.setProgress(0.5f * page / total) } }
                            override fun onSending(bytes: Long, total: Long) { scope.launch { job.setStatus("Submitting; physical output unconfirmed"); job.setProgress(0.5f + 0.5f * bytes / total.coerceAtLeast(1)) } }
                        })
                    }
                }
                val remoteId = result.remoteJobId
                if (remoteId != null && target.endpoint.ippUri != null && target.endpoint.transportOrder.first() == TransportKind.IPP)
                    remoteJobs[job.id] = target.endpoint.ippUri!! to remoteId
                when {
                    token.isCancelled -> { job.cancel(); record(jobInfo, target, false, "Cancelled", null) }
                    result.success -> { job.setStatus("Submitted; physical output unconfirmed"); job.complete(); record(jobInfo, target, true, "Sent via ${result.transportUsed}", result) }
                    else -> { job.fail(result.finalError?.message ?: "Print failed"); record(jobInfo, target, false, result.finalError?.message ?: "Print failed", result) }
                }
            } catch (e: Exception) {
                if (token.isCancelled || e is CancellationException) job.cancel() else job.fail(e.message ?: "Print failed")
                if (e !is CancellationException) record(jobInfo, null, false, if (token.isCancelled) "Cancelled" else e.message ?: "Print failed", null, (e as? PrintException)?.kind)
            } finally { runCatching { pfd?.close() }; copy?.delete(); tokens.remove(job.id); remoteJobs.remove(job.id) }
        }
    }
}
