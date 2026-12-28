package app.uprint.core

import app.uprint.core.tools.PhotoBatch
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Self-test for the real-photo batch harness: synthetic document cleaned, colour photo skipped, reports written. */
class PhotoBatchTest {
    private fun rgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r.coerceIn(0, 255)) shl 16) or ((g.coerceIn(0, 255)) shl 8) or b.coerceIn(0, 255)

    private fun writeDocumentPhoto(file: File) {
        val w = 320
        val h = 420
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val f = x.toFloat() / (w - 1)
            val g = (108 + 62 * f).toInt() // uneven room light: dim left, brighter right
            var c = rgb(g + 12, g + 3, g - 10) // warm paper tint
            if (y in 48..52 || y in 110..114 || y in 170..174) c = rgb(20, 20, 20)
            if (x in 205..275 && y in 240..290) c = rgb(25, 65, 215) // blue stamp
            px[y * w + x] = c
        }
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        img.setRGB(0, 0, w, h, px, 0, w)
        assertTrue(ImageIO.write(img, "jpg", file))
    }

    private fun writeColourPhoto(file: File) {
        val img = BufferedImage(200, 200, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = Color(230, 30, 30); g.fillRect(0, 0, 100, 100)
        g.color = Color(30, 220, 30); g.fillRect(100, 0, 100, 100)
        g.color = Color(30, 30, 230); g.fillRect(0, 100, 100, 100)
        g.color = Color(240, 210, 20); g.fillRect(100, 100, 100, 100)
        g.dispose()
        assertTrue(ImageIO.write(img, "jpg", file))
    }

    @Test
    fun cleansDocumentPhotoSkipsColourPhotoAndWritesReports() {
        val root = File("build/tmp/photo-batch-test-${System.nanoTime()}")
        val input = File(root, "photos")
        val out = File(root, "report")
        try {
            assertTrue(input.mkdirs())
            writeDocumentPhoto(File(input, "document-photo.jpg"))
            writeColourPhoto(File(input, "holiday-colour.jpg"))

            val result = PhotoBatch.run(listOf(input), out)
            assertEquals(2, result.entries.size)
            assertEquals(1, result.cleanedCount)
            assertEquals(1, result.skippedCount)
            assertEquals(0, result.errorCount)
            assertEquals(0, result.reviewCount)

            val doc = result.entries.single { it.name == "document-photo.jpg" }
            assertTrue("document photo should be cleaned", doc.cleaned)
            assertEquals("ok", doc.status)
            assertEquals(320, doc.width)
            assertEquals(420, doc.height)
            assertTrue("white did not increase: ${doc.whiteBeforePct} -> ${doc.whiteAfterPct}", doc.whiteAfterPct > doc.whiteBeforePct + 30.0)
            assertTrue("paper not mostly white: ${doc.whiteAfterPct}", doc.whiteAfterPct >= 60.0)
            assertTrue("ink not retained: ${doc.inkRetainedPct}", doc.inkRetainedPct >= 85.0)
            assertTrue("vivid stamp changed: ${doc.vividKeptPct}", doc.vividKeptPct >= 95.0)
            assertTrue("paper lift is zero: ${doc.paperLiftedPct}", doc.paperLiftedPct > 20.0)
            assertNotNull(doc.cleanedFile)
            val cleaned = ImageIO.read(File(out, doc.cleanedFile!!))
            assertNotNull("cleaned PNG should decode", cleaned)
            assertEquals(320, cleaned.width)
            assertEquals(420, cleaned.height)
            assertEquals(0xFFFFFFFF.toInt(), cleaned.getRGB(15, 15))

            val colour = result.entries.single { it.name == "holiday-colour.jpg" }
            assertFalse("colour photo should be skipped", colour.cleaned)
            assertEquals("colour-photo-skipped", colour.status)
            assertNull(colour.cleanedFile)
            assertEquals(colour.whiteBeforePct, colour.whiteAfterPct, 0.0001)
            assertEquals(colour.meanLumBefore, colour.meanLumAfter, 0.0001)

            assertTrue(result.reportCsv.isFile)
            assertTrue(result.reportMd.isFile)
            assertTrue(result.reportHtml.isFile)
            val csvLines = result.reportCsv.readLines()
            assertEquals(3, csvLines.size)
            assertTrue(csvLines[0].startsWith("index,file,name,width,height,cleaned,status,ms"))
            assertTrue(csvLines[1].contains("document-photo.jpg"))
            assertTrue(csvLines[2].contains("holiday-colour.jpg"))

            val md = result.reportMd.readText()
            assertTrue(md.contains("Cleaned as documents: 1"))
            assertTrue(md.contains("Skipped (colour photos / non-documents): 1"))
            assertTrue(md.contains("document-photo.jpg"))
            assertTrue(md.contains("holiday-colour.jpg"))
            assertTrue(md.contains("photo-batch-index.html"))

            val html = result.reportHtml.readText()
            assertTrue(html.contains("document-photo.jpg"))
            assertTrue(html.contains(doc.cleanedFile!!))
            assertTrue(html.contains("<img"))
            assertTrue(html.contains("holiday-colour.jpg"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun emptyFolderIsRejectedAndSingleFileWorks() {
        val root = File("build/tmp/photo-batch-test-${System.nanoTime()}")
        val input = File(root, "photos")
        val out = File(root, "report")
        try {
            assertTrue(input.mkdirs())
            assertEquals(emptyList<File>(), PhotoBatch.collectFiles(listOf(input)))
            var failed = false
            try {
                PhotoBatch.run(listOf(input), out)
            } catch (_: IllegalArgumentException) {
                failed = true
            }
            assertTrue("empty folder should be rejected with a clear error", failed)

            val single = File(root, "single.jpg")
            writeDocumentPhoto(single)
            val result = PhotoBatch.run(listOf(single), out)
            assertEquals(1, result.entries.size)
            assertTrue(result.entries.single().cleaned)
        } finally {
            root.deleteRecursively()
        }
    }
}
