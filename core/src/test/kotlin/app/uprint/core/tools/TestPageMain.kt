package app.uprint.core.tools

import app.uprint.core.*
import java.awt.*
import java.awt.image.BufferedImage
import java.io.File

// Generates sample .pcl/.ps test jobs into the given dir (headless AWT).
fun main(args: Array<String>) {
    System.setProperty("java.awt.headless", "true")
    val dir = File(args.getOrElse(0) { "samples" }).apply { mkdirs() }
    val dpi = 300; val paper = PaperSize.A4; val w = paper.widthPx(dpi); val h = paper.heightPx(dpi)
    fun page(n: Int): Mono1Page {
        val img = BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY)
        val g = img.createGraphics(); g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.color = Color.WHITE; g.fillRect(0, 0, w, h); g.color = Color.BLACK
        g.stroke = BasicStroke(4f); g.drawRect(48, 48, w - 96, h - 96)               // sits exactly at the 48-dot unprintable edge
        g.stroke = BasicStroke(2f); g.drawLine(0, 0, w, h); g.drawLine(w, 0, 0, h)     // diagonals: corners clipped if margins are wrong
        g.font = Font(Font.SANS_SERIF, Font.BOLD, 90); g.drawString("UniversalPrint test page $n", 200, 300)
        g.font = Font(Font.MONOSPACED, Font.PLAIN, 48)
        listOf("A4 @ 300 dpi, PCL5 raster / PostScript raster", "Expect: frame fully visible, 4 mm from each edge", "Ruler below: 10 mm ticks (check scale = 100%)", "Gray ramp below: 0%..100% (ordered dither)").forEachIndexed { i, s -> g.drawString(s, 200, 420 + i * 70) }
        val mm = 300 / 25.4
        for (i in 0..18) { val x = (200 + i * 10 * mm).toInt(); g.drawLine(x, 800, x, if (i % 5 == 0) 880 else 850); if (i % 5 == 0) g.drawString("${i}cm".replace("0cm", "0"), x - 10, 940) }
        for (i in 0 until 16) { g.color = Color(255 - i * 17, 255 - i * 17, 255 - i * 17); g.fillRect(200 + i * 130, 1100, 130, 300) }
        g.color = Color.BLACK; g.drawRect(200, 1100, 16 * 130, 300)
        g.dispose()
        val gray = ByteArray(w * h); val raster = img.raster; val row = IntArray(w)
        for (y in 0 until h) { raster.getSamples(0, y, w, 1, 0, row); for (x in 0 until w) gray[y * w + x] = row[x].toByte() }
        val out = Mono1Page.blank(w, h, dpi); Dither.band(gray, w, h, 0, out, Dither.Mode.ORDERED); return out
    }
    val pages = listOf(page(1), page(2))
    val src = object : PageSource { override val pageCount = 2; override fun page(index: Int) = pages[index] }
    File(dir, "test-2pages-hp3390.pcl").outputStream().use { PclRasterEncoder(DriverProfiles.HP_LJ_3390).encode(src, PrintOptions(paper, jobName = "UP test"), it) }
    File(dir, "test-2pages-generic.pcl").outputStream().use { PclRasterEncoder(DriverProfiles.GENERIC_PCL5).encode(src, PrintOptions(paper, jobName = "UP test"), it) }
    File(dir, "test-2pages.ps").outputStream().use { PsRasterEncoder(DriverProfiles.GENERIC_PS).encode(src, PrintOptions(paper, jobName = "UP test"), it) }
    File(dir, "test-2pages.pwg").outputStream().use { PwgRasterEncoder().encode(src, PrintOptions(paper, jobName = "UP test"), it, CancellationToken()) }
    dir.listFiles()!!.sorted().forEach { println("${it.name}  ${it.length() / 1024} KB") }
}
