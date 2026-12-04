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
}
object IppCodec {
    fun request(operation: Int, id: Int, uri: String, extra: List<Triple<Int, String, String>> = emptyList()): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeByte(1); out.writeByte(1); out.writeShort(operation); out.writeInt(id); out.writeByte(1)
            fun attr(tag: Int, name: String, value: String) {
                val n = name.toByteArray(Charsets.UTF_8); val v = value.toByteArray(Charsets.UTF_8)
                require(n.size <= 65535 && v.size <= 65535)
                out.writeByte(tag); out.writeShort(n.size); out.write(n); out.writeShort(v.size); out.write(v)
            }
            attr(0x47, "attributes-charset", "utf-8")
            attr(0x48, "attributes-natural-language", "en")
            attr(0x45, "printer-uri", uri)
            extra.forEach { (tag, name, value) -> attr(tag, name, value) }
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
    fun attributes(cancel: CancellationToken = CancellationToken()): IppResponse = exchange(0x000b, emptyList(), null, cancel) {}

    fun print(file: File, language: PageLanguage, name: String, cancel: CancellationToken, progress: (Long) -> Unit): IppResponse {
        val attrs = attributes(cancel)
        val mime = language.mime
        if (mime !in attrs.strings("document-format-supported")) throw PrintException(ErrorKind.BAD_INPUT, "Printer does not advertise $mime", delivery = DeliveryState.NOT_SENT)
        if (language == PageLanguage.PWG_RASTER) {
            if ("sgray_8" !in attrs.strings("pwg-raster-document-type-supported")) throw PrintException(ErrorKind.BAD_INPUT, "PWG sgray_8 is not advertised", delivery = DeliveryState.NOT_SENT)
            val resolutions = attrs.attributes["pwg-raster-document-resolution-supported"].orEmpty()
            if (resolutions.none { v -> v.tag == 0x32 && v.bytes.size == 9 && java.nio.ByteBuffer.wrap(v.bytes).let { it.int == 300 && it.int == 300 && it.get().toInt() == 3 } })
                throw PrintException(ErrorKind.BAD_INPUT, "PWG 300 dpi is not advertised; choose a supported driver", delivery = DeliveryState.NOT_SENT)
        }
        return exchange(2, listOf(Triple(0x42, "requesting-user-name", "uprint"), Triple(0x42, "job-name", name.take(100)),
            Triple(0x49, "document-format", mime)), file, cancel, progress)
    }

    private fun exchange(operation: Int, attrs: List<Triple<Int, String, String>>, file: File?, cancel: CancellationToken, progress: (Long) -> Unit): IppResponse {
        val id = ids.incrementAndGet()
        val header = IppCodec.request(operation, id, printerUri, attrs)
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
}
class IppTransport(private val uri: String, private val language: PageLanguage) : Transport {
    override val name = "IPP $uri"
    override fun send(job: File, jobName: String, cancel: CancellationToken, progress: (Long) -> Unit) {
        IppClient(uri).print(job, language, jobName, cancel, progress)
    }
}
