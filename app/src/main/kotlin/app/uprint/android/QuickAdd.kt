package app.uprint.android

import android.content.Context
import app.uprint.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.coroutines.resume

/** What a one-tap "add printer" ended with. */
sealed interface QuickAddResult {
    /** Saved and ready to print. */
    data class Added(val printer: SavedPrinter) : QuickAddResult
    /** The printer answered, but its language could not be confirmed: the user picks a driver in Advanced settings. */
    data class NeedsDetails(val host: String, val name: String, val model: String?, val usb: Boolean = false) : QuickAddResult
    /** Nothing usable answered. [message] is shown to the user. */
    data class Failed(val message: String) : QuickAddResult
}

/**
 * One-tap printer setup: finds how the printer can be reached (IPP, then RAW 9100 / LPD), identifies its model and
 * language, and saves it with the detected driver, duplex and colour. Nothing is guessed from the brand: when the
 * language cannot be confirmed the caller gets [QuickAddResult.NeedsDetails] instead of a printer that may print garbage.
 */
object QuickAdd {
    private val IPP_PATHS = listOf("/ipp/print", "/ipp", "/ipp/printer")

    private data class Detected(val endpoint: PrinterEndpoint, val model: String?, val profile: DriverProfile, val mode: String)

    /** Sets up a network printer at [host]. [ippPort] is the IPP port from discovery, if the printer announced IPP. */
    suspend fun network(ctx: Context, store: PrinterStore, host: String, name: String, ippPort: Int? = null): QuickAddResult {
        val r = withContext(Dispatchers.IO) {
            runCatching { NetworkUtil.onPrinterNetwork(ctx, host) { detectNetwork(ctx, host, name.trim(), ippPort ?: 631) } }
                .getOrElse { QuickAddResult.Failed(ctx.getString(R.string.quick_unreachable, host)) }
        }
        return if (r is Detected) QuickAddResult.Added(save(ctx, store, r)) else r as QuickAddResult
    }

    /**
     * Adds every printer in [printers] (one entry per printer, see onePerPrinter) one after another, as in an office with
     * several. [onProgress] gets the host being set up. Returns how many were added and the names that need a driver chosen.
     */
    suspend fun all(ctx: Context, store: PrinterStore, printers: List<Found>, onProgress: (String) -> Unit = {}): Pair<Int, List<String>> {
        var added = 0; val left = mutableListOf<String>()
        for (f in printers) {
            onProgress(f.host)
            if (runCatching { network(ctx, store, f.host, f.name, f.ippPort) }.getOrNull() is QuickAddResult.Added) added++ else left += f.name
        }
        return added to left
    }

    /** Sets up a USB printer: asks Android for access, reads its IEEE 1284 device ID and picks the driver from it. */
    suspend fun usb(ctx: Context, store: PrinterStore, d: UsbPrinters.Found): QuickAddResult {
        val granted = suspendCancellableCoroutine { c -> UsbPrinters.requestPermission(ctx, d.device) { if (c.isActive) c.resume(it) } }
        if (!granted) return QuickAddResult.Failed(ctx.getString(R.string.usb_denied))
        val id = withContext(Dispatchers.IO) { runCatching { UsbPrinters.deviceId(ctx, d.device) }.getOrNull() }
        val p = id?.detect()?.profile ?: return QuickAddResult.NeedsDetails(d.key, d.label, id?.makeAndModel, usb = true)
        val ep = PrinterEndpoint(id = "", name = id.makeAndModel ?: d.label, host = d.key, transportOrder = listOf(TransportKind.USB),
            profileId = p.id, forcedLanguage = p.languages.first())
        return QuickAddResult.Added(save(ctx, store, Detected(ep, id.makeAndModel, p, "USB")))
    }

    /** Blocking; returns a [Detected] or a [QuickAddResult]. */
    private fun detectNetwork(ctx: Context, host: String, name: String, ippPort: Int): Any {
        // Port 9100 is NOT probed with an empty connection: HP JetDirect treats one as a print job and refuses the next
        // connection for a while, so the PJL question right after it went unanswered. PJL itself tells us 9100 is open.
        val open = PortProbe.probe(host, listOf(ippPort, 515).distinct()).filter { it.open }.map { it.port }.toMutableSet()
        // IPP tells us everything (formats, duplex, colour, resolution), so it wins when the printer offers it.
        // IPv6 literals (fe80::…%wlan0) do not fit in an ipp:// URI without escaping; they fall back to RAW/LPD.
        if (ippPort in open && ':' !in host) ipp(host, ippPort, name)?.let { return it }
        var info = PjlProbe.identify(host, 9100)
        if (info == null) { Thread.sleep(1500); info = PjlProbe.identify(host, 9100, timeoutMs = 4000) }
        if (info != null || PortProbe.probe(host, listOf(9100)).first().open) open += 9100
        if (open.isEmpty()) return QuickAddResult.Failed(ctx.getString(R.string.quick_unreachable, host))
        if (9100 in open) {
            // The model from PJL, else the name the printer announced on the Wi-Fi (e.g. "HP LaserJet 3390 (2146D2)"),
            // matched only against known model profiles. A printer that answers PJL speaks HP's job language, where PCL5
            // is the common ground; without PJL or a known model we cannot tell.
            val known = DriverProfiles.all.firstOrNull { it.modelRegex != null && name.isNotBlank() && it.modelRegex!!.containsMatchIn(name) }
            val p = DriverRegistry().detect(info?.model).profile ?: known ?: if (info != null) DriverProfiles.GENERIC_PCL5 else null
            if (p == null || p.languages.first() == PageLanguage.PWG_RASTER) return QuickAddResult.NeedsDetails(host, name, info?.model)
            val order = if (515 in open) listOf(TransportKind.RAW_9100, TransportKind.LPD) else listOf(TransportKind.RAW_9100)
            val ep = PrinterEndpoint(id = "", name = name.ifBlank { info?.model ?: host }, host = host, transportOrder = order,
                profileId = p.id, forcedLanguage = p.languages.first())
            return Detected(ep, info?.model ?: known?.let { name }, p, if (515 in open) "RAW then LPD" else "RAW")
        }
        return QuickAddResult.NeedsDetails(host, name, null) // LPD only: it cannot tell us the printer's language
    }

    private fun ipp(host: String, port: Int, name: String): Detected? {
        for (path in IPP_PATHS) {
            val uri = "ipp://$host:$port$path"
            val caps = runCatching { IppCapabilities.from(IppClient(uri).attributes()) }.getOrNull() ?: continue
            val p = when {
                caps.pdf -> DriverProfiles.GENERIC_IPP_PDF
                caps.pwg && (caps.pwgGray || caps.pwgColor) -> DriverProfiles.GENERIC_PWG
                caps.postscript -> DriverProfiles.GENERIC_PS
                caps.pcl -> DriverProfiles.GENERIC_PCL5
                else -> null
            } ?: continue
            val isColor = when (p) {
                DriverProfiles.GENERIC_IPP_PDF, DriverProfiles.GENERIC_PS -> caps.color
                DriverProfiles.GENERIC_PWG -> caps.pwgColor
                else -> false
            }
            val escl = EsclClient.detect(host)
            val ep = PrinterEndpoint(id = "", name = name.ifBlank { caps.model ?: host }, host = host, transportOrder = listOf(TransportKind.IPP),
                profileId = p.id, forcedLanguage = p.languages.first(), ippUri = uri,
                duplex = caps.duplex, color = isColor, dpi = caps.dpi, sheetBack = caps.sheetBack,
                mediaSizes = caps.mediaSizes, esclUrl = escl)
            return Detected(ep, caps.model, p, "IPP")
        }
        return null
    }

    /** Saves [d]; a printer already saved at the same address is updated in place (same id and name), not added twice. */
    private suspend fun save(ctx: Context, store: PrinterStore, d: Detected): SavedPrinter {
        val existing = store.all().firstOrNull { it.endpoint.host == d.endpoint.host }
        val ep = d.endpoint.copy(id = existing?.endpoint?.id ?: UUID.randomUUID().toString(), name = existing?.endpoint?.name ?: d.endpoint.name)
        val saved = SavedPrinter(ep, d.model, d.profile.id)
        store.upsert(saved)
        Analytics(ctx).log(if (existing != null) "printer_edited" else "printer_added", mapOf("profile" to d.profile.id, "mode" to d.mode,
            "language" to ep.forcedLanguage?.name, "detected" to (d.model != null), "duplex" to ep.duplex, "color" to ep.color, "quick" to true))
        return saved
    }
}
