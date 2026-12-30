package app.uprint.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.ui.geometry.Offset
import app.uprint.android.IdCardSheet.Enhance
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * One editable page in a non-destructive project. The untouched original lives in `sources/`
 * inside the project folder; [edit] is the live recipe and [annotationsJson] stores editable
 * annotations (signatures, text, ink, redactions). The visible PDF is always regenerated from
 * these sources, so changes can be revisited, reordered, removed or re-filtered at any time.
 */
internal data class ProjectPage(
    val source: String,
    val pageWidthPt: Float = 595f,
    val pageHeightPt: Float = 842f,
    val edit: PageEdit = PageEdit(),
    val annotationsJson: String = "[]",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("source", source)
        .put("pageWidthPt", pageWidthPt.toDouble())
        .put("pageHeightPt", pageHeightPt.toDouble())
        .put("edit", editToJson(edit))
        .put("annotations", runCatching { JSONArray(annotationsJson) }.getOrDefault(JSONArray()))

    companion object {
        fun fromJson(o: JSONObject): ProjectPage? {
            val source = o.optString("source").takeIf { it.isNotBlank() } ?: return null
            return ProjectPage(
                source = source,
                pageWidthPt = o.optDouble("pageWidthPt", 595.0).toFloat().coerceIn(50f, 5000f),
                pageHeightPt = o.optDouble("pageHeightPt", 842.0).toFloat().coerceIn(50f, 5000f),
                edit = editFromJson(o.optJSONObject("edit")),
                annotationsJson = o.optJSONArray("annotations")?.toString() ?: "[]",
            )
        }
    }
}

internal data class EditProject(
    val pages: List<ProjectPage> = emptyList(),
    val printPreset: String? = null,
    val version: Int = 1,
) {
    fun toJson(): JSONObject {
        val pagesArr = JSONArray()
        pages.forEach { pagesArr.put(it.toJson()) }
        return JSONObject()
            .put("version", version)
            .put("printPreset", printPreset ?: JSONObject.NULL)
            .put("pages", pagesArr)
    }

    companion object {
        fun fromJson(text: String): EditProject? = runCatching {
            val o = JSONObject(text)
            val arr = o.optJSONArray("pages") ?: return@runCatching null
            val pages = (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { ProjectPage.fromJson(it) } }
            if (pages.isEmpty()) null else EditProject(
                pages = pages,
                printPreset = o.optString("printPreset").takeIf { it.isNotBlank() && it != "null" },
                version = o.optInt("version", 1),
            )
        }.getOrNull()
    }
}

internal fun editToJson(e: PageEdit): JSONObject {
    val crop = JSONArray().put(e.crop.left.toDouble()).put(e.crop.top.toDouble())
        .put(e.crop.right.toDouble()).put(e.crop.bottom.toDouble())
    val quad = JSONArray()
        .put(e.quad.tlX.toDouble()).put(e.quad.tlY.toDouble())
        .put(e.quad.trX.toDouble()).put(e.quad.trY.toDouble())
        .put(e.quad.brX.toDouble()).put(e.quad.brY.toDouble())
        .put(e.quad.blX.toDouble()).put(e.quad.blY.toDouble())
    return JSONObject()
        .put("crop", crop)
        .put("rotate", e.rotate)
        .put("enhance", e.enhance.name)
        .put("dewarp", JSONObject()
            .put("spineX", e.dewarp.spineX.toDouble())
            .put("curvature", e.dewarp.curvature.toDouble())
            .put("auto", e.dewarp.auto))
        .put("quad", quad)
        .put("perspectiveMode", e.perspectiveMode)
        .put("brightness", e.brightness.toDouble())
        .put("contrast", e.contrast.toDouble())
        .put("sharpness", e.sharpness.toDouble())
}

internal fun editFromJson(o: JSONObject?): PageEdit {
    if (o == null) return PageEdit()
    val crop = o.optJSONArray("crop")?.let { a ->
        if (a.length() >= 4) runCatching {
            RectF(a.optDouble(0).toFloat(), a.optDouble(1).toFloat(), a.optDouble(2).toFloat(), a.optDouble(3).toFloat())
        }.getOrNull() else null
    } ?: RectF(0f, 0f, 1f, 1f)
    val quad = o.optJSONArray("quad")?.let { a ->
        if (a.length() >= 8) runCatching {
            CropQuad(
                a.optDouble(0).toFloat(), a.optDouble(1).toFloat(),
                a.optDouble(2).toFloat(), a.optDouble(3).toFloat(),
                a.optDouble(4).toFloat(), a.optDouble(5).toFloat(),
                a.optDouble(6).toFloat(), a.optDouble(7).toFloat(),
            )
        }.getOrNull() else null
    } ?: CropQuad()
    val dw = o.optJSONObject("dewarp")
    return PageEdit(
        crop = crop,
        rotate = ((o.optInt("rotate", 0) % 4) + 4) % 4,
        enhance = runCatching { Enhance.valueOf(o.optString("enhance", Enhance.ORIGINAL.name)) }.getOrDefault(Enhance.ORIGINAL),
        dewarp = DewarpParams(
            spineX = dw?.optDouble("spineX", 0.5)?.toFloat() ?: 0.5f,
            curvature = dw?.optDouble("curvature", 0.0)?.toFloat() ?: 0f,
            auto = dw?.optBoolean("auto", false) ?: false,
        ),
        quad = quad,
        perspectiveMode = o.optBoolean("perspectiveMode", false),
        brightness = o.optDouble("brightness", 0.0).toFloat(),
        contrast = o.optDouble("contrast", 1.0).toFloat(),
        sharpness = o.optDouble("sharpness", 0.0).toFloat(),
    )
}

/**
 * Project storage on disk: `.projects/<pdf name>/project.json` + `sources/` + `attachments/`.
 * Sidecar-style so existing v2.2.0 PDFs and data keep working untouched; legacy PDFs are
 * snapshotted lazily the first time they are opened in an editor.
 */
internal object Projects {
    private const val SNAPSHOT_DPI = 200
    private const val DIR_NAME = ".projects"

    fun root(scansDir: File): File = File(scansDir, DIR_NAME).apply { mkdirs() }
    fun dir(scansDir: File, pdfName: String): File = File(root(scansDir), pdfName)
    fun sourceFile(scansDir: File, pdfName: String, source: String): File = File(File(dir(scansDir, pdfName), "sources"), source)
    fun jsonFile(scansDir: File, pdfName: String): File = File(dir(scansDir, pdfName), "project.json")
    fun attachmentsDir(scansDir: File, pdfName: String): File = File(dir(scansDir, pdfName), "attachments").apply { mkdirs() }

    fun load(scansDir: File, pdfName: String): EditProject? {
        val f = jsonFile(scansDir, pdfName)
        if (!f.isFile) return null
        val p = EditProject.fromJson(f.readText())
        if (p == null) return null
        // Drop pages whose source file vanished so a damaged folder never crashes the editor.
        val pages = p.pages.filter { sourceFile(scansDir, pdfName, it.source).isFile }
        return if (pages.isEmpty()) null else p.copy(pages = pages)
    }

    fun save(scansDir: File, pdfName: String, project: EditProject) {
        dir(scansDir, pdfName).mkdirs()
        val tmp = File(dir(scansDir, pdfName), "project.json.tmp")
        tmp.writeText(project.toJson().toString())
        if (!tmp.renameTo(jsonFile(scansDir, pdfName))) {
            tmp.copyTo(jsonFile(scansDir, pdfName), overwrite = true)
            tmp.delete()
        }
    }

    /** Loads the project if it exists, else lazily snapshots the current PDF into page sources. */
    fun ensure(scansDir: File, pdfName: String, pdfFile: File): EditProject {
        load(scansDir, pdfName)?.let { return it }
        val pages = snapshotPdf(scansDir, pdfName, pdfFile)
        val project = EditProject(pages = pages)
        if (pages.isNotEmpty()) save(scansDir, pdfName, project)
        return project
    }

    /** Renders every page of [pdfFile] to an untouched JPEG source and returns project pages. */
    private fun snapshotPdf(scansDir: File, pdfName: String, pdfFile: File): List<ProjectPage> {
        val srcDir = File(dir(scansDir, pdfName), "sources").apply { mkdirs() }
        val out = ArrayList<ProjectPage>()
        val stamp = System.nanoTime()
        ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                for (i in 0 until r.pageCount) {
                    val pageW: Float
                    val pageH: Float
                    val bmp = r.openPage(i).use { p ->
                        pageW = p.width.toFloat()
                        pageH = p.height.toFloat()
                        val w = (p.width * SNAPSHOT_DPI / 72f).roundToInt().coerceAtLeast(1)
                        val h = (p.height * SNAPSHOT_DPI / 72f).roundToInt().coerceAtLeast(1)
                        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
                            b.eraseColor(Color.WHITE)
                            p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        }
                    }
                    val name = "src-$stamp-$i.jpg"
                    File(srcDir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 94, it) }
                    bmp.recycle()
                    out += ProjectPage(source = name, pageWidthPt = pageW, pageHeightPt = pageH)
                }
            }
        }
        return out
    }

    /** Appends all pages of [pdfs] as fresh source pages, never modifying existing sources. */
    suspend fun appendPdfs(scansDir: File, pdfName: String, pdfFile: File, pdfs: List<File>, onProgress: (Float) -> Unit = {}) {
        var project = ensure(scansDir, pdfName, pdfFile)
        val added = ArrayList<ProjectPage>()
        pdfs.filter { it.isFile && it.length() > 0 }.forEachIndexed { idx, pdf ->
            added += snapshotPdf(scansDir, pdfName, pdf)
            onProgress((idx + 1f) / (pdfs.size + 1))
        }
        if (added.isEmpty()) return
        project = project.copy(pages = project.pages + added)
        save(scansDir, pdfName, project)
        saveAndRender(scansDir, pdfName, pdfFile, project, onProgress)
    }

    suspend fun movePage(scansDir: File, pdfName: String, pdfFile: File, from: Int, to: Int, onProgress: (Float) -> Unit = {}) {
        val project = ensure(scansDir, pdfName, pdfFile)
        if (from !in project.pages.indices || to !in project.pages.indices || from == to) return
        val pages = project.pages.toMutableList()
        pages.add(to, pages.removeAt(from))
        val updated = project.copy(pages = pages)
        save(scansDir, pdfName, updated)
        saveAndRender(scansDir, pdfName, pdfFile, updated, onProgress)
    }

    suspend fun deletePage(scansDir: File, pdfName: String, pdfFile: File, index: Int, onProgress: (Float) -> Unit = {}) {
        val project = ensure(scansDir, pdfName, pdfFile)
        if (project.pages.size <= 1 || index !in project.pages.indices) return
        val updated = project.copy(pages = project.pages.filterIndexed { i, _ -> i != index })
        save(scansDir, pdfName, updated)
        saveAndRender(scansDir, pdfName, pdfFile, updated, onProgress)
    }

    suspend fun rotatePage(scansDir: File, pdfName: String, pdfFile: File, index: Int, onProgress: (Float) -> Unit = {}) {
        val project = ensure(scansDir, pdfName, pdfFile)
        if (index !in project.pages.indices) return
        val updated = project.copy(pages = project.pages.mapIndexed { i, p ->
            if (i == index) p.copy(edit = p.edit.copy(rotate = (p.edit.rotate + 1) % 4)) else p
        })
        save(scansDir, pdfName, updated)
        saveAndRender(scansDir, pdfName, pdfFile, updated, onProgress)
    }

    suspend fun updatePage(
        scansDir: File, pdfName: String, pdfFile: File, index: Int,
        transform: (ProjectPage) -> ProjectPage, onProgress: (Float) -> Unit = {},
    ) {
        val project = ensure(scansDir, pdfName, pdfFile)
        if (index !in project.pages.indices) return
        val updated = project.copy(pages = project.pages.mapIndexed { i, p -> if (i == index) transform(p) else p })
        save(scansDir, pdfName, updated)
        saveAndRender(scansDir, pdfName, pdfFile, updated, onProgress)
    }

    /** Persists turns the project's current pages into the visible flat PDF (atomically). */
    suspend fun saveAndRender(
        scansDir: File, pdfName: String, pdfFile: File, project: EditProject,
        onProgress: (Float) -> Unit = {},
        ai: (suspend (Bitmap, (Float) -> Unit) -> Bitmap)? = null,
    ) {
        if (project.pages.isEmpty()) return
        save(scansDir, pdfName, project)
        renderPdf(scansDir, pdfName, pdfFile, project, onProgress, ai)
    }

    private suspend fun renderPdf(
        scansDir: File, pdfName: String, pdfFile: File, project: EditProject,
        onProgress: (Float) -> Unit,
        ai: (suspend (Bitmap, (Float) -> Unit) -> Bitmap)?,
    ) {
        val tmp = File(pdfFile.parentFile, pdfFile.name + ".project")
        val doc = PdfDocument()
        try {
            val attDir = attachmentsDir(scansDir, pdfName)
            val total = project.pages.size
            project.pages.forEachIndexed { i, page ->
                val srcFile = sourceFile(scansDir, pdfName, page.source)
                val src = BitmapFactory.decodeFile(srcFile.path) ?: throw IllegalStateException("Missing page source: ${page.source}")
                var bmp = applyEdit(src, page.edit)
                if (page.edit.enhance == Enhance.AI && ai != null) {
                    val up = ai(bmp) { part -> onProgress((i + part) / total) }
                    if (up !== bmp) { if (bmp !== src) bmp.recycle(); bmp = up }
                }
                val pageW = page.pageWidthPt.roundToInt().coerceAtLeast(1)
                val pageH = page.pageHeightPt.roundToInt().coerceAtLeast(1)
                val pdfPage = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, i + 1).create())
                val canvas = pdfPage.canvas
                canvas.drawColor(Color.WHITE)
                val s = min(pageW / bmp.width.toFloat(), pageH / bmp.height.toFloat())
                val dw = bmp.width * s
                val dh = bmp.height * s
                val dest = RectF((pageW - dw) / 2f, (pageH - dh) / 2f, (pageW + dw) / 2f, (pageH + dh) / 2f)
                canvas.drawBitmap(bmp, null, dest, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
                val anns = annotationsFrom(attDir, page.annotationsJson)
                if (anns.isNotEmpty()) drawAnnotations(canvas, anns, pageW, pageH)
                doc.finishPage(pdfPage)
                if (bmp !== src) bmp.recycle()
                src.recycle()
                onProgress((i + 1f) / total)
            }
            tmp.outputStream().use { doc.writeTo(it) }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        } finally {
            runCatching { doc.close() }
        }
        if (!tmp.renameTo(pdfFile)) {
            tmp.copyTo(pdfFile, overwrite = true)
            tmp.delete()
        }
    }

    // ---- Editable annotations (coordinates are normalized to the page) ----

    fun annotationsFrom(attDir: File, json: String): List<PageAnnotation> {
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        val out = ArrayList<PageAnnotation>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optLong("id", i + 1L)
            when (o.optString("type")) {
                "sig" -> {
                    val f = File(attDir, o.optString("file"))
                    val bmp = if (f.isFile) BitmapFactory.decodeFile(f.path) else null
                    val r = o.optJSONArray("rect")
                    if (bmp != null && r != null && r.length() >= 4) {
                        out += PageAnnotation.Signature(id, bmp, NormalizedRect(
                            r.optDouble(0).toFloat(), r.optDouble(1).toFloat(),
                            r.optDouble(2).toFloat(), r.optDouble(3).toFloat(),
                        ))
                    }
                }
                "text" -> out += PageAnnotation.Text(
                    id, o.optString("text"), o.optDouble("x", 0.0).toFloat(),
                    o.optDouble("y", 0.0).toFloat(), o.optDouble("size", 0.03).toFloat().coerceAtLeast(0.005f),
                )
                "ink" -> {
                    val pts = o.optJSONArray("points") ?: JSONArray()
                    val points = (0 until pts.length()).mapNotNull { k ->
                        pts.optJSONArray(k)?.let { p -> if (p.length() >= 2) Offset(p.optDouble(0).toFloat(), p.optDouble(1).toFloat()) else null }
                    }
                    out += PageAnnotation.Ink(
                        id, points, o.optInt("color", 0xFF000000.toInt()), o.optDouble("width", 0.004).toFloat(),
                        o.optBoolean("highlighter", false),
                    )
                }
                "redact" -> {
                    val r = o.optJSONArray("rect")
                    if (r != null && r.length() >= 4) out += PageAnnotation.Redaction(
                        id, NormalizedRect(
                            r.optDouble(0).toFloat(), r.optDouble(1).toFloat(),
                            r.optDouble(2).toFloat(), r.optDouble(3).toFloat(),
                        ),
                    )
                }
            }
        }
        return out
    }

    fun annotationsToJson(attDir: File, annotations: List<PageAnnotation>): String {
        attDir.mkdirs()
        val arr = JSONArray()
        annotations.forEach { a ->
            val o = JSONObject()
            when (a) {
                is PageAnnotation.Signature -> {
                    val file = "sig-${System.nanoTime()}-${a.id}.png"
                    runCatching { File(attDir, file).outputStream().use { a.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                    o.put("type", "sig").put("id", a.id).put("file", file)
                        .put("rect", JSONArray().put(a.rect.left.toDouble()).put(a.rect.top.toDouble())
                            .put(a.rect.right.toDouble()).put(a.rect.bottom.toDouble()))
                }
                is PageAnnotation.Text -> o.put("type", "text").put("id", a.id).put("text", a.text)
                    .put("x", a.x.toDouble()).put("y", a.y.toDouble()).put("size", a.size.toDouble())
                is PageAnnotation.Ink -> {
                    val pts = JSONArray()
                    a.points.forEach { pts.put(JSONArray().put(it.x.toDouble()).put(it.y.toDouble())) }
                    o.put("type", "ink").put("id", a.id).put("points", pts)
                        .put("color", a.colorArgb).put("width", a.width.toDouble()).put("highlighter", a.highlighter)
                }
                is PageAnnotation.Redaction -> o.put("type", "redact").put("id", a.id)
                    .put("rect", JSONArray().put(a.rect.left.toDouble()).put(a.rect.top.toDouble())
                        .put(a.rect.right.toDouble()).put(a.rect.bottom.toDouble()))
            }
            if (o.length() > 0) arr.put(o)
        }
        return arr.toString()
    }

    // ---- Sidecar lifecycle (rename / trash / delete) ----

    fun rename(scansDir: File, oldPdfName: String, newPdfName: String) {
        val src = dir(scansDir, oldPdfName)
        if (src.isDirectory) {
            val dst = dir(scansDir, newPdfName)
            dst.parentFile?.mkdirs()
            if (!src.renameTo(dst)) runCatching { src.copyRecursively(dst, overwrite = true); src.deleteRecursively() }
        }
    }

    fun delete(scansDir: File, pdfName: String) {
        runCatching { dir(scansDir, pdfName).deleteRecursively() }
    }
}
