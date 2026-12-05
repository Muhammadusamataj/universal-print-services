package app.uprint.core

/** What the printer itself reports. RAW/LPD give no per-job answer, so we ask the printer (PJL or IPP) instead. */
data class PrinterStatus(val state: State, val message: String) {
    enum class State { READY, PRINTING, WARNING, ERROR, OFFLINE, UNKNOWN }
}

/** Progress of one IPP job, from Get-Job-Attributes. */
data class JobProgress(val state: State, val reasons: List<String>) {
    enum class State { PENDING, PRINTING, COMPLETED, CANCELED, ABORTED, STOPPED, UNKNOWN }
    val finished get() = state == State.COMPLETED || state == State.CANCELED || state == State.ABORTED
}

object StatusProbe {
    /** PJL INFO STATUS on port 9100 (RAW printers that speak PJL, e.g. HP LaserJet). */
    fun pjl(host: String, port: Int = 9100, timeoutMs: Int = 3000): PrinterStatus {
        val info = PjlProbe.identify(host, port, timeoutMs) ?: return PrinterStatus(PrinterStatus.State.UNKNOWN, "Printer does not report status (no PJL answer)")
        return fromPjl(info.statusCode, info.online, info.display)
    }

    /**
     * PJL status code ranges (HP PJL Technical Reference, "Status Codes"):
     * 10xxx informational, 11xxx background paper loading, 30xxx auto-continuable, 32xxx PJL file system,
     * 35xxx potential operator intervention, 40xxx operator intervention required, 41xxx load paper, 42xxx paper jam,
     * 43xxx optional paper handling, 44xxx LJ4000-series jam, 50xxx hardware errors.
     */
    fun fromPjl(code: Int?, online: Boolean?, display: String?): PrinterStatus {
        val text = display?.trim()?.takeIf { it.isNotEmpty() }
        if (code == null) return PrinterStatus(if (online == false) PrinterStatus.State.OFFLINE else PrinterStatus.State.UNKNOWN, text ?: "Status unknown")
        val state = when (code) {
            10001, 10002 -> if (online == false) PrinterStatus.State.OFFLINE else PrinterStatus.State.READY
            10023, 10024 -> PrinterStatus.State.PRINTING          // printing / processing job
            in 10000..10999 -> PrinterStatus.State.READY          // warming up, power save, self test...
            in 11000..11999, in 30000..35999 -> PrinterStatus.State.WARNING
            in 40000..44999, in 50000..59999 -> PrinterStatus.State.ERROR
            else -> PrinterStatus.State.UNKNOWN
        }
        val fallback = when (code / 1000) {
            41 -> "Load paper"; 42, 44 -> "Paper jam"; 40 -> "Printer needs attention"; 50, 51, 52, 53, 54, 55, 56, 57, 58, 59 -> "Printer hardware error"
            else -> "Status $code"
        }
        return PrinterStatus(state, text ?: fallback)
    }

    /** IPP printer-state + printer-state-reasons. */
    fun fromIpp(a: IppResponse): PrinterStatus {
        val reasons = a.strings("printer-state-reasons").filter { it != "none" }
        val message = a.strings("printer-state-message").firstOrNull()?.takeIf { it.isNotBlank() }
        val errors = reasons.filter { it.endsWith("-error") || !(it.endsWith("-report") || it.endsWith("-warning")) }
        val state = when {
            errors.any { r -> listOf("media-empty", "media-jam", "door-open", "cover-open", "toner-empty", "marker-supply-empty", "media-needed", "paused", "offline").any { r.startsWith(it) } } -> PrinterStatus.State.ERROR
            a.int("printer-state") == 5 -> PrinterStatus.State.ERROR
            a.int("printer-state") == 4 -> PrinterStatus.State.PRINTING
            reasons.isNotEmpty() -> PrinterStatus.State.WARNING
            a.int("printer-state") == 3 -> PrinterStatus.State.READY
            else -> PrinterStatus.State.UNKNOWN
        }
        return PrinterStatus(state, message ?: reasons.joinToString().ifEmpty { if (state == PrinterStatus.State.READY) "Ready" else "Status unknown" })
    }

    fun jobFromIpp(a: IppResponse): JobProgress = JobProgress(when (a.int("job-state")) {
        3, 4 -> JobProgress.State.PENDING; 5 -> JobProgress.State.PRINTING; 6 -> JobProgress.State.STOPPED
        7 -> JobProgress.State.CANCELED; 8 -> JobProgress.State.ABORTED; 9 -> JobProgress.State.COMPLETED
        else -> JobProgress.State.UNKNOWN
    }, a.strings("job-state-reasons").filter { it != "none" })
}

/** IEEE 1284 device ID (USB printers): "MFG:HP;MDL:LaserJet 3390;CMD:PJL,PCL,POSTSCRIPT;". */
data class DeviceId(val manufacturer: String?, val model: String?, val commands: List<String>) {
    val makeAndModel get() = listOfNotNull(manufacturer, model).joinToString(" ").ifBlank { null }

    /** Picks a supported language from the advertised command set; never guesses from the brand. */
    fun detect(): DriverRegistry.Detection {
        val cmds = commands.map { it.uppercase() }
        val known = DriverProfiles.all.firstOrNull { it.modelRegex != null && makeAndModel != null && it.modelRegex.containsMatchIn(makeAndModel!!) }
        if (known != null) return DriverRegistry.Detection(known, "Known model profile (USB device ID)")
        if (cmds.any { it == "POSTSCRIPT" || it == "PS" || it.startsWith("POSTSCRIPT") || it == "BR-SCRIPT3" || it == "KPDL" })
            return DriverRegistry.Detection(DriverProfiles.GENERIC_PS, "USB device ID lists PostScript")
        if (cmds.any { it == "PCL" || it == "PCL5" || it == "PCL5E" || it == "PCL5C" })
            return DriverRegistry.Detection(DriverProfiles.GENERIC_PCL5, "USB device ID lists PCL")
        return DriverRegistry.Detection(null, "USB device ID lists no supported language (${commands.joinToString()})")
    }

    companion object {
        fun parse(id: String): DeviceId {
            val map = id.split(';').mapNotNull { part -> part.split(':', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim().uppercase() to it[1].trim() } }.toMap()
            fun get(vararg k: String) = k.firstNotNullOfOrNull { map[it] }?.takeIf { it.isNotBlank() }
            return DeviceId(get("MFG", "MANUFACTURER"), get("MDL", "MODEL"),
                get("CMD", "COMMAND SET")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty())
        }
    }
}
