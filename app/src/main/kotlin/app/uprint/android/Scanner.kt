package app.uprint.android

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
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
}

/** Scans live only on this phone (filesDir/scans); nothing is uploaded. */
class ScanStore(private val ctx: Context) {
    val dir: File get() = File(ctx.filesDir, "scans").apply { mkdirs(); File(this, ".thumbs").mkdirs() }

    fun list(): List<SavedScan> {
        runCatching { recoverLeftovers() }.onFailure { Log.w(TAG, "recover failed", it) }
        return dir.listFiles { f -> f.isFile && f.extension == "pdf" }.orEmpty()
            .sortedByDescending { it.lastModified() }.map { SavedScan(it, pageCount(it)) }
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

    /** Copies the scanner's PDF (and a thumbnail from its first page image) into app storage. */
    fun save(pdf: Uri, firstPage: Uri?): SavedScan {
        val name = uniqueName("Scan " + stamp(System.currentTimeMillis()))
        val out = File(dir, "$name.pdf")
        val input = ctx.contentResolver.openInputStream(pdf) ?: error("Cannot read the scanned PDF")
        input.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
        val scan = SavedScan(out, pageCount(out))
        val thumbOk = firstPage?.let { u -> runCatching { writeThumb(u, scan.thumb) }.isSuccess } ?: false
        if (!thumbOk) runCatching { writeThumbFromPdf(out, scan.thumb) }
        // The scanner's own copies are no longer needed.
        listOfNotNull(pdf, firstPage).forEach { u -> if (u.scheme == "file") u.path?.let { File(it) }?.takeIf { it.parentFile == scannerCache }?.delete() }
        Log.i(TAG, "saved scan ${out.name}, ${scan.pages} page(s)")
        DriveBackup.schedule(ctx) // no-op unless the user turned on Google Drive backup
        return scan
    }

    /**
     * Keeps the card sides of an ID card scan (for laying out copies, see IdCardScreen) and saves a one-copy ID card
     * PDF in My scans.
     */
    fun saveIdCard(pages: List<Uri>): SavedScan {
        val out = File(dir, uniqueName(ID_CARD_PREFIX + stamp(System.currentTimeMillis())) + ".pdf")
        val sides = IdCardSheet.saveSides(ctx, pages)
        try { IdCardSheet.write(sides, 1, false, IdCardSheet.Layout.SINGLE, out) }
        catch (t: Throwable) { out.delete(); sides.forEach { it.recycle() }; throw t }
        markIdCard(out, IdCardSheet.Layout.SINGLE)
        // Keep the sides and settings beside this PDF too, so it can be edited from My scans instead of rescanning.
        runCatching { writeTemplateDetails(out, sides, 1, false, IdCardSheet.Layout.SINGLE, IdCardSheet.Enhance.ORIGINAL) }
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
        return true
    }

    fun delete(scan: SavedScan) {
        scan.file.delete(); scan.thumb.delete()
        idMarks.listFiles { f -> f.name.startsWith(scan.file.name + ".") }?.forEach { it.delete() }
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
fun rememberDocumentScanner(onScanned: (SavedScan) -> Unit, onUnavailable: (String) -> Unit, idCard: Boolean = false): () -> Unit {
    val ctx = LocalContext.current
    val store = remember { ScanStore(ctx) }
    val scope = rememberCoroutineScope()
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
                runCatching { if (idCard) store.saveIdCard(images) else store.save(pdf!!, images.firstOrNull()) }
            }
            saved.onSuccess { s -> Analytics(ctx).log(if (idCard) "id_card_saved" else "scan_saved", mapOf("pages" to if (idCard) images.size else s.pages)); onScanned(s) }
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
                    .addOnFailureListener { e -> onUnavailable(e.message ?: e.javaClass.simpleName) }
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

/** "My scans": scan new documents, then print, share, save to phone, rename or delete them. */
@Composable
fun ScansScreen(onPrint: (Uri) -> Unit, onIdCard: () -> Unit, onEditTemplate: (SavedScan) -> Unit, onEditScan: (SavedScan) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { ScanStore(ctx) }
    val scope = rememberCoroutineScope()
    var scans by remember { mutableStateOf<List<SavedScan>?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<SavedScan?>(null) }
    var deleting by remember { mutableStateOf<SavedScan?>(null) }
    var exporting by remember { mutableStateOf<SavedScan?>(null) }
    fun reload() { scope.launch { scans = withContext(Dispatchers.IO) { store.list() } } }
    LaunchedEffect(Unit) { reload() }
    val unavailable = stringResource(R.string.scanner_unavailable)
    val scan = rememberDocumentScanner(onScanned = { reload(); message = null }, onUnavailable = { message = unavailable + "\n(" + it + ")" })
    // ID card copy opens the copies / size screen; a one-copy PDF is also kept in the list.
    val scanIdCard = rememberDocumentScanner(onScanned = { reload(); message = null; onIdCard() },
        onUnavailable = { message = unavailable + "\n(" + it + ")" }, idCard = true)
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { target ->
        val s = exporting; exporting = null
        if (target != null && s != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { store.exportTo(s, target) }.isSuccess }
            message = ctx.getString(if (ok) R.string.scan_exported else R.string.scan_export_failed)
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.my_scans), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text(stringResource(R.string.back)) }
        }
        Button(onClick = scan, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.scan_new)) }
        OutlinedButton(onClick = scanIdCard, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.id_card_copy)) }
        Text(stringResource(R.string.scan_privacy), style = MaterialTheme.typography.bodySmall)
        message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        val list = scans
        when {
            list == null -> CircularProgressIndicator()
            list.isEmpty() -> Text(stringResource(R.string.no_scans), style = MaterialTheme.typography.bodyMedium)
            else -> LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(list, key = { it.file.path }) { s ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Thumb(s, Modifier.size(64.dp, 88.dp).clickable { onPrint(store.uri(s)) })
                            Column(Modifier.weight(1f)) {
                                Text(s.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(ctx.resources.getQuantityString(R.plurals.scan_pages, s.pages, s.pages) + " • " +
                                    DateUtils.getRelativeTimeSpanString(s.file.lastModified()), style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    TextButton(onClick = { onPrint(store.uri(s)) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text(stringResource(R.string.print_action)) }
                                    TextButton(onClick = { runCatching { ctx.startActivity(store.shareIntent(s)) } }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text(stringResource(R.string.share)) }
                                    TextButton(onClick = { exporting = s; exportLauncher.launch(s.name + ".pdf") }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text(stringResource(R.string.save)) }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    // ID card templates reopen their copy screen; any other scan opens the page editor.
                                    TextButton(onClick = { if (store.templateOf(s) != null) onEditTemplate(s) else onEditScan(s) },
                                        contentPadding = PaddingValues(horizontal = 6.dp)) { Text(stringResource(R.string.edit_action)) }
                                    TextButton(onClick = { renaming = s }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text(stringResource(R.string.rename)) }
                                    TextButton(onClick = { deleting = s }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text(stringResource(R.string.remove)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    renaming?.let { s ->
        var text by remember(s) { mutableStateOf(s.name) }
        var err by remember(s) { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.rename)) },
            text = { OutlinedTextField(text, { text = it; err = false }, singleLine = true, isError = err,
                supportingText = if (err) ({ Text(stringResource(R.string.rename_failed)) }) else null) },
            confirmButton = { TextButton(onClick = {
                scope.launch { val ok = withContext(Dispatchers.IO) { store.rename(s, text) }; if (ok) { renaming = null; reload() } else err = true }
            }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(stringResource(R.string.cancel)) } })
    }
    deleting?.let { s ->
        AlertDialog(onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.delete_scan_title)) },
            text = { Text(stringResource(R.string.remove_confirm_body, s.name)) },
            confirmButton = { TextButton(onClick = { deleting = null; scope.launch { withContext(Dispatchers.IO) { store.delete(s) }; reload() } }) { Text(stringResource(R.string.remove)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun Thumb(s: SavedScan, modifier: Modifier) {
    val stamp = s.file.lastModified()
    var img by remember(s.thumb.path, stamp) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(s.thumb.path, stamp) {
        img = withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(s.thumb.path)?.asImageBitmap() }.getOrNull() }
    }
    Box(modifier.background(Color.White), contentAlignment = Alignment.Center) {
        img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } ?: Text("PDF", color = Color.Gray)
    }
}
