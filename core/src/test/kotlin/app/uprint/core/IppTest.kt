package app.uprint.core

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class IppTest {
    private fun response(id: Int, status: Int = 0, attrs: List<Triple<Int, String, ByteArray>> = emptyList()): ByteArray {
        val b = ByteArrayOutputStream()
        DataOutputStream(b).use { out ->
            out.writeByte(1); out.writeByte(1); out.writeShort(status); out.writeInt(id); out.writeByte(4)
            attrs.forEach { (tag, name, value) ->
                val n = name.toByteArray(); out.writeByte(tag); out.writeShort(n.size); out.write(n); out.writeShort(value.size); out.write(value)
            }
            out.writeByte(3)
        }
        return b.toByteArray()
    }
    @Test fun ippPrintJobUsesAdvertisedPwgAndStreamsDocumentOnce() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = mutableListOf<ByteArray>()
        val formats = listOf(Triple(0x49, "document-format-supported", "image/pwg-raster".toByteArray()),
            Triple(0x44, "pwg-raster-document-type-supported", "sgray_8".toByteArray()),
            Triple(0x32, "pwg-raster-document-resolution-supported", ByteBuffer.allocate(9).putInt(300).putInt(300).put(3).array()))
        server.createContext("/ipp/print") { exchange ->
            val request = exchange.requestBody.readBytes(); synchronized(requests) { requests += request }
            val header = ByteBuffer.wrap(request); header.short; val op = header.short.toInt(); val id = header.int
            val bytes = response(id, attrs = if (op == 11) formats else listOf(Triple(0x21, "job-id", ByteBuffer.allocate(4).putInt(42).array())))
            exchange.responseHeaders.add("Content-Type", "application/ipp")
            exchange.sendResponseHeaders(200, bytes.size.toLong()); exchange.responseBody.use { it.write(bytes) }; exchange.close()
        }
        server.start()
        val file = File.createTempFile("ipp", ".pwg").apply { writeBytes(ByteArray(100000) { (it % 251).toByte() }) }
        try {
            val uri = "ipp://127.0.0.1:${server.address.port}/ipp/print"
            val r = IppClient(uri).print(file, PageLanguage.PWG_RASTER, "test", CancellationToken()) {}
            assertEquals(42, r.attributes["job-id"]!!.first().integer())
            assertEquals(2, requests.size)
            val print = requests.last()
            assertArrayEquals(file.readBytes(), print.copyOfRange(print.size - file.length().toInt(), print.size))
            assertTrue(String(print.copyOfRange(0, print.size - file.length().toInt())).contains("image/pwg-raster"))
        } finally { server.stop(0); file.delete() }
    }
    @Test fun cancelJobSendsCancelOperationWithJobId() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var op = 0
        var body = ByteArray(0)
        server.createContext("/ipp/print") { exchange ->
            body = exchange.requestBody.readBytes()
            op = ByteBuffer.wrap(body).getShort(2).toInt()
            val id = ByteBuffer.wrap(body).getInt(4)
            val bytes = response(id)
            exchange.sendResponseHeaders(200, bytes.size.toLong()); exchange.responseBody.use { it.write(bytes) }; exchange.close()
        }
        server.start()
        try {
            val r = IppClient("ipp://127.0.0.1:${server.address.port}/ipp/print").cancelJob(42)
            assertEquals(0x0006, op)
            assertEquals(0, r.status)
            val text = String(body)
            assertTrue(text.contains("job-id")); assertTrue(text.contains("requesting-user-name"))
            assertTrue((0..body.size - 4).any { ByteBuffer.wrap(body, it, 4).int == 42 })
        } finally { server.stop(0) }
    }
    @Test fun unsupportedFormatStopsBeforePrintJob() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var requests = 0
        server.createContext("/") { exchange ->
            val request = exchange.requestBody.readBytes(); requests++
            val bytes = response(ByteBuffer.wrap(request).getInt(4))
            exchange.sendResponseHeaders(200, bytes.size.toLong()); exchange.responseBody.use { it.write(bytes) }; exchange.close()
        }
        server.start()
        val f = File.createTempFile("ipp", ".bin")
        try {
            val e = assertThrows(PrintException::class.java) { IppClient("ipp://127.0.0.1:${server.address.port}/").print(f, PageLanguage.POSTSCRIPT_RASTER, "x", CancellationToken()) {} }
            assertEquals(DeliveryState.NOT_SENT, e.delivery); assertEquals(ErrorKind.BAD_INPUT, e.kind); assertEquals(1, requests)
        } finally { server.stop(0); f.delete() }
    }
    @Test fun malformedAndTruncatedResponsesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { IppCodec.response(ByteArray(4)) }
        val valid = response(8, attrs = listOf(Triple(0x49, "document-format-supported", "application/postscript".toByteArray())))
        assertEquals(listOf("application/postscript"), IppCodec.response(valid).strings("document-format-supported"))
        assertThrows(Exception::class.java) { IppCodec.response(valid.copyOf(valid.size - 2)) }
    }
    @Test fun ippUrisRejectCredentialsAndOtherSchemes() {
        assertThrows(IllegalArgumentException::class.java) { IppClient("http://printer/") }
        assertThrows(IllegalArgumentException::class.java) { IppClient("ipps://user:pass@printer/ipp/print") }
    }
    @Test fun rejectedPrintResponseIsUncertainAndNotResent() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var prints = 0
        server.createContext("/") { exchange ->
            val request = exchange.requestBody.readBytes(); val op = ByteBuffer.wrap(request).getShort(2).toInt()
            if (op == 2) prints++
            val bytes = response(ByteBuffer.wrap(request).getInt(4), if (op == 2) 0x040b else 0,
                if (op == 11) listOf(Triple(0x49, "document-format-supported", "application/postscript".toByteArray())) else emptyList())
            exchange.sendResponseHeaders(200, bytes.size.toLong()); exchange.responseBody.use { it.write(bytes) }; exchange.close()
        }
        server.start()
        val dir = kotlin.io.path.createTempDirectory("ipp").toFile()
        try {
            val ep = PrinterEndpoint("id", "mock", "127.0.0.1", transportOrder = listOf(TransportKind.IPP, TransportKind.RAW_9100),
                forcedLanguage = PageLanguage.POSTSCRIPT_RASTER, ippUri = "ipp://127.0.0.1:${server.address.port}/")
            val r = PrintEngine(dir).print(ep, DriverProfiles.GENERIC_PS, FakeSource(listOf(Mono1Page.blank(16,16,300))), PrintOptions())
            assertFalse(r.success); assertEquals(1, prints); assertEquals(1, r.attempts.size); assertEquals(DeliveryState.UNKNOWN, r.finalError!!.delivery)
        } finally { server.stop(0); dir.deleteRecursively() }
    }
}
