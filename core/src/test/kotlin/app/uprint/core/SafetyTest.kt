package app.uprint.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class SafetyTest {
    private val profile = DriverProfiles.GENERIC_PCL5
    private val source = FakeSource(listOf(Mono1Page.blank(256, 256, 300)))
    private val endpoint = PrinterEndpoint("test", "test", "127.0.0.1")

    @Test fun uncertainWriteNeverRetriesOrFallsBackEvenWithoutProgress() {
        val calls = AtomicInteger()
        val dir = kotlin.io.path.createTempDirectory("safety").toFile()
        try {
            val engine = PrintEngine(dir) { _, _ -> object : Transport {
                override val name = "failed write"
                override fun send(job: File, jobName: String, cancel: CancellationToken, progress: (Long) -> Unit) {
                    calls.incrementAndGet()
                    // A write can fail before progress is reported and still deliver a prefix.
                    throw PrintException(ErrorKind.IO, "connection reset")
                }
            } }
            val result = engine.print(endpoint, profile, source, PrintOptions())
            assertFalse(result.success); assertEquals(1, calls.get()); assertEquals(1, result.attempts.size)
            assertTrue(result.finalError!!.message!!.contains("Delivery uncertain")); assertEquals(0, dir.listFiles()!!.size)
        } finally { dir.deleteRecursively() }
    }
    @Test fun provenPreSubmissionFailureAllowsOnlyNextTransport() {
        val kinds = mutableListOf<TransportKind>()
        val dir = kotlin.io.path.createTempDirectory("safety").toFile()
        try {
            val engine = PrintEngine(dir) { _, kind -> object : Transport {
                override val name = kind.name
                override fun send(job: File, jobName: String, cancel: CancellationToken, progress: (Long) -> Unit) {
                    kinds += kind
                    if (kind == TransportKind.RAW_9100) throw PrintException(ErrorKind.TIMEOUT, "connect timeout", delivery = DeliveryState.NOT_SENT)
                }
            } }
            assertTrue(engine.print(endpoint, profile, source, PrintOptions()).success)
            assertEquals(listOf(TransportKind.RAW_9100, TransportKind.LPD), kinds)
        } finally { dir.deleteRecursively() }
    }
    @Test fun lpdLostFinalAcknowledgementIsUncertain() {
        ServerSocket(0).use { server ->
            val done = CountDownLatch(1)
            Thread {
                try { server.accept().use { socket ->
                    socket.soTimeout = 3000
                    val input = socket.getInputStream(); val out = socket.getOutputStream()
                    fun line(): String { val b = StringBuilder(); while (true) { val c = input.read(); check(c >= 0); if (c == 10) return b.toString(); b.append(c.toChar()) } }
                    fun ack() { out.write(0); out.flush() }
                    line(); ack()
                    val control = line().drop(1).substringBefore(' ').toInt(); ack(); check(input.readNBytes(control).size == control); input.read(); ack()
                    val size = line().drop(1).substringBefore(' ').toInt(); ack(); check(input.readNBytes(size).size == size); input.read()
                    // Device may have printed; lose final ACK.
                } } finally { done.countDown() }
            }.apply { isDaemon = true; start() }
            val file = File.createTempFile("lpd", ".bin").apply { writeBytes(ByteArray(100)) }
            try {
                val error = assertThrows(PrintException::class.java) { LpdTransport("127.0.0.1", server.localPort).send(file, "test", CancellationToken()) }
                assertEquals(DeliveryState.UNKNOWN, error.delivery)
                assertTrue(done.await(3, TimeUnit.SECONDS))
            } finally { file.delete() }
        }
    }
    @Test fun cancellationDuringRawDrainIsNotSuccess() {
        ServerSocket(0).use { server ->
            val received = CountDownLatch(1)
            val token = CancellationToken()
            Thread { server.accept().use { socket -> socket.getInputStream().readBytes(); received.countDown(); Thread.sleep(500) } }.apply { isDaemon = true; start() }
            Thread { received.await(3, TimeUnit.SECONDS); token.cancel() }.apply { isDaemon = true; start() }
            val file = File.createTempFile("raw", ".bin").apply { writeBytes(ByteArray(100)) }
            try {
                val e = assertThrows(PrintException::class.java) { RawTcpTransport("127.0.0.1", server.localPort, drainMs = 2000).send(file, "test", token) }
                assertEquals(ErrorKind.CANCELLED, e.kind)
            } finally { file.delete() }
        }
    }
    @Test fun deadlineAbortsPrinterThatNeverReads() {
        ServerSocket(0).use { server ->
            val file = File.createTempFile("stall", ".bin").apply { java.io.RandomAccessFile(this, "rw").use { it.setLength(30_000_000) } }
            val start = System.nanoTime()
            try {
                val e = assertThrows(PrintException::class.java) { RawTcpTransport("127.0.0.1", server.localPort, transferTimeoutMs = 250).send(file, "x", CancellationToken()) }
                assertEquals(DeliveryState.UNKNOWN, e.delivery)
                assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 3000)
            } finally { file.delete() }
        }
    }
    @Test fun lpdRejectsCommandInjectionBeforeConnecting() {
        val file = File.createTempFile("lpd", ".bin")
        try { assertThrows(IllegalArgumentException::class.java) { LpdTransport("127.0.0.1", queue = "raw\nPother").send(file, "x", CancellationToken()) } }
        finally { file.delete() }
    }
    @Test fun pageRangesHandleFullAndCompactPdfs() {
        val pages = FakeSource(List(5) { Mono1Page.blank(16, 16, 300) })
        val selected = selectPages(pages, listOf(1..2, 2..3), 5)
        assertEquals(3, selected.pageCount); assertSame(pages.pages[1], selected.page(0)); assertSame(pages.pages[3], selected.page(2))
        val compact = FakeSource(pages.pages.subList(1, 4))
        assertSame(compact, selectPages(compact, listOf(1..3), 5))
        assertThrows(IllegalArgumentException::class.java) { selectPages(FakeSource(pages.pages.take(2)), listOf(1..3), 5) }
    }
    @Test fun unknownPrinterDoesNotSelectAnArbitraryLanguage() {
        assertNull(DriverRegistry().detect("Canon unknown host-based printer").profile)
        assertEquals(DriverProfiles.HP_LJ_3390, DriverRegistry().detect("HP LaserJet 3390").profile)
        assertEquals(DriverProfiles.GENERIC_PWG, DriverRegistry().detect(null, setOf("image/pwg-raster", "application/postscript"), setOf("sgray_8"), true).profile)
    }
}
