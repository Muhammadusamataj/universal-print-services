package app.uprint.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import kotlin.random.Random

class TransportTest {
    private fun tmp(size: Int): File = File.createTempFile("spool", ".bin").apply { writeBytes(Random(5).nextBytes(size)); deleteOnExit() }

    @Test fun rawTcpDeliversEveryByte() {
        MockRawPrinter(readDelayMs = 1).use { m ->
            val f = tmp(3_000_000)
            RawTcpTransport("127.0.0.1", m.boundPort, drainMs = 500).send(f, "x", CancellationToken())
            // The slow mock may still be reading in-flight bytes (Windows sleep(1) is ~15 ms); wait for it.
            val until = System.currentTimeMillis() + 20_000
            while (m.bytes().size < f.length() && System.currentTimeMillis() < until) Thread.sleep(50)
            assertArrayEquals(f.readBytes(), m.bytes())
        }
    }

    @Test fun lpdFollowsRfc1179() {
        val server = ServerSocket(0); val log = StringBuilder(); var dataGot = ByteArray(0)
        val th = Thread { server.accept().use { s ->
            val i = s.getInputStream(); val o = s.getOutputStream()
            fun line(): String { val sb = StringBuilder(); while (true) { val c = i.read(); if (c == '\n'.code) break; sb.append(c.toChar()) }; return sb.toString() }
            log.append(line()).append('|'); o.write(0); o.flush()                       // receive job
            val cfh = line(); log.append(cfh).append('|'); o.write(0); o.flush()       // control header
            val clen = cfh.substring(1).substringBefore(' ').toInt(); val ctl = String(i.readNBytes(clen)); i.read(); log.append(ctl.replace('\n', ';')).append('|'); o.write(0); o.flush()
            val dfh = line(); log.append(dfh.take(1)).append('|'); o.write(0); o.flush()
            val dlen = dfh.substring(1).substringBefore(' ').toInt(); dataGot = i.readNBytes(dlen); i.read(); o.write(0); o.flush()
        } }.apply { isDaemon = true; start() }
        val f = tmp(100_000)
        LpdTransport("127.0.0.1", server.localPort, "raw").send(f, "My job", CancellationToken())
        th.join(2000)
        assertArrayEquals(f.readBytes(), dataGot)
        assertTrue(log.toString(), log.startsWith("\u0002raw|\u0002"))
        assertTrue(log.contains("Pandroid".let { "Puprint" }) && log.contains("Myjob") && log.contains("ldfA"))
    }

    @Test fun lpdNackBecomesProtocolError() {
        val server = ServerSocket(0)
        Thread { server.accept().use { s -> s.getInputStream().read(); s.getOutputStream().write(2) } }.apply { isDaemon = true; start() }
        val e = assertThrows(PrintException::class.java) { LpdTransport("127.0.0.1", server.localPort).send(tmp(10), "j", CancellationToken()) }
        assertEquals(ErrorKind.PROTOCOL_REJECTED, e.kind)
    }

    @Test fun closedPortGivesClearError() {
        val port = ServerSocket(0).use { it.localPort }
        val e = assertThrows(PrintException::class.java) { RawTcpTransport("127.0.0.1", port).send(tmp(10), "j", CancellationToken()) }
        assertEquals(ErrorKind.CONNECTION_REFUSED, e.kind); assertTrue(e.message!!.contains("refused"))
    }

    @Test fun cancelAbortsStalledTransferQuickly() {
        MockRawPrinter(neverRead = true).use { m ->
            val c = CancellationToken(); val t0 = System.currentTimeMillis()
            Thread { Thread.sleep(300); c.cancel() }.start()
            val e = assertThrows(PrintException::class.java) { RawTcpTransport("127.0.0.1", m.boundPort).send(tmp(60_000_000), "j", c) }
            assertEquals(ErrorKind.CANCELLED, e.kind); assertTrue(System.currentTimeMillis() - t0 < 3000)
        }
    }

    @Test fun portProbeDistinguishesOpenAndClosed() {
        val open = ServerSocket(0); val closed = ServerSocket(0).use { it.localPort }
        val r = PortProbe.probe("127.0.0.1", listOf(open.localPort, closed), 800)
        assertTrue(r[0].open); assertFalse(r[1].open); open.close()
    }

    @Test fun pjlIdentifyParsesModelAndStatus() {
        val server = ServerSocket(0)
        Thread { server.accept().use { s -> s.getInputStream().read(ByteArray(200))
            s.getOutputStream().write("\u001B%-12345X@PJL INFO ID\r\n\"HP LaserJet 3390\"\r\n\u000C@PJL INFO STATUS\r\nCODE=10001\r\nDISPLAY=\"Ready\"\r\nONLINE=TRUE\r\n\u000C\u001B%-12345X".toByteArray()) } }.apply { isDaemon = true; start() }
        val info = PjlProbe.identify("127.0.0.1", server.localPort, 2000)!!
        assertEquals("HP LaserJet 3390", info.model); assertEquals(10001, info.statusCode); assertEquals(true, info.online); assertEquals("Ready", info.display)
        assertEquals("hp-laserjet-3390", DriverProfiles.match(info.model).id)
        assertEquals("generic-pcl5-raster", DriverProfiles.match("Acme X1").id)
    }

    @Test fun pjlReturnsNullWhenPrinterDoesNotSpeakPjl() { assertNull(PjlProbe.parse("hello")) }
}
