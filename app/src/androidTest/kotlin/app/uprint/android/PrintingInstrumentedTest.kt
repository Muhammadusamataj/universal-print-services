package app.uprint.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import app.uprint.core.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class PrintingInstrumentedTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test fun pdfBandsRenderTwoPagesWithCorrectPolarityAndCleanup() {
        val runner = PrintRunner(context)
        val (source, closer) = runner.testDocument(PaperSize.A4, 300)
        assertEquals(2, source.pageCount)
        closer.use {
            val a = source.page(0); val b = source.page(1)
            assertEquals(PaperSize.A4.widthPx(300), a.widthPx)
            assertEquals(PaperSize.A4.heightPx(300), a.heightPx)
            assertTrue(a.data.any { it != 0.toByte() })
            assertFalse(a.data.contentEquals(b.data))
            // Safe white border remains white; content must not bleed into unprintable area.
            assertTrue(a.data.copyOfRange(0, a.rowBytes * 48).all { it == 0.toByte() })
            val token = CancellationToken().apply { cancel() }
            try { source.page(0, token); fail("Cancelled render returned a page") }
            catch (e: PrintException) { assertEquals(ErrorKind.CANCELLED, e.kind) }
        }
    }

    @Test fun nativePdfKeepsOneInchScaleWithoutAddingMarginsAgain() {
        val file = File.createTempFile("scale", ".pdf", context.cacheDir)
        val doc = PdfDocument()
        try {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(PaperSize.A4.widthPt, PaperSize.A4.heightPt, 1).create())
            page.canvas.drawRect(72f, 72f, 144f, 144f, Paint().apply { color = Color.BLACK })
            doc.finishPage(page); file.outputStream().use { doc.writeTo(it) }
        } finally { doc.close() }
        val (source, closer) = PrintRunner(context).openPdf(file, PaperSize.A4, 300, nativeLayout = true)
        closer.use {
            val page = source.page(0)
            var left = page.widthPx; var right = -1
            for (x in 0 until page.widthPx) {
                if (page.data[450 * page.rowBytes + x / 8].toInt() and (128 ushr (x % 8)) != 0) { left = minOf(left, x); right = x }
            }
            assertTrue("One inch width was scaled: ${right - left + 1}", right - left + 1 in 298..302)
            assertTrue("One inch origin shifted: $left", left in 298..302)
        }
    }

    /** The printed page for [file], rendered in black and white with [mode]. */
    private fun monoPage(file: File, mode: InvertMode): Mono1Page {
        val src = ImageRasterSource(file, PaperSize.A4, 100)
        src.configure(RenderOptions(invert = mode))
        return src.page(0)
    }

    /** Share of the printed page that comes out as black ink. */
    private fun darkFraction(page: Mono1Page): Float {
        var dark = 0
        for (y in 0 until page.heightPx) for (x in 0 until page.widthPx) {
            if (page.data[y * page.rowBytes + x / 8].toInt() and (128 ushr (x % 8)) != 0) dark++
        }
        return dark.toFloat() / (page.widthPx * page.heightPx)
    }

    private fun ink(page: Mono1Page, x: Int, y: Int): Boolean =
        page.data[y * page.rowBytes + x / 8].toInt() and (128 ushr (x % 8)) != 0

    /** A [w]x[h] PNG: a coloured block on [background]. */
    private fun pageImage(name: String, background: Int, block: Int): File {
        val file = File(context.cacheDir, name)
        val b = Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(background)
        c.drawRect(20f, 40f, 180f, 120f, Paint().apply { color = block })
        file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        b.recycle()
        return file
    }

    @Test fun autoTurnsADarkPageIntoDarkTextOnWhite() {
        val file = pageImage("dark-page.png", Color.BLACK, Color.WHITE)
        try {
            val plain = darkFraction(monoPage(file, InvertMode.OFF))
            val inverted = darkFraction(monoPage(file, InvertMode.ON))
            val auto = darkFraction(monoPage(file, InvertMode.AUTO))
            assertTrue("dark page did not print dark: $plain", plain > 0.5f)
            assertTrue("inverted page stayed dark: $inverted", inverted < 0.5f)
            assertTrue("white box lost after invert", inverted > 0.001f)
            assertTrue("auto did not turn a dark page around: $auto (plain $plain)", auto < plain / 2)
        } finally { file.delete() }
    }

    @Test fun autoKeepsALightPageAsIs() {
        val file = pageImage("light-page.png", Color.WHITE, Color.BLACK)
        try {
            val plain = darkFraction(monoPage(file, InvertMode.OFF))
            val auto = darkFraction(monoPage(file, InvertMode.AUTO))
            assertTrue("light page printed mostly dark: $plain", plain < 0.5f)
            assertEquals("auto turned a light page around", plain, auto, 0.01f)
        } finally { file.delete() }
    }

    @Test fun autoTurnsAnInsetDarkScreenshotButKeepsTheMarginWhite() {
        val file = File(context.cacheDir, "inset-dark.png")
        val b = Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.WHITE)
        c.drawRect(10f, 10f, 190f, 290f, Paint().apply { color = Color.rgb(20, 20, 20) })
        c.drawCircle(100f, 150f, 40f, Paint().apply { color = Color.WHITE })
        file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        b.recycle()
        try {
            val auto = monoPage(file, InvertMode.AUTO)
            val forced = monoPage(file, InvertMode.ON)
            assertTrue("auto did not turn the dark area around: ${darkFraction(auto)}", darkFraction(auto) < 0.2f)
            assertTrue("forced invert should be darker: ${darkFraction(forced)} vs ${darkFraction(auto)}", darkFraction(forced) > darkFraction(auto) + 0.1f)
            assertFalse("margin turned black", ink(auto, 40, 40))
            assertTrue("margin should be black when forced", ink(forced, 40, 40))
        } finally { file.delete() }
    }

    @Test fun storePersistsConfigurablePortsAndPostscriptSelection() = runBlocking {
        val store = PrinterStore(context)
        val ep = PrinterEndpoint("instrumented-config", "Configured HP", "192.168.10.24", 19100, 1515, "lp",
            listOf(TransportKind.LPD), DriverProfiles.HP_LJ_3390.id, PageLanguage.POSTSCRIPT_RASTER)
        try {
            store.upsert(SavedPrinter(ep, "HP LaserJet 3390", DriverProfiles.HP_LJ_3390.id))
            assertEquals(ep, store.all().first { it.endpoint.id == ep.id }.endpoint)
        } finally { store.remove(ep.id) }
    }

    @Test fun nativePrintMenuDiscoversSavedPrinterAndSubmitsTwoPages() {
        val store = PrinterStore(context)
        val server = ServerSocket(0)
        val finished = CountDownLatch(1)
        var received = ByteArray(0)
        Thread {
            try {
                while (!server.isClosed) {
                    val bytes = server.accept().use { socket -> socket.soTimeout = 30000; socket.getInputStream().readBytes() }
                    // Capability/state validation opens zero-byte TCP probes.
                    if (bytes.isNotEmpty()) { received = bytes; finished.countDown(); break }
                }
            } catch (_: java.net.SocketException) { /* Test cleanup closes a waiting accept. */ }
        }.apply { isDaemon = true; start() }
        val ep = PrinterEndpoint("native-smoke", "UniversalPrint Native Test", "127.0.0.1", rawPort = server.localPort,
            transportOrder = listOf(TransportKind.RAW_9100), profileId = DriverProfiles.HP_LJ_3390.id)
        runBlocking { store.upsert(SavedPrinter(ep, "HP LaserJet 3390", DriverProfiles.HP_LJ_3390.id)) }
        val intent = android.content.Intent(context, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val file = File.createTempFile("native-test", ".pdf", context.cacheDir)
        AndroidTestPage.create(PaperSize.A4, file)
        try {
            instrumentation.runOnMainSync {
                val manager = activity.getSystemService(android.content.Context.PRINT_SERVICE) as PrintManager
                manager.print("UniversalPrint native test", object : PrintDocumentAdapter() {
                    override fun onLayout(old: PrintAttributes?, new: PrintAttributes?, signal: CancellationSignal?, callback: LayoutResultCallback, extras: android.os.Bundle?) {
                        callback.onLayoutFinished(PrintDocumentInfo.Builder("test.pdf").setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(2).build(), true)
                    }
                    override fun onWrite(pages: Array<out PageRange>, destination: ParcelFileDescriptor, signal: CancellationSignal, callback: WriteResultCallback) {
                        ParcelFileDescriptor.AutoCloseOutputStream(destination).use { output -> file.inputStream().use { it.copyTo(output) } }
                        callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                    }
                }, PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).setColorMode(PrintAttributes.COLOR_MODE_MONOCHROME).build())
            }
            val device = UiDevice.getInstance(instrumentation)
            assertTrue("Print spooler did not open", device.wait(Until.hasObject(By.pkg("com.android.printspooler")), 90000))
            // Expand destination selector; Android versions use these resource IDs.
            device.wait(Until.findObject(By.res("com.android.printspooler", "destination_spinner")), 60000)?.click()
            var target = device.wait(Until.findObject(By.text("UniversalPrint Native Test")), 60000)
            if (target == null) {
                device.findObject(By.textContains("All printers"))?.click()
                target = device.wait(Until.findObject(By.text("UniversalPrint Native Test")), 60000)
            }
            assertNotNull("Saved printer absent from native menu", target)
            target!!.click()
            val button = device.wait(Until.findObject(By.res("com.android.printspooler", "print_button").enabled(true)), 60000)
            assertNotNull("Native print button absent", button)
            assertTrue("Print button disabled", button!!.isEnabled)
            button.click()
            val allow = device.wait(Until.findObject(By.text("OK")), 3000)
            allow?.click()
            assertTrue("Service did not submit document", finished.await(90, TimeUnit.SECONDS))
            val stream = received.toString(Charsets.ISO_8859_1)
            assertTrue("No PJL PCL job arrived", stream.startsWith("\u001b%-12345X@PJL"))
            assertEquals(2, Regex(Regex.escape("\u001b*r1A")).findAll(stream).count())
        } finally { server.close(); file.delete(); runBlocking { store.remove(ep.id) }; instrumentation.runOnMainSync { activity.finish() } }
    }
}
