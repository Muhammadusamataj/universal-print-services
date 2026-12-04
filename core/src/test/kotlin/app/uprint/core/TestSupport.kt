package app.uprint.core

import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.net.Socket
import kotlin.random.Random

fun syntheticPage(w: Int, h: Int, dpi: Int, seed: Int): Mono1Page {
    val p = Mono1Page.blank(w, h, dpi); val r = Random(seed)
    // text-like stripes + noise block + solid block
    for (y in 0 until h) for (x in 0 until p.rowBytes) {
        val v = when { y in 100..140 -> 0xFF; y in 300..400 -> r.nextInt(256); (y / 16) % 2 == 0 && x > 10 && x < 100 -> 0xAA; else -> 0 }
        p.data[y * p.rowBytes + x] = v.toByte()
    }
    return p
}

class FakeSource(val pages: List<Mono1Page>) : PageSource {
    override val pageCount get() = pages.size
    override fun page(index: Int) = pages[index]
}

/** Parsed PCL raster stream: for each page the decoded rows. */
class ParsedPcl(val pages: List<List<ByteArray>>, val header: String, val tail: String, val widths: List<Int>, val heights: List<Int>)

fun parsePcl(bytes: ByteArray): ParsedPcl {
    var i = 0
    val pages = mutableListOf<MutableList<ByteArray>>(); val widths = mutableListOf<Int>(); val heights = mutableListOf<Int>()
    val header = StringBuilder(); var cur: MutableList<ByteArray>? = null
    var sawRaster = false; var tailStart = bytes.size
    while (i < bytes.size) {
        val b = bytes[i].toInt() and 0xFF
        if (b == 0x1B) {
            // parse ESC <param-char> <group-char> value <term>  (may be combined, we only emit single)
            val m = Regex("""^\u001B([&*%])([-0-9a-zA-Z]*?)(-?\d+)([A-Za-z])""").find(String(bytes, i, minOf(40, bytes.size - i), Charsets.ISO_8859_1))
            if (m == null) { if (i + 1 < bytes.size && bytes[i + 1] == 'E'.code.toByte()) { i += 2; if (sawRaster && cur == null) tailStart = i - 2; continue }; i++; continue }
            val grp = m.groupValues[1]; val sub = m.groupValues[2]; val v = m.groupValues[3].toInt(); val term = m.groupValues[4]
            i += m.value.length
            if (grp == "*" && sub == "b" && term == "W") {
                val row = bytes.copyOfRange(i, i + v); i += v
                cur!!.add(PackBits.decode(row))
            } else if (grp == "*" && sub == "r" && term == "A") { cur = mutableListOf(); pages += cur; sawRaster = true }
            else if (grp == "*" && sub == "r" && term == "S") widths += v
            else if (grp == "*" && sub == "r" && term == "T") heights += v
            else if (grp == "*" && sub == "r" && term == "C") cur = null
            else if (grp == "*" && sub == "b" && term == "M") { /* mode */ }
            else if (!sawRaster) header.append("ESC$grp$sub$v$term ")
            else {}
        } else if (b == 0x0C) { i++ }
        else { if (!sawRaster) header.append(b.toChar()); i++ }
    }
    return ParsedPcl(pages, header.toString(), String(bytes, maxOf(0, bytes.size - 80), minOf(80, bytes.size), Charsets.ISO_8859_1), widths, heights)
}

/** Simple mock raw-9100 printer: accepts one or more connections, stores bytes. */
class MockRawPrinter(val port: Int = 0, val readDelayMs: Long = 0, val neverRead: Boolean = false) : AutoCloseable {
    val server = ServerSocket(port)
    val received = ByteArrayOutputStream()
    @Volatile var connections = 0
    val thread = Thread {
        try { while (true) { val s = server.accept(); connections++; handle(s) } } catch (_: Exception) {}
    }.apply { isDaemon = true; start() }
    val boundPort get() = server.localPort
    private fun handle(s: Socket) { Thread {
        try { if (neverRead) { Thread.sleep(60_000) } else { val b = ByteArray(8192); while (true) { if (readDelayMs > 0) Thread.sleep(readDelayMs); val n = s.getInputStream().read(b); if (n < 0) break; synchronized(received) { received.write(b, 0, n) } } }
        } catch (_: Exception) {} finally { runCatching { s.close() } } }.apply { isDaemon = true; start() } }
    fun bytes(): ByteArray = synchronized(received) { received.toByteArray() }
    override fun close() { runCatching { server.close() } }
}
