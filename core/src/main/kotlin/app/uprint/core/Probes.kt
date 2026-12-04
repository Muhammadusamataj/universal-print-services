package app.uprint.core

import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.Executors

data class PortResult(val port: Int, val open: Boolean, val millis: Long, val error: String? = null)

/** TCP connect check. A printer that serves a web page is NOT automatically print-compatible; this checks the print ports specifically. */
object PortProbe {
    val PRINT_PORTS = listOf(9100, 515, 631, 80, 443)
    fun probe(host: String, ports: List<Int> = PRINT_PORTS, timeoutMs: Int = 1500): List<PortResult> {
        val pool = Executors.newFixedThreadPool(ports.size.coerceAtLeast(1))
        try {
            return pool.invokeAll(ports.map { p -> Callable {
                val t0 = System.nanoTime()
                try { Socket().use { it.connect(InetSocketAddress(host, p), timeoutMs) }; PortResult(p, true, (System.nanoTime() - t0) / 1_000_000) }
                catch (e: Exception) { PortResult(p, false, (System.nanoTime() - t0) / 1_000_000, e.javaClass.simpleName) }
            } }).map { it.get() }
        } finally { pool.shutdownNow() }
    }
}

data class PjlInfo(val model: String?, val statusCode: Int?, val online: Boolean?, val display: String?)

/** PJL INFO ID / INFO STATUS over port 9100 (HP Printer Job Language). Returns null if the printer does not answer PJL. */
object PjlProbe {
    private const val UEL = "\u001B%-12345X"
    fun identify(host: String, port: Int = 9100, timeoutMs: Int = 3000): PjlInfo? = try {
        Socket().use { s ->
            s.connect(InetSocketAddress(host, port), timeoutMs); s.soTimeout = timeoutMs
            s.getOutputStream().apply { write("$UEL@PJL\r\n@PJL INFO ID\r\n@PJL INFO STATUS\r\n$UEL".toByteArray(Charsets.ISO_8859_1)); flush() }
            val buf = StringBuilder(); val b = ByteArray(512)
            val t0 = System.currentTimeMillis()
            try {
                while (System.currentTimeMillis() - t0 < timeoutMs && buf.length < 16384) {
                    val n = s.getInputStream().read(b); if (n < 0) break
                    buf.append(String(b, 0, n, Charsets.ISO_8859_1))
                    if (buf.count { it == '\u000C' } >= 2) break
                }
            } catch (_: java.net.SocketTimeoutException) {}
            parse(buf.toString())
        }
    } catch (e: Exception) { null }

    fun parse(text: String): PjlInfo? {
        if (!text.contains("@PJL")) return null
        val model = Regex("""INFO ID\s*\r?\n\s*"([^"]*)"""").find(text)?.groupValues?.get(1)
        val code = Regex("""CODE=(\d+)""").find(text)?.groupValues?.get(1)?.toIntOrNull()
        val online = Regex("""ONLINE=(TRUE|FALSE)""").find(text)?.groupValues?.get(1)?.let { it == "TRUE" }
        val disp = Regex("""DISPLAY="([^"]*)"""").find(text)?.groupValues?.get(1)
        return PjlInfo(model, code, online, disp)
    }
}
