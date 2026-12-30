package app.uprint.android

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.text.format.DateUtils
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "PrintScanScanner"

/** A saved scan: a PDF in the app's private storage plus a small thumbnail of its first page. */
data class SavedScan(val file: File, val pages: Int) {
    val name: String get() = file.nameWithoutExtension
    val thumb: File get() = File(file.parentFile, ".thumbs/${file.nameWithoutExtension}.jpg")
    val sizeBytes: Long get() = file.length()
}

/** User organisation kept beside a scan: a virtual folder and free-form tags. */
data class ScanMeta(val folder: String? = null, val tags: List<String> = emptyList())

/** Scans live only on this phone (filesDir/scans); nothing is uploaded. */
class ScanStore(private val ctx: Context) {
    val dir: File get() = File(ctx.filesDir, "scans").apply { mkdirs(); File(this, ".thumbs").mkdirs() }

    fun list(limit: Int? = null): List<SavedScan> {
        runCatching { recoverLeftovers() }.onFailure { Log.w(TAG, "recover failed", it) }
        val files = dir.listFiles { f -> f.isFile && f.extension == "pdf" }.orEmpty()
            .sortedByDescending { it.lastModified() }
        // Only open as many PDFs as the caller needs (the home screen wants the newest few).
        return (if (limit != null) files.take(limit) else files).map { SavedScan(it, pageCount(it)) }
    }

    /** Where the ML Kit scanner writes its results (inside this app's cache). */
    private val scannerCache: File get() = File(ctx.cacheDir, "mlkit_docscan_ui_client")

    /**
     * A finished scan whose result never reached the app (e.g. the activity was recreated meanwhile) is still in the
     * scanner's cache: keep it instead of losing it. Only files older than a few seconds, so a result that is being
     * delivered right now is saved by [save] instead.
     */
    private fun recoverLeftovers() {
        val old = System.currentTimeMillis() - 15_000
        scannerCache.listFiles().orEmpty().filter { it.isFile && it.lastModified() < old }.forEach { f ->
            if (f.extension.equals("pdf", true)) {
                val out = File(dir, uniqueName("Scan " + stamp(f.lastModified())) + ".pdf")
                if (runCatching { f.copyTo(out); f.delete() }.isSuccess) {
                    runCatching { writeThumbFromPdf(out, SavedScan(out, 0).thumb) }
                    Log.i(TAG, "recovered scan ${out.name}")
                    DriveBackup.schedule(ctx)
                }
            } else f.delete()
        }
    }

    private fun stamp(t: Long) = SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(Date(t))

    private fun pageCount(f: File): Int = runCatching {
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { PdfRenderer(it).use { r -> r.pageCount } }
    }.getOrDefault(0)

    /** Pre-auto-clean original PDFs live here so users can always revert to the scanner's raw page. */
    private val origDir: File get() = File(dir, ".orig").apply { mkdirs() }
    private fun origFile(scan: SavedScan) = File(origDir, scan.file.name)
    fun hasOriginal(scan: SavedScan): Boolean = origFile(scan).isFile

    /** Saves an untouched copy of [scan] to `.orig/` if one does not already exist. */
    fun ensureOriginalBackup(scan: SavedScan) {
        val orig = origFile(scan)
        if (!orig.isFile && scan.file.isFile) runCatching { scan.file.copyTo(orig, overwrite = false) }
    }

    /** Restores the raw pre-auto-clean PDF saved for [scan]; returns true if restored. */
    fun restoreOriginal(scan: SavedScan): Boolean {
        val orig = origFile(scan)
        if (!orig.isFile) return false
        orig.copyTo(scan.file, overwrite = true)
        orig.delete()
        Projects.delete(dir, scan.file.name)
        refresh(scan)
        return true
    }

    /** Copies the scanner's PDF (and a thumbnail from its first page image) into app storage. */
    fun save(pdf: Uri, firstPage: Uri?, autoClean: Boolean = true): SavedScan {
        val name = uniqueName("Scan " + stamp(System.currentTimeMillis()))
        val out = File(dir, "$name.pdf")
        val input = ctx.contentResolver.openInputStream(pdf) ?: error("Cannot read the scanned PDF")
        input.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
        // Keep a copy of the untouched scanner PDF before running auto-clean so EditScan can revert.
        val origBackup = if (autoClean) File(origDir, out.name).also { runCatching { out.copyTo(it, overwrite = true) } } else null
        val cleaned = autoClean && runCatching { ScanAutoClean.enhanceInPlace(out) }.getOrDefault(false)
        if (!cleaned) origBackup?.delete()
        val scan = SavedScan(out, pageCount(out))
        val thumbOk = if (!cleaned) firstPage?.let { u -> runCatching { writeThumb(u, scan.thumb) }.isSuccess } ?: false else false
        if (!thumbOk) runCatching { writeThumbFromPdf(out, scan.thumb) }
        // The scanner's own copies are no longer needed.
        listOfNotNull(pdf, firstPage).forEach { u -> if (u.scheme == "file") u.path?.let { File(it) }?.takeIf { it.parentFile == scannerCache }?.delete() }
        Log.i(TAG, "saved scan ${out.name}, ${scan.pages} page(s)")
        DriveBackup.schedule(ctx) // no-op unless the user turned on Google Drive backup
        return scan
    }

    /** Imports an external PDF content [uri] into My scans using its display name when available. */
    fun importPdfUri(uri: Uri, fallbackName: String = "Imported", autoClean: Boolean = false): SavedScan {
        val rawName = runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        val baseName = rawName?.removeSuffix(".pdf")?.removeSuffix(".PDF")
            ?.replace(Regex("""[\\/:*?"<>|\n\r]"""), "_")
            ?.trim()
            ?.take(60)
            ?.takeIf { it.isNotEmpty() && !it.startsWith(".") }
            ?: "$fallbackName ${stamp(System.currentTimeMillis())}"
        val tmp = File(ctx.cacheDir, "import-pdf-${System.currentTimeMillis()}.pdf")
        try {
            ctx.contentResolver.openInputStream(uri)?.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                ?: error("Cannot read the PDF")
            return importPdf(tmp, baseName, autoClean = autoClean)
        } finally {
            tmp.delete()
        }
    }

    /**
     * Keeps the card sides of an ID card scan (for laying out copies, see IdCardScreen) and saves a one-copy ID card
     * PDF in My scans.
     */
    fun saveIdCard(pages: List<Uri>, autoClean: Boolean = true): SavedScan {
        val out = File(dir, uniqueName(ID_CARD_PREFIX + stamp(System.currentTimeMillis())) + ".pdf")
        val sides = IdCardSheet.saveSides(ctx, pages)
        val enhance = if (autoClean) IdCardSheet.Enhance.MAGIC else IdCardSheet.Enhance.ORIGINAL
        val cleaned = if (enhance != IdCardSheet.Enhance.ORIGINAL) runCatching { sides.map { IdCardSheet.enhance(it, enhance) } }.getOrNull() else null
        try { IdCardSheet.write(cleaned ?: sides, 1, false, IdCardSheet.Layout.SINGLE, out) }
        catch (t: Throwable) { out.delete(); sides.forEach { it.recycle() }; throw t }
        finally { cleaned?.forEachIndexed { i, b -> if (b !== sides[i]) runCatching { b.recycle() } } }
        markIdCard(out, IdCardSheet.Layout.SINGLE)
        // Keep the raw sides and settings beside this PDF too, so it can be edited from My scans instead of rescanning.
        // The saved preset is MAGIC by default, so opening the template starts from the auto-cleaned view.
        runCatching { writeTemplateDetails(out, sides, 1, false, IdCardSheet.Layout.SINGLE, enhance) }
            .onFailure { Log.w(TAG, "template details not saved", it) }
        sides.forEach { it.recycle() }
        val scan = SavedScan(out, pageCount(out))
        runCatching { writeThumbFromPdf(out, scan.thumb) }
        pages.forEach { u -> if (u.scheme == "file") u.path?.let { File(it) }?.takeIf { it.parentFile == scannerCache }?.delete() }
        Log.i(TAG, "saved ID card copy ${out.name} from ${pages.size} side(s)")
        DriveBackup.schedule(ctx)
        return scan
    }

    /**
     * Saves an ID card template in My scans, so it can be printed again later without scanning. [name] is the
     * readable part of the file name; it always starts with "ID card". The PDF is written from [sides] (the cleaned-up
     * copy), while the card sides and the chosen settings are kept beside it from [originals], so the template can be
     * edited later from My scans (and cleaned up differently).
     */
    fun saveIdCardTemplate(originals: List<Bitmap>, sides: List<Bitmap>, copies: Int, large: Boolean, layout: IdCardSheet.Layout, enhance: IdCardSheet.Enhance, name: String): SavedScan {
        val out = File(dir, uniqueName(ID_CARD_PREFIX + name + " " + stamp(System.currentTimeMillis())) + ".pdf")
        runCatching { IdCardSheet.write(sides, copies, large, layout, out) }.onFailure { out.delete(); throw it }
        markIdCard(out, layout)
        runCatching { writeTemplateDetails(out, originals, copies, large, layout, enhance) }
            .onFailure { Log.w(TAG, "template details not saved", it) }
        val scan = SavedScan(out, pageCount(out))
        runCatching { writeThumbFromPdf(out, scan.thumb) }
        Log.i(TAG, "saved ID card template ${out.name}")
        DriveBackup.schedule(ctx)
        return scan
    }

    /** An editable ID card template: the settings and card sides kept beside its PDF. */
    data class IdCardTemplate(val layout: IdCardSheet.Layout, val copies: Int, val large: Boolean, val enhance: IdCardSheet.Enhance, val sideFiles: List<File>)

    /** The template details of [scan], or null for a plain ID card copy saved without them. */
    fun templateOf(scan: SavedScan): IdCardTemplate? = runCatching {
        val json = File(idMarks, scan.file.name + TEMPLATE_JSON).takeIf { it.isFile } ?: return null
        val o = JSONObject(json.readText())
        val sides = (0 until o.optInt("sides", 1)).mapNotNull { i -> File(idMarks, scan.file.name + "." + sideName(i)).takeIf { it.isFile } }
        if (sides.isEmpty()) return null
        IdCardTemplate(IdCardSheet.Layout.valueOf(o.getString("layout")), o.optInt("copies", 4), o.optBoolean("large", false),
            runCatching { IdCardSheet.Enhance.valueOf(o.optString("enhance")) }.getOrDefault(IdCardSheet.Enhance.ORIGINAL), sides)
    }.getOrNull()

    private fun sideName(i: Int) = if (i == 0) "front.jpg" else "back.jpg"

    /** Saves the card sides + the chosen settings beside [pdf], so the template can be edited later. */
    private fun writeTemplateDetails(pdf: File, sides: List<Bitmap>, copies: Int, large: Boolean, layout: IdCardSheet.Layout, enhance: IdCardSheet.Enhance) {
        File(idMarks, pdf.name + TEMPLATE_JSON).writeText(JSONObject().put("layout", layout.name)
            .put("copies", copies).put("large", large).put("sides", sides.size).put("enhance", enhance.name).toString())
        sides.forEachIndexed { i, b ->
            File(idMarks, pdf.name + "." + sideName(i)).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        }
    }

    /** ID card PDFs carry a small marker beside them (kept on rename), so the print screen knows how to print them. */
    private val idMarks: File get() = File(dir, ".idcard").apply { mkdirs() }

    /** Folder/tag metadata, one small JSON per scan (keyed by file name, like the ID card markers). */
    private val metaDir: File get() = File(dir, ".meta").apply { mkdirs() }
    private fun metaFile(scan: SavedScan) = File(metaDir, scan.file.name + ".json")
    private fun readMeta(f: File): ScanMeta = runCatching {
        if (!f.isFile) return ScanMeta()
        val o = JSONObject(f.readText())
        val arr = o.optJSONArray("tags")
        val tags = if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        ScanMeta(o.optString("folder").takeIf { it.isNotBlank() }, tags)
    }.getOrDefault(ScanMeta())

    fun metaOf(scan: SavedScan): ScanMeta = readMeta(metaFile(scan))

    /** Metadata of every scan that has some, keyed by file name. */
    fun allMeta(): Map<String, ScanMeta> = metaDir.listFiles { f -> f.isFile && f.extension == "json" }.orEmpty()
        .mapNotNull { f ->
            val m = readMeta(f)
            if (m.folder == null && m.tags.isEmpty()) null else f.name.removeSuffix(".json") to m
        }.toMap()

    fun setMeta(scan: SavedScan, meta: ScanMeta) {
        if (meta.folder == null && meta.tags.isEmpty()) { metaFile(scan).delete(); return }
        metaFile(scan).writeText(JSONObject().put("folder", meta.folder ?: "").put("tags", org.json.JSONArray(meta.tags)).toString())
    }

    fun moveToFolder(scans: List<SavedScan>, folder: String?) = scans.forEach { setMeta(it, metaOf(it).copy(folder = folder)) }

    fun addTag(scans: List<SavedScan>, tag: String) = scans.forEach { s ->
        val t = tag.trim()
        if (t.isNotEmpty()) { val m = metaOf(s); if (t !in m.tags) setMeta(s, m.copy(tags = m.tags + t)) }
    }

    /** Combines pictures into one PDF (one page per picture) and saves it in My scans. */
    fun saveImagesAsPdf(images: List<Uri>, autoEnhance: Boolean = true): SavedScan {
        val out = File(dir, uniqueName("Photos " + stamp(System.currentTimeMillis())) + ".pdf")
        try { ImagePdf.write(ctx, images, out, autoEnhance) } catch (t: Throwable) { out.delete(); throw t }
        if (autoEnhance) {
            runCatching { ImagePdf.write(ctx, images, File(origDir, out.name), autoEnhance = false) }
        }
        val scan = SavedScan(out, pageCount(out))
        runCatching { writeThumbFromPdf(out, scan.thumb) }
        Log.i(TAG, "saved ${images.size} picture(s) as ${out.name}")
        DriveBackup.schedule(ctx)
        return scan
    }

    /**
     * Copies an already-merged PDF into the scan library with a thumbnail. When [autoClean] is
     * on and the PDF is image-only scanner output, every page is auto-cleaned and auto-cropped;
     * the untouched file is kept in `.orig/` so Edit scan can restore it.
     */
    fun importPdf(source: File, name: String, autoClean: Boolean = false): SavedScan {
        val out = File(dir, uniqueName(name) + ".pdf")
        source.copyTo(out, overwrite = true)
        if (autoClean && ScanAutoClean.looksLikeScannedPdf(out)) {
            val backup = File(origDir, out.name)
            val backedUp = runCatching { out.copyTo(backup, overwrite = true) }.isSuccess
            val cleaned = runCatching { ScanAutoClean.enhanceInPlace(out) }.getOrDefault(false)
            if (!cleaned && backedUp) runCatching { backup.delete() }
        }
        val scan = SavedScan(out, pageCount(out))
        runCatching { writeThumbFromPdf(out, scan.thumb) }
        DriveBackup.schedule(ctx)
        return scan
    }

    /** Recognised text of a scan (empty when OCR has not run yet), kept beside it like the metadata. */
    private val ocrDir: File get() = File(dir, ".ocr").apply { mkdirs() }
    private fun ocrFile(scan: SavedScan) = File(ocrDir, scan.file.name + ".txt")

    fun ocrTextOf(scan: SavedScan): String? = ocrFile(scan).takeIf { it.isFile }?.readText()?.takeIf { it.isNotBlank() }

    fun setOcrText(scan: SavedScan, text: String) {
        if (text.isBlank()) ocrFile(scan).delete() else ocrFile(scan).writeText(text)
    }

    /** All recognised texts, keyed by file name, so the Files search can look inside documents. */
    fun allOcr(): Map<String, String> = ocrDir.listFiles { f -> f.isFile && f.extension == "txt" }.orEmpty()
        .mapNotNull { f -> f.readText().takeIf { it.isNotBlank() }?.let { f.name.removeSuffix(".txt") to it } }
        .toMap()
    private fun markIdCard(pdf: File, layout: IdCardSheet.Layout) {
        idMarks.listFiles { f -> f.name.startsWith(pdf.name + ".") }?.forEach { it.delete() }
        File(idMarks, pdf.name + "." + layout.name.lowercase()).createNewFile()
    }

    private fun writeThumbFromPdf(pdf: File, target: File) {
        ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                r.openPage(0).use { page ->
                    val w = 300; val h = (w.toFloat() * page.height / page.width).toInt().coerceIn(1, 1200)
                    val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    b.eraseColor(android.graphics.Color.WHITE)
                    page.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    target.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 80, it) }; b.recycle()
                }
            }
        }
    }

    private fun writeThumb(page: Uri, target: File) {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(page)?.use { BitmapFactory.decodeStream(it, null, o) }
        var s = 1; while (o.outWidth / s > 400) s *= 2
        val b = ctx.contentResolver.openInputStream(page)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) } ?: return
        target.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 80, it) }; b.recycle()
    }

    private fun uniqueName(base: String): String {
        var n = base; var i = 2
        while (File(dir, "$n.pdf").exists()) n = "$base ($i)".also { i++ }
        return n
    }

    /** Renames a scan; returns false if the name is invalid or taken. */
    fun rename(scan: SavedScan, newName: String): Boolean {
        val clean = newName.trim().replace(Regex("""[\\/:*?"<>|\n\r]"""), "_").take(80)
        if (clean.isEmpty() || clean.startsWith(".")) return false
        val target = File(dir, "$clean.pdf")
        if (target.exists()) return false
        val oldThumb = scan.thumb
        val oldName = scan.file.name
        if (!scan.file.renameTo(target)) return false
        oldThumb.renameTo(File(dir, ".thumbs/$clean.jpg"))
        idMarks.listFiles { f -> f.name.startsWith("$oldName.") }?.forEach { it.renameTo(File(idMarks, target.name + it.name.removePrefix(oldName))) }
        File(metaDir, "$oldName.json").takeIf { it.isFile }?.renameTo(File(metaDir, target.name + ".json"))
        File(ocrDir, "$oldName.txt").takeIf { it.isFile }?.renameTo(File(ocrDir, target.name + ".txt"))
        File(origDir, oldName).takeIf { it.isFile }?.renameTo(File(origDir, target.name))
        Projects.rename(dir, oldName, target.name)
        return true
    }

    /** A soft-deleted scan sitting in the Recycle Bin (can be restored or deleted forever). */
    data class TrashEntry(val id: String, val name: String, val pdf: File, val deletedAt: Long, val sizeBytes: Long)

    private val trashDir: File get() = File(dir, ".trash").apply { mkdirs() }

    /**
     * Soft-deletes a scan by moving its PDF, thumbnail, metadata, OCR text and ID card markers
     * into `.trash/<id>/` so the user can recover it later.
     */
    fun moveToTrash(scan: SavedScan) {
        val id = "${System.currentTimeMillis()}-${scan.file.name.hashCode().toUInt()}"
        val slot = File(trashDir, id).apply { mkdirs() }
        val dstPdf = File(slot, "doc.pdf")
        if (!scan.file.renameTo(dstPdf)) {
            scan.file.copyTo(dstPdf, overwrite = true)
            scan.file.delete()
        }
        if (scan.thumb.isFile) scan.thumb.renameTo(File(slot, "thumb.jpg"))
        val mf = metaFile(scan)
        if (mf.isFile) mf.renameTo(File(slot, "meta.json"))
        val of = ocrFile(scan)
        if (of.isFile) of.renameTo(File(slot, "ocr.txt"))
        val orig = origFile(scan)
        if (orig.isFile) orig.renameTo(File(slot, "orig.pdf"))
        val projDir = Projects.dir(dir, scan.file.name)
        if (projDir.isDirectory) {
            val dst = File(slot, "project")
            if (!projDir.renameTo(dst)) runCatching { projDir.copyRecursively(dst, overwrite = true); projDir.deleteRecursively() }
        }
        idMarks.listFiles { f -> f.name.startsWith(scan.file.name + ".") }?.forEach { m ->
            val suffix = m.name.removePrefix(scan.file.name + ".")
            m.renameTo(File(slot, "id.$suffix"))
        }
        File(slot, "entry.json").writeText(
            JSONObject()
                .put("name", scan.name)
                .put("fileName", scan.file.name)
                .put("deletedAt", System.currentTimeMillis())
                .toString(),
        )
    }

    /** Lists all items currently in the Recycle Bin, newest deleted first, purging items older than 30 days. */
    fun listTrash(maxAgeDays: Long = 30): List<TrashEntry> {
        val cutoff = System.currentTimeMillis() - maxAgeDays * 86_400_000L
        return trashDir.listFiles { f -> f.isDirectory }.orEmpty().mapNotNull { slot ->
            val info = File(slot, "entry.json")
            val pdf = File(slot, "doc.pdf")
            if (!pdf.isFile || !info.isFile) { slot.deleteRecursively(); return@mapNotNull null }
            val o = runCatching { JSONObject(info.readText()) }.getOrNull() ?: return@mapNotNull null
            val deletedAt = o.optLong("deletedAt", slot.lastModified())
            if (deletedAt < cutoff) { slot.deleteRecursively(); return@mapNotNull null }
            TrashEntry(
                id = slot.name,
                name = o.optString("name", "Scan"),
                pdf = pdf,
                deletedAt = deletedAt,
                sizeBytes = pdf.length(),
            )
        }.sortedByDescending { it.deletedAt }
    }

    /** Restores a [TrashEntry] back into My scans (with a unique name if one already exists). */
    fun restoreFromTrash(entry: TrashEntry): SavedScan {
        val slot = File(trashDir, entry.id)
        val restoredName = uniqueName(entry.name)
        val targetPdf = File(dir, "$restoredName.pdf")
        if (!entry.pdf.renameTo(targetPdf)) {
            entry.pdf.copyTo(targetPdf, overwrite = true)
            entry.pdf.delete()
        }
        val scan = SavedScan(targetPdf, pageCount(targetPdf))
        val thumb = File(slot, "thumb.jpg")
        if (thumb.isFile) thumb.renameTo(scan.thumb) else runCatching { writeThumbFromPdf(targetPdf, scan.thumb) }
        val meta = File(slot, "meta.json")
        if (meta.isFile) meta.renameTo(metaFile(scan))
        val ocr = File(slot, "ocr.txt")
        if (ocr.isFile) ocr.renameTo(ocrFile(scan))
        val orig = File(slot, "orig.pdf")
        if (orig.isFile) orig.renameTo(origFile(scan))
        val proj = File(slot, "project")
        if (proj.isDirectory) {
            val dst = Projects.dir(dir, targetPdf.name)
            dst.parentFile?.mkdirs()
            if (!proj.renameTo(dst)) runCatching { proj.copyRecursively(dst, overwrite = true) }
        }
        slot.listFiles { f -> f.name.startsWith("id.") }?.forEach { m ->
            val suffix = m.name.removePrefix("id.")
            m.renameTo(File(idMarks, "${targetPdf.name}.$suffix"))
        }
        slot.deleteRecursively()
        DriveBackup.schedule(ctx)
        return scan
    }

    /** Permanently deletes one item from the Recycle Bin. */
    fun deleteTrashForever(entry: TrashEntry) {
        File(trashDir, entry.id).deleteRecursively()
    }

    /** Permanently empties the Recycle Bin. */
    fun emptyTrash() {
        trashDir.listFiles()?.forEach { it.deleteRecursively() }
    }

    fun delete(scan: SavedScan) {
        scan.file.delete(); scan.thumb.delete()
        idMarks.listFiles { f -> f.name.startsWith(scan.file.name + ".") }?.forEach { it.delete() }
        metaFile(scan).delete()
        ocrFile(scan).delete()
        origFile(scan).delete()
        Projects.delete(dir, scan.file.name)
    }

    /** After the PDF was edited in place: new thumbnail, and the backup picks the new file up. */
    fun refresh(scan: SavedScan) {
        runCatching { writeThumbFromPdf(scan.file, scan.thumb) }
        DriveBackup.schedule(ctx)
    }

    fun uri(scan: SavedScan): Uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.exports", scan.file)

    fun shareIntent(scan: SavedScan): Intent = Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"; putExtra(Intent.EXTRA_STREAM, uri(scan)); putExtra(Intent.EXTRA_SUBJECT, scan.name)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }, null)

    /** Shares one or several PDFs at once (multi-select in the document manager). */
    fun shareIntent(scans: List<SavedScan>): Intent {
        if (scans.size == 1) return shareIntent(scans.first())
        val uris = scans.map { uri(it) }
        return Intent.createChooser(Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "application/pdf"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newRawUri("scans", uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        }, null)
    }

    fun exportTo(scan: SavedScan, target: Uri) {
        ctx.contentResolver.openOutputStream(target)!!.use { o -> scan.file.inputStream().use { it.copyTo(o) } }
    }

    companion object {
        /** File names of ID card copies start with this (kept in English so it does not depend on the app language). */
        const val ID_CARD_PREFIX = IdCardSheet.NAME_PREFIX
        /** Settings + card sides saved beside an ID card template PDF (in the .idcard marker folder). */
        const val TEMPLATE_JSON = ".template.json"
        /** True for an ID card copy made by [saveIdCard], which should print at actual size to keep the card's real size. */
        fun isIdCard(uri: Uri?): Boolean = uri?.lastPathSegment?.substringAfterLast('/')?.startsWith(ID_CARD_PREFIX) == true

        /**
         * The ID card template of a document, or null for any other document: from the marker saved beside it in My
         * scans (survives renaming), else from its name (e.g. a copy restored from Google Drive).
         */
        fun idCardLayout(ctx: Context, uri: Uri?): IdCardSheet.Layout? {
            val name = uri?.lastPathSegment?.substringAfterLast('/') ?: return null
            File(ctx.filesDir, "scans/.idcard").listFiles { f ->
                f.name.startsWith("$name.") && f.name.substringAfterLast('.').lowercase() in setOf("single", "multi", "duplex")
            }?.firstOrNull()?.let { m ->
                return runCatching { IdCardSheet.Layout.valueOf(m.name.substringAfterLast('.').uppercase()) }.getOrNull()
            }
            if (!name.startsWith(ID_CARD_PREFIX)) return null
            return if (name.contains("two-sided", ignoreCase = true)) IdCardSheet.Layout.DUPLEX else IdCardSheet.Layout.MULTI
        }
    }
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
    return null
}

/**
 * Google ML Kit document scanner (edge detection, crop, filters, multi-page), via Google Play services.
 * Runs on the device; images are not uploaded. [onUnavailable] is called when the phone has no Play services or the
 * scanner module could not be installed, so the caller can fall back to the plain camera.
 */
@Composable
fun rememberDocumentScanner(onScanned: (SavedScan) -> Unit, onUnavailable: (String) -> Unit, idCard: Boolean = false, autoClean: Boolean = true): () -> Unit {
    val ctx = LocalContext.current
    val store = remember { ScanStore(ctx) }
    val scope = rememberCoroutineScope()
    var fallbackPhoto by remember { mutableStateOf<File?>(null) }
    val cameraFallback = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val photo = fallbackPhoto
        fallbackPhoto = null
        if (!ok || photo == null || !photo.isFile) { photo?.delete(); return@rememberLauncherForActivityResult }
        val photoUri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.exports", photo)
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    if (idCard) store.saveIdCard(listOf(photoUri), autoClean)
                    else store.saveImagesAsPdf(listOf(photoUri), autoEnhance = autoClean)
                }.also { photo.delete() }
            }
            saved.onSuccess { s ->
                Analytics(ctx).log(if (idCard) "id_card_saved" else "scan_saved", mapOf("pages" to s.pages, "fallback" to 1))
                onScanned(s)
            }.onFailure {
                onUnavailable(it.message ?: it.javaClass.simpleName)
            }
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        Log.i(TAG, "scanner result ${res.resultCode}")
        if (res.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val r = GmsDocumentScanningResult.fromActivityResultIntent(res.data)
        val pdf = r?.pdf?.uri
        val images = r?.pages?.map { it.imageUri }.orEmpty()
        if (if (idCard) images.isEmpty() else pdf == null) {
            Toast.makeText(ctx, R.string.scan_export_failed, Toast.LENGTH_LONG).show(); return@rememberLauncherForActivityResult
        }
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { if (idCard) store.saveIdCard(images, autoClean) else store.save(pdf!!, images.firstOrNull(), autoClean) }
            }
            saved.onSuccess { s ->
                Analytics(ctx).log(if (idCard) "id_card_saved" else "scan_saved", mapOf("pages" to if (idCard) images.size else s.pages))
                PlayReview.recordSuccess(ctx.findActivity())
                onScanned(s)
            }
                .onFailure {
                    Log.w(TAG, "saving scan failed", it)
                    Toast.makeText(ctx, ctx.getString(R.string.scan_export_failed) + ": " + (it.message ?: ""), Toast.LENGTH_LONG).show()
                }
        }
    }
    // ID card: say what to do (front, then +, then back) before the scanner opens, which looks the same as for documents.
    var showIdHelp by remember { mutableStateOf(false) }
    val start = remember(launcher, idCard) {
        {
            val activity = ctx.findActivity()
            if (activity == null) onUnavailable("No activity")
            else {
                val builder = GmsDocumentScannerOptions.Builder()
                    .setGalleryImportAllowed(true)
                    .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                // An ID card copy needs the cropped page images (front, back); a document needs the PDF too.
                if (idCard) builder.setPageLimit(2).setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
                else builder.setPageLimit(100).setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG, GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
                val options = builder.build()
                GmsDocumentScanning.getClient(options).getStartScanIntent(activity)
                    .addOnSuccessListener { sender -> launcher.launch(IntentSenderRequest.Builder(sender).build()) }
                    .addOnFailureListener { e ->
                        // Fallback to the system camera app on non-GMS or offline first-run phones.
                        val launched = runCatching {
                            val dir = File(ctx.cacheDir, "scans").apply { mkdirs() }
                            val photo = File(dir, "cam-${System.currentTimeMillis()}.jpg")
                            fallbackPhoto = photo
                            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.exports", photo)
                            cameraFallback.launch(uri)
                        }.isSuccess
                        if (!launched) {
                            fallbackPhoto?.delete()
                            fallbackPhoto = null
                            onUnavailable(e.message ?: e.javaClass.simpleName)
                        }
                    }
            }
        }
    }
    if (showIdHelp) AlertDialog(onDismissRequest = { showIdHelp = false },
        title = { Text(stringResource(R.string.id_card_help_title)) },
        text = { Text(stringResource(R.string.id_card_help_body)) },
        confirmButton = { Button(onClick = { showIdHelp = false; start() }) { Text(stringResource(R.string.id_card_help_start)) } },
        dismissButton = { TextButton(onClick = { showIdHelp = false }) { Text(stringResource(R.string.cancel)) } })
    return remember(start, idCard) { { if (idCard) showIdHelp = true else start() } }
}

@Composable
internal fun Thumb(s: SavedScan, modifier: Modifier) {
    val stamp = s.file.lastModified()
    var img by remember(s.thumb.path, stamp) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(s.thumb.path, stamp) {
        img = withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(s.thumb.path)?.asImageBitmap() }.getOrNull() }
    }
    Box(modifier.background(Color.White), contentAlignment = Alignment.Center) {
        img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } ?: Text("PDF", color = Color.Gray)
    }
}
