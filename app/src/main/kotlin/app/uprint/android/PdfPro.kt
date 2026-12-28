package app.uprint.android

import android.content.Context
import android.graphics.Bitmap
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDOutputIntent
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import kotlin.math.min

/** Preset target sizes for PDF compression (used for job/HEC/university portal upload limits). */
enum class CompressPreset(val targetBytes: Long?) {
    BALANCED(null),
    SMALL_1MB(950L * 1024L),
    ULTRA_300KB(290L * 1024L),
}

/** Max chunk size options for auto-splitting large PDFs for upload portals. */
enum class SplitSizeLimit(val bytes: Long, val label: String) {
    KB_500(480L * 1024L, "500 KB"),
    MB_1(960L * 1024L, "1 MB"),
    MB_2(1950L * 1024L, "2 MB"),
}

/** Standard paper sizes for normalizing mixed-dimension PDFs. */
enum class NormalizePageSize(val widthPt: Float, val heightPt: Float) {
    A4(595f, 842f),
    LETTER(612f, 792f),
    LEGAL(612f, 1008f),
}

/** PDF operations that work on the page objects directly (lossless, no re-rendering). */
internal object PdfPro {
    /** Progressive `(maxSidePx, jpegQuality)` steps for each [CompressPreset]. */
    internal fun compressionSteps(preset: CompressPreset): List<Pair<Int, Float>> = when (preset) {
        CompressPreset.BALANCED -> listOf(2200 to 0.65f)
        CompressPreset.SMALL_1MB -> listOf(1800 to 0.55f, 1400 to 0.45f, 1100 to 0.35f, 900 to 0.25f)
        CompressPreset.ULTRA_300KB -> listOf(1200 to 0.40f, 950 to 0.30f, 750 to 0.22f, 600 to 0.16f)
    }
    /** Rotates one page by [degrees]; text stays text. Rewrites the file atomically. */
    fun rotatePage(ctx: Context, file: File, pageIndex: Int, degrees: Int = 90) {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        val tmp = File(file.parentFile, file.name + ".rot")
        try {
            PDDocument.load(file).use { doc ->
                if (pageIndex !in 0 until doc.numberOfPages) return
                val page = doc.getPage(pageIndex)
                page.rotation = (((page.rotation + degrees) % 360) + 360) % 360
                doc.save(tmp)
            }
            if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    /** Writes an encrypted copy that needs [password] to open (AES, 128-bit). */
    fun protect(ctx: Context, source: File, password: String, out: File) {
        require(password.isNotBlank()) { "Password is empty" }
        PDFBoxResourceLoader.init(ctx.applicationContext)
        PDDocument.load(source).use { doc ->
            val permission = AccessPermission().apply {
                setCanPrint(true)
                setCanExtractContent(true)
                setCanModify(false)
                setCanModifyAnnotations(false)
                setCanFillInForm(false)
                setCanAssembleDocument(false)
            }
            val policy = StandardProtectionPolicy(password, password, permission).apply { encryptionKeyLength = 128 }
            doc.protect(policy)
            doc.save(out)
        }
    }

    /** Removes password protection from [source] using [password] and writes an unlocked copy to [out]. */
    fun unlock(ctx: Context, source: File, password: String, out: File) {
        require(password.isNotEmpty()) { "Password is empty" }
        PDFBoxResourceLoader.init(ctx.applicationContext)
        PDDocument.load(source, password).use { doc ->
            doc.isAllSecurityToBeRemoved = true
            doc.save(out)
        }
    }

    /**
     * Shrinks embedded images (max [maxSide] px, JPEG [quality]) without touching text or vectors.
     * If the result is not smaller, the original is copied instead, so "compress" never grows a file.
     */
    fun compress(ctx: Context, source: File, out: File, maxSide: Int = 2200, quality: Float = 0.6f) {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        PDDocument.load(source).use { doc ->
            doc.pages.forEach { page ->
                val resources = page.resources ?: return@forEach
                resources.xObjectNames.toList().forEach { name ->
                    val x = runCatching { resources.getXObject(name) }.getOrNull() as? PDImageXObject ?: return@forEach
                    val src = runCatching { x.image }.getOrNull() ?: return@forEach
                    val scale = minOf(1f, maxSide.toFloat() / maxOf(src.width, src.height))
                    val scaled = if (scale < 1f) Bitmap.createScaledBitmap(
                        src,
                        (src.width * scale).toInt().coerceAtLeast(1),
                        (src.height * scale).toInt().coerceAtLeast(1),
                        true,
                    ) else src
                    runCatching { resources.put(name, JPEGFactory.createFromImage(doc, scaled, quality)) }
                    if (scaled !== src) scaled.recycle()
                }
            }
            doc.save(out)
        }
        if (out.length() >= source.length()) source.copyTo(out, overwrite = true)
    }

    /**
     * Compresses [source] progressively according to [preset], stopping as soon as the output fits
     * within `preset.targetBytes` (or keeping the smallest file achieved). Never grows the file.
     */
    fun compressPreset(
        ctx: Context,
        source: File,
        out: File,
        preset: CompressPreset,
        onProgress: (Float) -> Unit = {},
    ) {
        val steps = compressionSteps(preset)
        val tmp = File(out.parentFile ?: ctx.cacheDir, "cstep-${System.currentTimeMillis()}.pdf")
        try {
            var bestSize = source.length()
            source.copyTo(out, overwrite = true)
            steps.forEachIndexed { idx, (maxSide, quality) ->
                compress(ctx, source, tmp, maxSide, quality)
                val len = tmp.length()
                if (len < bestSize) {
                    tmp.copyTo(out, overwrite = true)
                    bestSize = len
                }
                onProgress((idx + 1f) / steps.size)
                val target = preset.targetBytes
                if (target != null && bestSize <= target) return
            }
        } finally {
            tmp.delete()
        }
    }

    /**
     * Renders each page of [source] scaled-to-fit centered on a uniform white [target] page size
     * (A4 / Letter / Legal) so merged photos and scans share consistent dimensions.
     */
    fun normalizePageSize(
        ctx: Context,
        source: File,
        out: File,
        target: NormalizePageSize,
        onProgress: (Float) -> Unit = {},
    ) {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        val pages = PdfTools.pageCount(source)
        require(pages > 0) { "Empty document" }
        PDDocument().use { doc ->
            for (i in 0 until pages) {
                val bmp = PdfTools.renderPage(source, i, 180)
                try {
                    val pw = target.widthPt
                    val ph = target.heightPt
                    val scale = min(pw / bmp.width.toFloat(), ph / bmp.height.toFloat())
                    val dw = bmp.width * scale
                    val dh = bmp.height * scale
                    val dx = (pw - dw) / 2f
                    val dy = (ph - dh) / 2f
                    val page = PDPage(PDRectangle(pw, ph))
                    doc.addPage(page)
                    val img = JPEGFactory.createFromImage(doc, bmp, 0.85f)
                    PDPageContentStream(doc, page).use { cs -> cs.drawImage(img, dx, dy, dw, dh) }
                } finally {
                    bmp.recycle()
                }
                onProgress((i + 1f) / pages)
            }
            doc.save(out)
        }
    }

    /**
     * Writes an archival PDF/A-2b copy: every page becomes an opaque JPEG image (no fonts, no
     * transparency), with an sRGB output intent and the XMP identification PDF/A requires.
     * The structure is verified by tests; full conformance must be checked with veraPDF.
     */
    fun exportPdfA(ctx: Context, source: File, out: File, onProgress: (Float) -> Unit = {}) {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        val pages = PdfTools.pageCount(source)
        require(pages > 0) { "Empty document" }
        val title = source.nameWithoutExtension
            .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        PDDocument().use { doc ->
            for (i in 0 until pages) {
                val bmp = PdfTools.renderPage(source, i, 200)
                try {
                    val w = 595f
                    val h = (w * bmp.height / bmp.width).coerceIn(200f, 2000f)
                    val page = PDPage(PDRectangle(w, h))
                    doc.addPage(page)
                    val img = JPEGFactory.createFromImage(doc, bmp, 0.85f)
                    PDPageContentStream(doc, page).use { cs -> cs.drawImage(img, 0f, 0f, w, h) }
                } finally {
                    bmp.recycle()
                }
                onProgress((i + 1f) / pages)
            }
            doc.documentInformation.title = title
            doc.documentInformation.creator = "PrintScan Pro"
            doc.documentInformation.producer = "PrintScan Pro"

            val xmp = """<?xpacket begin="&#xFEFF;" id="W5M0MpCehiHzreSzNTczkc9d"?>
<x:xmpmeta xmlns:x="adobe:ns:meta/">
 <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
  <rdf:Description rdf:about="" xmlns:pdfaid="http://www.aiim.org/pdfa/ns/id/" xmlns:dc="http://purl.org/dc/elements/1.1/">
   <pdfaid:part>2</pdfaid:part>
   <pdfaid:conformance>B</pdfaid:conformance>
   <dc:format>application/pdf</dc:format>
   <dc:title><rdf:Alt><rdf:li xml:lang="x-default">$title</rdf:li></rdf:Alt></dc:title>
  </rdf:Description>
 </rdf:RDF>
</x:xmpmeta>
<?xpacket end="w"?>"""
            val stream = doc.document.createCOSStream()
            stream.setItem(COSName.TYPE, COSName.METADATA)
            stream.setItem(COSName.SUBTYPE, COSName.getPDFName("XML"))
            stream.createOutputStream().use { it.write(xmp.toByteArray(Charsets.UTF_8)) }
            doc.documentCatalog.cosObject.setItem(COSName.METADATA, stream)

            val intent = PDOutputIntent(doc, ctx.assets.open("icc/sRGB.icc"))
            intent.info = "sRGB IEC61966-2.1"
            intent.outputConditionIdentifier = "sRGB"
            doc.documentCatalog.addOutputIntent(intent)
            doc.save(out)
        }
    }

    /**
     * Splits [source] into consecutive PDF chunks under [maxBytes] (lossless page import).
     * If a single page alone exceeds [maxBytes], it is compressed with [compress].
     */
    fun splitByMaxSize(
        ctx: Context,
        source: File,
        maxBytes: Long,
        outDir: File,
        onProgress: (Float) -> Unit = {},
    ): List<File> {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        outDir.mkdirs()
        val parts = mutableListOf<File>()
        PDDocument.load(source).use { srcDoc ->
            val total = srcDoc.numberOfPages
            require(total > 0) { "Empty document" }
            val probe = File(outDir, ".probe-${System.currentTimeMillis()}.pdf")
            var currentIndices = mutableListOf<Int>()
            var partNo = 1

            fun writeChunk(indices: List<Int>): File {
                val out = File(outDir, "part-$partNo.pdf")
                PDDocument().use { dst ->
                    indices.forEach { idx -> dst.importPage(srcDoc.getPage(idx)) }
                    dst.save(out)
                }
                if (indices.size == 1 && out.length() > maxBytes) {
                    val comp = File(outDir, ".comp-$partNo.pdf")
                    try {
                        compress(ctx, out, comp, maxSide = 1400, quality = 0.45f)
                        if (comp.length() < out.length()) comp.copyTo(out, overwrite = true)
                    } finally {
                        comp.delete()
                    }
                }
                partNo++
                return out
            }

            try {
                for (i in 0 until total) {
                    currentIndices.add(i)
                    PDDocument().use { dst ->
                        currentIndices.forEach { idx -> dst.importPage(srcDoc.getPage(idx)) }
                        dst.save(probe)
                    }
                    if (probe.length() > maxBytes && currentIndices.size > 1) {
                        val flush = currentIndices.dropLast(1)
                        parts.add(writeChunk(flush))
                        currentIndices = mutableListOf(i)
                    }
                    onProgress((i + 1f) / total)
                }
                if (currentIndices.isNotEmpty()) {
                    parts.add(writeChunk(currentIndices))
                }
            } finally {
                probe.delete()
            }
        }
        return parts
    }

    /** The PDF's embedded text layer (empty for image-only scans). */
    fun extractText(ctx: Context, source: File): String {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        PDDocument.load(source).use { doc -> return PDFTextStripper().getText(doc) }
    }
}
