package app.uprint.core

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class PageOptionsTest {
    @Test fun a4LetterAndLegalUseTheirOwnMediaAndDimensions() {
        for (paper in listOf(PaperSize.A4, PaperSize.LETTER, PaperSize.LEGAL)) {
            val source = FakeSource(listOf(Mono1Page.blank(paper.widthPx(300), paper.heightPx(300), 300)))
            val pcl = ByteArrayOutputStream()
            PclRasterEncoder(DriverProfiles.GENERIC_PCL5).encode(source, PrintOptions(paper, 3), pcl)
            val parsed = parsePcl(pcl.toByteArray())
            assertTrue(parsed.header.contains("ESC&l${paper.pclCode}A")); assertTrue(parsed.header.contains("ESC&l3X"))
            assertEquals(listOf(paper.widthPx(300) - 96), parsed.widths)
            assertEquals(listOf(paper.heightPx(300) - 96), parsed.heights)
            val ps = ByteArrayOutputStream()
            PsRasterEncoder(DriverProfiles.GENERIC_PS).encode(source, PrintOptions(paper, 3), ps)
            assertTrue(ps.toString("ISO-8859-1").contains("/PageSize [${paper.widthPt} ${paper.heightPt}] /NumCopies 3"))
        }
    }
    @Test fun cancellingAfterLastRenderedPagePreventsAllTransmission() {
        val dir = kotlin.io.path.createTempDirectory("last-page").toFile()
        var sends = 0
        val token = CancellationToken()
        try {
            val engine = PrintEngine(dir) { _, _ -> object : Transport {
                override val name = "mock"
                override fun send(job: File, jobName: String, cancel: CancellationToken, progress: (Long) -> Unit) { sends++ }
            } }
            val exception = assertThrows(PrintException::class.java) {
                engine.print(PrinterEndpoint("p","p","localhost"), DriverProfiles.GENERIC_PCL5,
                    FakeSource(listOf(Mono1Page.blank(256,256,300))), PrintOptions(), token, object : JobListener {
                        override fun onRendering(page: Int, total: Int) { token.cancel() }
                    })
            }
            assertEquals(ErrorKind.CANCELLED, exception.kind); assertEquals(0, sends); assertEquals(0, dir.listFiles()!!.size)
        } finally { dir.deleteRecursively() }
    }
    @Test fun invalidDimensionsAndCopiesFailBeforeAllocationOrSubmission() {
        assertThrows(IllegalArgumentException::class.java) { Mono1Page.blank(-1, 100, 300) }
        assertThrows(IllegalArgumentException::class.java) { Mono1Page.blank(100, Int.MAX_VALUE, 300) }
        assertThrows(IllegalArgumentException::class.java) { PrintOptions(copies = 0) }
        assertThrows(IllegalArgumentException::class.java) { PrintOptions(copies = 100) }
    }
}
