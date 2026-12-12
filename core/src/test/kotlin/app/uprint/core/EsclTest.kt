package app.uprint.core

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class EsclTest {
    private fun withCapabilities(xml: String, block: (EsclCapabilities?) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/eSCL/ScannerCapabilities") { exchange ->
            val bytes = xml.toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
        server.start()
        try {
            block(EsclClient("http://127.0.0.1:${server.address.port}/eSCL").capabilities())
        } finally { server.stop(0) }
    }

    @Test fun parsesRealNamespacedScannerCapabilities() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
<scan:ScannerCapabilities xmlns:scan="http://schemas.hp.com/imaging/escl/2011/05/03" xmlns:pwg="http://www.pwg.org/schemas/2010/12/sm">
 <scan:Platen><scan:PlatenInputCaps>
  <scan:MaxWidth>2480</scan:MaxWidth><scan:MaxHeight>3508</scan:MaxHeight>
  <scan:ColorMode>BlackAndWhite1</scan:ColorMode><scan:ColorMode>Grayscale8</scan:ColorMode><scan:ColorMode>RGB24</scan:ColorMode>
  <scan:SupportedResolutions>
   <pwg:DiscreteResolution><pwg:XResolution>75</pwg:XResolution></pwg:DiscreteResolution>
   <pwg:DiscreteResolution><pwg:XResolution>300</pwg:XResolution></pwg:DiscreteResolution>
   <pwg:DiscreteResolution><pwg:XResolution>600</pwg:XResolution></pwg:DiscreteResolution>
  </scan:SupportedResolutions>
 </scan:PlatenInputCaps></scan:Platen>
 <pwg:DocumentFormat>application/pdf</pwg:DocumentFormat><pwg:DocumentFormat>image/jpeg</pwg:DocumentFormat>
</scan:ScannerCapabilities>"""
        withCapabilities(xml) { caps ->
            assertNotNull(caps)
            assertEquals(2480, caps!!.maxWidthPx)
            assertEquals(3508, caps.maxHeightPx)
            assertEquals(listOf("BlackAndWhite1", "Grayscale8", "RGB24"), caps.colorModes)
            assertEquals(listOf(75, 300, 600), caps.resolutions)
            assertEquals(listOf("application/pdf", "image/jpeg"), caps.documentFormats)
        }
    }

    @Test fun parsesUnprefixedCapabilitiesToo() {
        val xml = """<ScannerCapabilities><MaxWidth>1654</MaxWidth><MaxHeight>2339</MaxHeight>
<ColorMode>Grayscale8</ColorMode><XResolution>300</XResolution><DocumentFormat>image/jpeg</DocumentFormat></ScannerCapabilities>"""
        withCapabilities(xml) { caps ->
            assertNotNull(caps)
            assertEquals(1654, caps!!.maxWidthPx)
            assertEquals(listOf("Grayscale8"), caps.colorModes)
            assertEquals(listOf(300), caps.resolutions)
            assertEquals(listOf("image/jpeg"), caps.documentFormats)
        }
    }
}
