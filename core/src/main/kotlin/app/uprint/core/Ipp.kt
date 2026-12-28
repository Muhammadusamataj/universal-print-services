package app.uprint.core

import java.io.*
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger

/** Bounded IPP/1.1 codec, RFC 8010. Collections are retained as uninterpreted values. */
data class IppValue(val tag: Int, val bytes: ByteArray) {
    fun text() = bytes.toString(Charsets.UTF_8)
    fun integer(): Int? = if (bytes.size == 4) java.nio.ByteBuffer.wrap(bytes).int else null
}
data class IppResponse(val status: Int, val requestId: Int, val attributes: Map<String, List<IppValue>>) {
    fun strings(name: String) = attributes[name].orEmpty().map { it.text() }
    fun int(name: String): Int? = attributes[name]?.firstOrNull()?.integer()
}
/** A raw attribute value for requests (tag + encoded bytes); see [IppAttr.int] / [IppAttr.text]. */
data class IppAttr(val tag: Int, val name: String, val value: ByteArray) {
    companion object {
        fun int(tag: Int, name: String, v: Int) = IppAttr(tag, name, java.nio.ByteBuffer.allocate(4).putInt(v).array())
        fun text(tag: Int, name: String, v: String) = IppAttr(tag, name, v.toByteArray(Charsets.UTF_8))
    }
}
object IppCodec {
    fun request(operation: Int, id: Int, uri: String, extra: List<Triple<Int, String, String>> = emptyList(),
                operationRaw: List<IppAttr> = emptyList(), job: List<IppAttr> = emptyList()): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeByte(1); out.writeByte(1); out.writeShort(operation); out.writeInt(id); out.writeByte(1)
            fun raw(tag: Int, name: String, v: ByteArray) {
                val n = name.toByteArray(Charsets.UTF_8)
                require(n.size <= 65535 && v.size <= 65535)
                out.writeByte(tag); out.writeShort(n.size); out.write(n); out.writeShort(v.size); out.write(v)
            }
            fun attr(tag: Int, name: String, value: String) = raw(tag, name, value.toByteArray(Charsets.UTF_8))
            attr(0x47, "attributes-charset", "utf-8")
            attr(0x48, "attributes-natural-language", "en")
            attr(0x45, "printer-uri", uri)
            extra.forEach { (tag, name, value) -> attr(tag, name, value) }
            operationRaw.forEach { raw(it.tag, it.name, it.value) }
            if (job.isNotEmpty()) { out.writeByte(2); job.forEach { raw(it.tag, it.name, it.value) } } // job-attributes-tag
            out.writeByte(3)
        }
        return bytes.toByteArray()
    }
    fun response(bytes: ByteArray): IppResponse {
        require(bytes.size in 9..524288) { "Invalid IPP response size" }
        val input = DataInputStream(ByteArrayInputStream(bytes))
        require(input.readUnsignedByte() in 1..2) { "Invalid IPP version" }; input.readUnsignedByte()
        val status = input.readUnsignedShort(); val id = input.readInt()
        val attrs = linkedMapOf<String, MutableList<IppValue>>()
        var name = ""
        while (input.available() > 0) {
            val tag = input.readUnsignedByte()
            if (tag == 3) return IppResponse(status, id, attrs)
            if (tag < 0x10) { name = ""; continue }
            val size = input.readUnsignedShort()
            if (size > 0) name = ByteArray(size).also { input.readFully(it) }.toString(Charsets.UTF_8)
            require(name.isNotEmpty()) { "IPP continuation without name" }
            val value = ByteArray(input.readUnsignedShort()).also { input.readFully(it) }
            attrs.getOrPut(name) { mutableListOf() }.add(IppValue(tag, value))
        }
        throw IOException("IPP end-of-attributes missing")
    }
}

class IppClient(private val printerUri: String) {
    private val uri = URI(printerUri).also {
        require(it.scheme in listOf("ipp", "ipps") && !it.host.isNullOrBlank() && it.userInfo == null && it.fragment == null) { "Use ipp(s)://host:port/path without credentials" }
    }
    fun attributes(cancel: CancellationToken = CancellationToken()): IppResponse = exchange(0x000b, emptyList(), null, cancel, progress = {})

    fun print(file: File, language: PageLanguage, name: String, cancel: CancellationToken,
              dpi: Int = 300, color: Boolean = false, duplex: Duplex = Duplex.NONE,
              copies: Int = 1, progress: (Long) -> Unit): IppResponse {
        val attrs = attributes(cancel)
        val mime = language.mime
        fun refuse(msg: String): Nothing = throw PrintException(ErrorKind.BAD_INPUT, msg, delivery = DeliveryState.NOT_SENT)
        if (mime !in attrs.strings("document-format-supported")) refuse("Printer does not advertise $mime")
        if (language == PageLanguage.PWG_RASTER) {
            val type = if (color) "srgb_8" else "sgray_8"
            if (type !in attrs.strings("pwg-raster-document-type-supported")) refuse("PWG $type is not advertised")
            if (dpi !in IppCapabilities.pwgResolutions(attrs)) refuse("PWG $dpi dpi is not advertised; test the printer again")
        }
        val sides = when (duplex) { Duplex.NONE -> null; Duplex.LONG_EDGE -> "two-sided-long-edge"; Duplex.SHORT_EDGE -> "two-sided-short-edge" }
        if (sides != null && sides !in attrs.strings("sides-supported")) refuse("Printer does not advertise $sides")
        val job = buildList {
            if (sides != null) add(IppAttr.text(0x44, "sides", sides))
            val mode = if (color) "color" else "monochrome"
            if (mode in attrs.strings("print-color-mode-supported")) add(IppAttr.text(0x44, "print-color-mode", mode))
            if (language == PageLanguage.PDF && copies > 1) add(IppAttr.int(0x21, "copies", copies))
        }
        return exchange(2, listOf(Triple(0x42, "requesting-user-name", "uprint"), Triple(0x42, "job-name", name.take(100)),
            Triple(0x49, "document-format", mime)), file, cancel, progress, job)
    }

    /** Get-Job-Attributes: job-state (3 pending, 4 held, 5 processing, 6 stopped, 7 canceled, 8 aborted, 9 completed). */
    fun jobState(jobId: Int, cancel: CancellationToken = CancellationToken()): IppResponse =
        exchange(0x0009, listOf(Triple(0x42, "requesting-user-name", "uprint")), null, cancel, {}, operationRaw = listOf(IppAttr.int(0x21, "job-id", jobId)))

    /** Cancel-Job (RFC 3998, op 0x0006): asks the printer to stop a job we already submitted. */
    fun cancelJob(jobId: Int, cancel: CancellationToken = CancellationToken()): IppResponse =
        exchange(0x0006, listOf(Triple(0x42, "requesting-user-name", "uprint")), null, cancel, {}, operationRaw = listOf(IppAttr.int(0x21, "job-id", jobId)))

    private fun exchange(operation: Int, attrs: List<Triple<Int, String, String>>, file: File?, cancel: CancellationToken, progress: (Long) -> Unit,
                         job: List<IppAttr> = emptyList(), operationRaw: List<IppAttr> = emptyList()): IppResponse {
        val id = ids.incrementAndGet()
        val header = IppCodec.request(operation, id, printerUri, attrs, operationRaw, job)
        val url = URI(if (uri.scheme == "ipps") "https" else "http", null, uri.host, if (uri.port >= 0) uri.port else 631,
            uri.path.ifEmpty { "/ipp/print" }, uri.query, null).toURL()
        val connection = url.openConnection() as HttpURLConnection
        connection.connectTimeout = 5000; connection.readTimeout = 15000
        connection.instanceFollowRedirects = false
        connection.requestMethod = "POST"; connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/ipp")
        connection.setFixedLengthStreamingMode(header.size.toLong() + (file?.length() ?: 0))
        val unhook = cancel.onCancel { connection.disconnect() }
        val deadline = watchdog.schedule({ connection.disconnect() }, 120, java.util.concurrent.TimeUnit.SECONDS)
        var documentStarted = false
        try {
            cancel.throwIfCancelled()
            connection.outputStream.use { out ->
                out.write(header)
                if (file != null) file.inputStream().use { input ->
                    val buffer = ByteArray(32768); var sent = 0L
                    while (true) {
                        cancel.throwIfCancelled()
                        val n = input.read(buffer); if (n < 0) break
                        documentStarted = true
                        out.write(buffer, 0, n); sent += n; progress(sent)
                    }
                }
            }
            cancel.throwIfCancelled()
            if (connection.responseCode != 200) throw IOException("IPP HTTP ${connection.responseCode}; check URI/authentication")
            val bytes = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(4096)
                while (true) {
                    cancel.throwIfCancelled()
                    val n = input.read(buffer); if (n < 0) break
                    if (bytes.size() + n > 524288) throw IOException("IPP response exceeds 512 KB")
                    bytes.write(buffer, 0, n)
                }
            }
            val response = IppCodec.response(bytes.toByteArray())
            if (response.requestId != id) throw IOException("IPP response ID mismatch")
            if (response.status !in 0..0xff) throw PrintException(ErrorKind.PROTOCOL_REJECTED, "IPP status 0x${response.status.toString(16)}")
            cancel.throwIfCancelled()
            return response
        } catch (e: Exception) {
            if (cancel.isCancelled) throw PrintException(ErrorKind.CANCELLED, "Job cancelled; submitted pages may still print", e)
            val mapped = mapIo(e, "IPP")
            throw PrintException(mapped.kind, mapped.message ?: "IPP failed", e, if (documentStarted) DeliveryState.UNKNOWN else DeliveryState.NOT_SENT)
        } finally { deadline.cancel(false); unhook(); connection.disconnect() }
    }
    companion object {
        private val ids = AtomicInteger(0)
        private val watchdog = java.util.concurrent.ScheduledThreadPoolExecutor(1) { r -> Thread(r, "ipp-deadline").apply { isDaemon = true } }.apply { removeOnCancelPolicy = true }
    }
}
val PageLanguage.mime: String get() = when (this) {
    PageLanguage.PCL5_RASTER -> "application/vnd.hp-PCL"
    PageLanguage.POSTSCRIPT_RASTER -> "application/postscript"
    PageLanguage.PWG_RASTER -> "image/pwg-raster"
    PageLanguage.PDF -> "application/pdf"
    PageLanguage.ESC_POS_58, PageLanguage.ESC_POS_80 -> "application/octet-stream"
}
class IppTransport(private val uri: String, private val language: PageLanguage, private val dpi: Int = 300) : Transport {
    override val name = "IPP $uri"
    /** Per-job options, set by the engine before [send]. */
    var options: PrintOptions = PrintOptions()
    /** job-id returned by the printer, for status tracking. */
    var lastJobId: Int? = null; private set
    override fun send(job: File, jobName: String, cancel: CancellationToken, progress: (Long) -> Unit) {
        val r = IppClient(uri).print(job, language, jobName, cancel, dpi, options.color == ColorMode.COLOR, options.duplex, options.copies, progress)
        lastJobId = r.int("job-id")
    }
}

/** What an IPP printer says it can do, used to configure a saved printer. */
data class IppCapabilities(val pwg: Boolean, val pwgGray: Boolean, val pwgColor: Boolean, val dpi: Int?, val duplex: Boolean,
                           val sheetBack: String?, val postscript: Boolean, val pcl: Boolean, val model: String?,
                           val mediaSizes: List<PaperSize> = emptyList(),
                           /** printer-state: 3=idle, 4=processing, 5=stopped */
                           val printerState: Int? = null,
                           val printerStateReasons: List<String> = emptyList(),
                           /** True when the printer advertises direct `application/pdf` pass-through. */
                           val pdf: Boolean = false,
                           /** True when the printer advertises color output (IPP `color-supported`, `print-color-mode-supported`, or PWG `srgb_8`). */
                           val color: Boolean = false) {
    companion object {
        fun pwgResolutions(a: IppResponse): List<Int> = a.attributes["pwg-raster-document-resolution-supported"].orEmpty()
            .filter { it.tag == 0x32 && it.bytes.size == 9 }
            .mapNotNull { v -> java.nio.ByteBuffer.wrap(v.bytes).let { b -> val x = b.int; val y = b.int; val units = b.get().toInt(); if (x == y && units == 3) x else null } }

        private val IPP_TO_PAPER = mapOf(
            "iso_a4_210x297mm" to PaperSize.A4, "na_letter_8.5x11in" to PaperSize.LETTER,
            "na_legal_8.5x14in" to PaperSize.LEGAL, "iso_a3_297x420mm" to PaperSize.A3,
            "iso_a5_148x210mm" to PaperSize.A5, "jis_b5_182x257mm" to PaperSize.B5,
            "na_executive_7.25x10.5in" to PaperSize.EXECUTIVE)

        fun from(a: IppResponse): IppCapabilities {
            val formats = a.strings("document-format-supported").toSet()
            val types = a.strings("pwg-raster-document-type-supported").toSet()
            val dpi = pwgResolutions(a).filter { it in 150..600 }.minByOrNull { kotlin.math.abs(it - 300) * 2 + if (it < 300) 1 else 0 }
            val sides = a.strings("sides-supported")
            val back = a.strings("pwg-raster-document-sheet-back").firstOrNull()?.takeIf { it in PwgRasterEncoder.SHEET_BACK }
            val media = a.strings("media-supported").mapNotNull { IPP_TO_PAPER[it] }.distinct()
            val state = a.int("printer-state")
            val reasons = a.strings("printer-state-reasons").filter { it != "none" }
            val colorAttr = a.attributes["color-supported"]?.firstOrNull()?.bytes?.firstOrNull()?.toInt() == 1
            val colorMode = "color" in a.strings("print-color-mode-supported")
            val hasColor = colorAttr || colorMode || ("srgb_8" in types)
            return IppCapabilities(
                pwg = "image/pwg-raster" in formats && dpi != null,
                pwgGray = "sgray_8" in types, pwgColor = "srgb_8" in types, dpi = dpi,
                duplex = sides.any { it.startsWith("two-sided") } && ("application/pdf" in formats || "image/pwg-raster" !in formats || back != null),
                sheetBack = back,
                postscript = PageLanguage.POSTSCRIPT_RASTER.mime in formats, pcl = PageLanguage.PCL5_RASTER.mime in formats,
                model = a.strings("printer-make-and-model").firstOrNull(),
                mediaSizes = media, printerState = state, printerStateReasons = reasons,
                pdf = "application/pdf" in formats,
                color = hasColor)
        }
    }
}
