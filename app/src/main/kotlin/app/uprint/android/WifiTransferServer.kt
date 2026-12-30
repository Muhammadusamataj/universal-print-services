package app.uprint.android

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Zero-cloud Local Wi-Fi PC Transfer server: lets any laptop or PC on the same Wi-Fi network open
 * `http://<phone-ip>:<port>`, enter the 4-digit PIN, browse/download/print scans directly in the
 * browser, and upload PDF files straight into `My scans`. Stops cleanly when the dialog closes.
 */
class WifiTransferServer internal constructor(
    private val scansDir: File,
    private val listScans: () -> List<SavedScan>,
    private val importUploadedPdf: (tmp: File, name: String) -> Unit,
    private val printerLabel: String? = null,
    private val onPrintBridge: ((file: File, jobName: String) -> Result<String>)? = null,
) : AutoCloseable {
    constructor(
        store: ScanStore,
        printerLabel: String? = null,
        onPrintBridge: ((file: File, jobName: String) -> Result<String>)? = null,
    ) : this(
        scansDir = store.dir,
        listScans = { store.list() },
        importUploadedPdf = { tmp, name -> store.importPdf(tmp, name, autoClean = true) },
        printerLabel = printerLabel,
        onPrintBridge = onPrintBridge,
    )
    val pin: String = (1000 + SecureRandom().nextInt(9000)).toString()
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var thread: Thread? = null

    val port: Int get() = serverSocket?.localPort ?: 0
    val url: String? get() = localWifiIp()?.let { ip -> if (port > 0) "http://$ip:$port" else null }

    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        return try {
            val sock = runCatching { ServerSocket(8088) }.getOrElse { ServerSocket(0) }
            serverSocket = sock
            thread = Thread({ acceptLoop(sock) }, "wifi-transfer").apply {
                isDaemon = true
                start()
            }
            true
        } catch (_: Throwable) {
            running.set(false)
            false
        }
    }

    override fun close() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        thread = null
    }

    private fun acceptLoop(sock: ServerSocket) {
        while (running.get()) {
            val client = try { sock.accept() } catch (_: Throwable) { break }
            Thread({
                client.use { handleClient(it) }
            }, "wifi-transfer-req").apply { isDaemon = true; start() }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.soTimeout = 15_000
        val input = BufferedInputStream(socket.getInputStream())
        val out = socket.getOutputStream()
        val requestLine = readAsciiLine(input) ?: return
        val parts = requestLine.split(' ')
        if (parts.size < 2) return
        val method = parts[0].uppercase()
        val fullTarget = parts[1]
        val qIdx = fullTarget.indexOf('?')
        val path = if (qIdx >= 0) fullTarget.substring(0, qIdx) else fullTarget
        val query = if (qIdx >= 0) fullTarget.substring(qIdx + 1) else null

        val headers = linkedMapOf<String, String>()
        while (true) {
            val line = readAsciiLine(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }
        }

        val suppliedPin = extractPin(query, headers["cookie"])
        if (suppliedPin != pin) {
            sendHtml(out, "200 OK", pinPage(wrongPin = !suppliedPin.isNullOrEmpty()))
            return
        }
        val setCookie = "Set-Cookie: psp_pin=$pin; Path=/; HttpOnly; SameSite=Lax\r\n"

        when {
            method == "GET" && path == "/" -> {
                val msg = extractQueryParam(query, "msg")?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
                sendHtml(out, "200 OK", dashboardPage(listScans(), statusMsg = msg), extraHeader = setCookie)
            }
            method == "GET" && path.startsWith("/file/") -> {
                val rawName = URLDecoder.decode(path.removePrefix("/file/"), "UTF-8")
                val safe = runCatching { SyncEngine.safeFileName(rawName) }.getOrNull()
                if (safe == null) {
                    sendText(out, "400 Bad Request", "Invalid filename")
                    return
                }
                val file = File(scansDir, safe)
                if (!file.isFile || file.canonicalFile.parentFile != scansDir.canonicalFile) {
                    sendText(out, "404 Not Found", "Not found")
                    return
                }
                val header = buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: application/pdf\r\n")
                    append("Content-Length: ${file.length()}\r\n")
                    append("Content-Disposition: inline; filename=\"${safe.replace("\"", "_")}\"\r\n")
                    append(setCookie)
                    append("Connection: close\r\n\r\n")
                }
                out.write(header.toByteArray(Charsets.US_ASCII))
                file.inputStream().buffered().use { it.copyTo(out) }
                out.flush()
            }
            method == "POST" && path == "/upload" -> {
                val contentType = headers["content-type"].orEmpty()
                val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                if (contentLength <= 0 || contentLength > MAX_UPLOAD_BYTES) {
                    sendText(out, "413 Payload Too Large", "Max upload size is 50 MB")
                    return
                }
                val bMatch = BOUNDARY_RE.find(contentType)
                val boundary = bMatch?.groupValues?.get(1)?.trim('"')
                if (boundary.isNullOrEmpty()) {
                    sendText(out, "400 Bad Request", "Missing multipart boundary")
                    return
                }
                val body = readExact(input, contentLength)
                val parsed = parseMultipartFile(body, boundary)
                if (parsed == null) {
                    sendText(out, "400 Bad Request", "No PDF file found in upload")
                    return
                }
                val (rawName, bytes) = parsed
                val cleanName = rawName.substringAfterLast('/').substringAfterLast('\\')
                    .removeSuffix(".pdf").removeSuffix(".PDF")
                    .replace(Regex("""[\\/:*?"<>|\n\r]"""), "_")
                    .trim()
                    .take(60)
                    .ifBlank { "Uploaded" }
                val tmp = File(scansDir.parentFile ?: scansDir, "wifi-upload-${System.currentTimeMillis()}.pdf")
                try {
                    tmp.writeBytes(bytes)
                    importUploadedPdf(tmp, cleanName)
                } finally {
                    tmp.delete()
                }
                val redirect = "HTTP/1.1 303 See Other\r\nLocation: /?pin=$pin\r\n${setCookie}Content-Length: 0\r\nConnection: close\r\n\r\n"
                out.write(redirect.toByteArray(Charsets.US_ASCII))
                out.flush()
            }
            method == "POST" && path == "/upload-print" -> {
                val bridge = onPrintBridge
                if (bridge == null) {
                    sendText(out, "400 Bad Request", "No printer configured on phone")
                    return
                }
                val contentType = headers["content-type"].orEmpty()
                val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                if (contentLength <= 0 || contentLength > MAX_UPLOAD_BYTES) {
                    sendText(out, "413 Payload Too Large", "Max upload size is 50 MB")
                    return
                }
                val boundary = BOUNDARY_RE.find(contentType)?.groupValues?.get(1)?.trim('"')
                if (boundary.isNullOrEmpty()) {
                    sendText(out, "400 Bad Request", "Missing multipart boundary")
                    return
                }
                val body = readExact(input, contentLength)
                val parsed = parseMultipartFile(body, boundary)
                if (parsed == null) {
                    sendText(out, "400 Bad Request", "No file found in upload")
                    return
                }
                val (rawName, bytes) = parsed
                val base = rawName.substringAfterLast('/').substringAfterLast('\\')
                val ext = base.substringAfterLast('.', "pdf").lowercase()
                    .takeIf { it in setOf("pdf", "jpg", "jpeg", "png", "webp") } ?: "pdf"
                val cleanName = base.substringBeforeLast('.')
                    .replace(Regex("""[\\/:*?"<>|\n\r]"""), "_")
                    .trim()
                    .take(60)
                    .ifBlank { "BridgePrint" }
                val tmp = File(scansDir.parentFile ?: scansDir, "wifi-bridge-${System.currentTimeMillis()}.$ext")
                val msg = try {
                    tmp.writeBytes(bytes)
                    bridge(tmp, cleanName).fold(
                        { it },
                        { "Print failed: ${it.message ?: it.javaClass.simpleName}" },
                    )
                } finally {
                    tmp.delete()
                }
                val encMsg = URLEncoder.encode(msg, "UTF-8")
                val redirect = "HTTP/1.1 303 See Other\r\nLocation: /?pin=$pin&msg=$encMsg\r\n${setCookie}Content-Length: 0\r\nConnection: close\r\n\r\n"
                out.write(redirect.toByteArray(Charsets.US_ASCII))
                out.flush()
            }
            method == "POST" && path == "/print-scan" -> {
                val bridge = onPrintBridge
                if (bridge == null) {
                    sendText(out, "400 Bad Request", "No printer configured on phone")
                    return
                }
                val rawName = extractQueryParam(query, "name")?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
                val safe = rawName?.let { runCatching { SyncEngine.safeFileName(it) }.getOrNull() }
                val file = safe?.let { File(scansDir, it) }
                if (file == null || !file.isFile || file.canonicalFile.parentFile != scansDir.canonicalFile) {
                    sendText(out, "404 Not Found", "Scan not found")
                    return
                }
                val msg = bridge(file, file.nameWithoutExtension).fold(
                    { it },
                    { "Print failed: ${it.message ?: it.javaClass.simpleName}" },
                )
                val encMsg = URLEncoder.encode(msg, "UTF-8")
                val redirect = "HTTP/1.1 303 See Other\r\nLocation: /?pin=$pin&msg=$encMsg\r\n${setCookie}Content-Length: 0\r\nConnection: close\r\n\r\n"
                out.write(redirect.toByteArray(Charsets.US_ASCII))
                out.flush()
            }
            else -> sendText(out, "404 Not Found", "Not found")
        }
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream(128)
        while (true) {
            val b = input.read()
            if (b == -1) return if (buf.size() == 0) null else buf.toString("ISO-8859-1")
            if (b == '\n'.code) break
            if (b != '\r'.code && buf.size() < 8192) buf.write(b)
        }
        return buf.toString("ISO-8859-1")
    }

    private fun readExact(input: BufferedInputStream, length: Int): ByteArray {
        val out = ByteArray(length)
        var off = 0
        while (off < length) {
            val n = input.read(out, off, length - off)
            if (n <= 0) break
            off += n
        }
        return if (off == length) out else out.copyOf(off)
    }

    private fun sendHtml(out: OutputStream, status: String, html: String, extraHeader: String = "") {
        val body = html.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\n${extraHeader}Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(body)
        out.flush()
    }

    private fun sendText(out: OutputStream, status: String, text: String) {
        val body = text.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 $status\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(body)
        out.flush()
    }

    private fun pinPage(wrongPin: Boolean): String = """<!doctype html>
<html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>PrintScan Pro Wi-Fi Transfer</title>
<style>body{font-family:system-ui,sans-serif;background:#0f172a;color:#f8fafc;display:flex;align-items:center;justify-content:center;min-height:100vh;margin:0}
.card{background:#1e293b;padding:28px;border-radius:16px;max-width:340px;width:90%;text-align:center}
input{width:100%;box-sizing:border-box;padding:12px;font-size:20px;letter-spacing:6px;text-align:center;border-radius:10px;border:1px solid #475569;background:#0f172a;color:#fff;margin:14px 0}
button{width:100%;padding:12px;border:none;border-radius:10px;background:#2563eb;color:#fff;font-size:16px;font-weight:600;cursor:pointer}
.err{color:#f87171;font-size:14px}</style></head>
<body><form class="card" method="get" action="/">
<h2>PrintScan Pro</h2><p>Enter the 4-digit PIN shown on your phone</p>
${if (wrongPin) "<p class=\"err\">Incorrect PIN — try again</p>" else ""}
<input name="pin" maxlength="4" inputmode="numeric" autofocus placeholder="0000" required>
<button type="submit">Unlock</button></form></body></html>"""

    private fun dashboardPage(scans: List<SavedScan>, statusMsg: String? = null): String {
        val bridgeEnabled = onPrintBridge != null && !printerLabel.isNullOrBlank()
        val safePrinter = printerLabel?.let { DocxExporter.escapeXml(it) }.orEmpty()
        val banner = if (!statusMsg.isNullOrBlank()) {
            """<div class="card" style="border:1px solid #38bdf8;background:#0c4a6e"><strong>${DocxExporter.escapeXml(statusMsg)}</strong></div>"""
        } else ""
        val bridgeCard = if (bridgeEnabled) {
            """<div class="card"><h3 style="margin-top:0">Wireless Print Bridge — $safePrinter</h3>
<p class="sub" style="margin-bottom:10px">Upload any PDF or photo from this computer to print straight on your phone's printer (USB, Bluetooth 58/80mm, or Wi-Fi) — no PC driver needed.</p>
<form method="post" action="/upload-print?pin=$pin" enctype="multipart/form-data">
<input type="file" name="file" accept="application/pdf,image/*,.pdf,.jpg,.jpeg,.png" required>
<button class="btn" type="submit">Upload &amp; Print</button></form></div>"""
        } else ""
        val rows = if (scans.isEmpty()) {
            "<p style='color:#94a3b8'>No scans yet on this phone.</p>"
        } else {
            scans.joinToString("") { s ->
                val enc = URLEncoder.encode(s.file.name, "UTF-8").replace("+", "%20")
                val safeTitle = DocxExporter.escapeXml(s.name)
                val printBtn = if (bridgeEnabled) {
                    """<form method="post" action="/print-scan?name=$enc&amp;pin=$pin" style="margin:0"><button class="btn" type="submit">Print</button></form>"""
                } else ""
                """<div class="row"><div><div class="name">$safeTitle</div><div class="meta">${s.pages} page(s) • ${sizeLabel(s.sizeBytes)}</div></div>
<div class="actions">$printBtn<a class="btn sec" href="/file/$enc" target="_blank">Open</a><a class="btn sec" href="/file/$enc" download>Download</a></div></div>"""
            }
        }
        return """<!doctype html>
<html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>PrintScan Pro — My Scans</title>
<style>body{font-family:system-ui,sans-serif;background:#0f172a;color:#f8fafc;margin:0;padding:24px}
.wrap{max-width:760px;margin:0 auto}h1{margin:0 0 6px}p.sub{color:#94a3b8;margin:0 0 20px}
.card{background:#1e293b;border-radius:14px;padding:16px;margin-bottom:16px}
.row{display:flex;justify-content:space-between;align-items:center;gap:12px;padding:12px 0;border-bottom:1px solid #334155}
.row:last-child{border-bottom:none}.name{font-weight:600}.meta{font-size:13px;color:#94a3b8}
.actions{display:flex;gap:8px;flex-wrap:wrap;align-items:center}.btn{background:#2563eb;color:#fff;text-decoration:none;padding:8px 12px;border-radius:8px;font-size:13px;border:none;cursor:pointer}
.btn.sec{background:#334155}input[type=file]{color:#cbd5e1}</style></head>
<body><div class="wrap"><h1>PrintScan Pro</h1><p class="sub">Local Wi-Fi transfer — nothing leaves your network.</p>
$banner$bridgeCard
<div class="card"><h3 style="margin-top:0">Upload PDF to My scans</h3>
<form method="post" action="/upload?pin=$pin" enctype="multipart/form-data">
<input type="file" name="file" accept="application/pdf,.pdf" required>
<button class="btn" type="submit">Upload</button></form></div>
<div class="card"><h3 style="margin-top:0">My scans (${scans.size})</h3>$rows</div></div></body></html>"""
    }

    companion object {
        private const val MAX_UPLOAD_BYTES = 50 * 1024 * 1024
        private val BOUNDARY_RE = Regex("""boundary=([^;]+)""", RegexOption.IGNORE_CASE)
        private val FILENAME_RE = Regex("""filename="([^"]+)"""", RegexOption.IGNORE_CASE)

        /** First active non-loopback IPv4 address (e.g. `192.168.1.12`) on Wi-Fi/LAN. */
        internal fun localWifiIp(): String? = runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return null
            val candidates = mutableListOf<String>()
            while (ifaces.hasMoreElements()) {
                val nif = ifaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val a = addrs.nextElement()
                    if (a is Inet4Address && !a.isLoopbackAddress) {
                        val ip = a.hostAddress ?: continue
                        if (a.isSiteLocalAddress) return ip
                        candidates += ip
                    }
                }
            }
            candidates.firstOrNull()
        }.getOrNull()

        internal fun extractQueryParam(query: String?, key: String): String? {
            query?.split('&')?.forEach { pair ->
                val eq = pair.indexOf('=')
                if (eq > 0 && pair.substring(0, eq) == key) {
                    return pair.substring(eq + 1).trim().takeIf { it.isNotEmpty() }
                }
            }
            return null
        }

        internal fun extractPin(query: String?, cookieHeader: String?): String? {
            extractQueryParam(query, "pin")?.let { return it }
            cookieHeader?.split(';')?.forEach { pair ->
                val eq = pair.indexOf('=')
                if (eq > 0 && pair.substring(0, eq).trim() == "psp_pin") {
                    return pair.substring(eq + 1).trim().takeIf { it.isNotEmpty() }
                }
            }
            return null
        }

        /** Extracts `(filename, fileBytes)` from a simple single-file `multipart/form-data` body. */
        internal fun parseMultipartFile(body: ByteArray, boundary: String): Pair<String, ByteArray>? {
            val delim = "--$boundary".toByteArray(Charsets.ISO_8859_1)
            val headerEnd = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
            var pos = indexOfBytes(body, delim, 0)
            while (pos >= 0) {
                val partStart = pos + delim.size
                if (partStart + 1 < body.size && body[partStart] == '-'.code.toByte() && body[partStart + 1] == '-'.code.toByte()) break
                val dataStart = if (partStart + 1 < body.size && body[partStart] == '\r'.code.toByte() && body[partStart + 1] == '\n'.code.toByte()) {
                    partStart + 2
                } else partStart
                val hEnd = indexOfBytes(body, headerEnd, dataStart)
                if (hEnd < 0) break
                val headerText = String(body, dataStart, hEnd - dataStart, Charsets.UTF_8)
                val nextDelim = indexOfBytes(body, delim, hEnd + 4)
                if (nextDelim < 0) break
                var contentEnd = nextDelim
                if (contentEnd >= 2 && body[contentEnd - 2] == '\r'.code.toByte() && body[contentEnd - 1] == '\n'.code.toByte()) {
                    contentEnd -= 2
                }
                val fileMatch = FILENAME_RE.find(headerText)
                if (fileMatch != null) {
                    val fileName = fileMatch.groupValues[1]
                    val bytes = body.copyOfRange(hEnd + 4, contentEnd.coerceAtLeast(hEnd + 4))
                    return fileName to bytes
                }
                pos = nextDelim
            }
            return null
        }

        private fun indexOfBytes(haystack: ByteArray, needle: ByteArray, start: Int): Int {
            if (needle.isEmpty() || start < 0 || haystack.size < needle.size) return -1
            val limit = haystack.size - needle.size
            outer@ for (i in start..limit) {
                for (j in needle.indices) {
                    if (haystack[i + j] != needle[j]) continue@outer
                }
                return i
            }
            return -1
        }
    }
}
