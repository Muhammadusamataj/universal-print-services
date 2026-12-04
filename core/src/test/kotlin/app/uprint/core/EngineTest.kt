package app.uprint.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.ServerSocket

class EngineTest {
    private val dir = File(System.getProperty("java.io.tmpdir"))
    private val pages = List(3) { syntheticPage(2480, 3508, 300, it) }

    @Test fun multiPageJobReachesMockPrinterAsValidPcl() {
        MockRawPrinter().use { m ->
            val ep = PrinterEndpoint("p", "Mock", "127.0.0.1", rawPort = m.boundPort)
            val res = PrintEngine(dir).print(ep, DriverProfiles.HP_LJ_3390, FakeSource(pages), PrintOptions(jobName = "three pages"))
            assertTrue(res.attempts.toString(), res.success); assertEquals(PageLanguage.PCL5_RASTER, res.language)
            Thread.sleep(300)
            val got = m.bytes(); assertEquals(res.bytes, got.size.toLong())
            assertEquals(3, parsePcl(got).pages.size)
        }
    }

    @Test fun fallsBackToLpdWhenRawPortClosed() {
        val rawClosed = ServerSocket(0).use { it.localPort }
        val lpd = ServerSocket(0); var got = 0
        Thread { lpd.accept().use { s -> val i = s.getInputStream(); val o = s.getOutputStream()
            fun line() { while (i.read() != '\n'.code) {} }
            line(); o.write(0); o.flush(); val h = StringBuilder(); while (true) { val c = i.read(); if (c == '\n'.code) break; h.append(c.toChar()) }; o.write(0); o.flush()
            i.readNBytes(h.substring(1).substringBefore(' ').toInt()); i.read(); o.write(0); o.flush()
            val d = StringBuilder(); while (true) { val c = i.read(); if (c == '\n'.code) break; d.append(c.toChar()) }; o.write(0); o.flush()
            got = i.readNBytes(d.substring(1).substringBefore(' ').toInt()).size; i.read(); o.write(0); o.flush() } }.apply { isDaemon = true; start() }
        val ep = PrinterEndpoint("p", "Mock", "127.0.0.1", rawPort = rawClosed, lpdPort = lpd.localPort)
        val res = PrintEngine(dir).print(ep, DriverProfiles.GENERIC_PCL5, FakeSource(pages.take(1)), PrintOptions())
        assertTrue(res.attempts.toString(), res.success); assertTrue(res.transportUsed!!.startsWith("LPD"))
        assertEquals(2, res.attempts.size); assertNotNull(res.attempts[0].error); Thread.sleep(200); assertEquals(res.bytes.toInt(), got)
    }

    @Test fun reportsFailureWhenEverythingIsDown() {
        val a = ServerSocket(0).use { it.localPort }; val b = ServerSocket(0).use { it.localPort }
        val res = PrintEngine(dir).print(PrinterEndpoint("p", "x", "127.0.0.1", rawPort = a, lpdPort = b), DriverProfiles.GENERIC_PCL5, FakeSource(pages.take(1)), PrintOptions())
        assertFalse(res.success); assertNotNull(res.finalError); assertEquals(2, res.attempts.size)
    }

    @Test fun postscriptPathWorksEndToEnd() {
        MockRawPrinter().use { m ->
            val ep = PrinterEndpoint("p", "Mock", "127.0.0.1", rawPort = m.boundPort, forcedLanguage = PageLanguage.POSTSCRIPT_RASTER)
            assertTrue(PrintEngine(dir).print(ep, DriverProfiles.GENERIC_PCL5, FakeSource(pages.take(2)), PrintOptions()).success)
            Thread.sleep(300); assertTrue(String(m.bytes(), Charsets.ISO_8859_1).startsWith("%!PS-Adobe-3.0"))
        }
    }

    @Test fun cancelWhileRenderingStopsJobAndLeavesNoSpool() {
        MockRawPrinter().use { m ->
            val big = List(8) { syntheticPage(2480, 3508, 300, it) }; val c = CancellationToken()
            val before = dir.listFiles { f -> f.name.startsWith("job") && f.name.endsWith(".bin") }!!.size
            val listener = object : JobListener { override fun onRendering(page: Int, total: Int) { if (page == 2) c.cancel() } }
            val e = assertThrows(PrintException::class.java) { PrintEngine(dir).print(PrinterEndpoint("p", "x", "127.0.0.1", rawPort = m.boundPort), DriverProfiles.GENERIC_PCL5, FakeSource(big), PrintOptions(), c, listener) }
            assertEquals(ErrorKind.CANCELLED, e.kind); assertEquals(0, m.connections)
            assertEquals(before, dir.listFiles { f -> f.name.startsWith("job") && f.name.endsWith(".bin") }!!.size)
        }
    }
}
