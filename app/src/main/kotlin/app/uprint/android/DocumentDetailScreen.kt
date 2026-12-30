package app.uprint.android

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ExportKind { PDF, JPG, ZIP }

/**
 * One saved document: pinch-zoom preview, page filmstrip and the page tools
 * (reorder, delete, append a scan, merge another PDF, export PDF/JPG/ZIP).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentDetailScreen(
    scan: SavedScan,
    onPrint: (Uri) -> Unit,
    onEditTemplate: (SavedScan) -> Unit,
    onEditScan: (SavedScan) -> Unit,
    onAnnotate: (SavedScan, Int) -> Unit,
) {
    val ctx = LocalContext.current
    val store = remember { ScanStore(ctx) }
    val scope = rememberCoroutineScope()
    var pageCount by remember { mutableIntStateOf(0) }
    var page by remember { mutableIntStateOf(0) }
    var reload by remember { mutableIntStateOf(0) }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageError by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var confirmDeletePage by remember { mutableStateOf(false) }
    var exportMenu by remember { mutableStateOf(false) }
    var protectDialog by remember { mutableStateOf(false) }
    var protectPassword by remember { mutableStateOf("") }
    var watermarkDialog by remember { mutableStateOf(false) }
    var watermarkText by remember { mutableStateOf("CONFIDENTIAL") }
    var watermarkAlpha by remember { mutableFloatStateOf(55f) }
    var pageNumDialog by remember { mutableStateOf(false) }
    var pageNumPos by remember { mutableStateOf(PageNumberPosition.BOTTOM_CENTER) }
    var pageNumTotal by remember { mutableStateOf(true) }
    var splitDialog by remember { mutableStateOf(false) }
    var splitRatio by remember { mutableFloatStateOf(0.5f) }
    var splitRtl by remember { mutableStateOf(false) }
    var regionOcrOpen by remember { mutableStateOf(false) }
    var regionRect by remember { mutableStateOf(android.graphics.RectF(0.15f, 0.2f, 0.85f, 0.65f)) }
    var regionText by remember { mutableStateOf<String?>(null) }
    var regionRunning by remember { mutableStateOf(false) }
    var ocrSheet by remember { mutableStateOf(false) }
    var ocrText by remember { mutableStateOf<String?>(null) }
    var ocrRunning by remember { mutableStateOf(false) }
    var ocrProgress by remember { mutableFloatStateOf(0f) }
    var ocrError by remember { mutableStateOf<String?>(null) }
    var ocrCopied by remember { mutableStateOf(false) }
    var infoOpen by remember { mutableStateOf(false) }
    var infoText by remember { mutableStateOf<String?>(null) }
    var ocrLang by remember { mutableStateOf(OcrLanguage.LATIN) }
    var ocrPages by remember { mutableStateOf<List<String>?>(null) }
    var ocrBoxPages by remember { mutableStateOf<List<OcrPageResult>?>(null) }
    var translateTarget by remember { mutableStateOf(TranslateLang.URDU) }
    var translateBusy by remember { mutableStateOf(false) }
    var translatedText by remember { mutableStateOf<String?>(null) }
    var translateError by remember { mutableStateOf<String?>(null) }
    var compressDialog by remember { mutableStateOf(false) }
    var compressPreset by remember { mutableStateOf(CompressPreset.BALANCED) }
    var normalizeDialog by remember { mutableStateOf(false) }
    var normalizeSize by remember { mutableStateOf(NormalizePageSize.A4) }
    var splitSizeDialog by remember { mutableStateOf(false) }
    var splitSizeLimit by remember { mutableStateOf(SplitSizeLimit.MB_1) }
    var expiryDialog by remember { mutableStateOf(false) }
    var expiryDraft by remember { mutableStateOf("") }
    var expiryReload by remember { mutableIntStateOf(0) }
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    LaunchedEffect(scan.file.path, reload) {
        pageCount = withContext(Dispatchers.IO) { runCatching { PdfTools.pageCount(scan.file) }.getOrDefault(0) }
        if (page !in 0 until pageCount) page = 0
    }
    LaunchedEffect(page, pageCount, reload) {
        if (pageCount == 0) return@LaunchedEffect
        zoom = 1f; pan = Offset.Zero
        preview = withContext(Dispatchers.IO) {
            runCatching { PdfTools.renderPage(scan.file, page, 140).asImageBitmap() }.getOrNull()
        }
    }

    fun runOperation(label: String, success: String? = null, onDone: () -> Unit = {}, block: suspend () -> Unit) {
        busy = label; progress = 0f; message = null; messageError = false
        scope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
                reload++
                onDone()
                if (success != null) { message = success; messageError = false }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                message = t.message ?: t.javaClass.simpleName
                messageError = true
            } finally {
                busy = null
            }
        }
    }

    fun runOcr() {
        if (ocrRunning) return
        ocrRunning = true; ocrError = null; ocrProgress = 0f; ocrCopied = false
        scope.launch {
            try {
                val results = OcrEngine.recognizePagesWithBoxes(ctx, scan.file, ocrLang) { p -> ocrProgress = p }
                val pages = results.map { it.text }
                val text = pages.filter { it.isNotBlank() }.joinToString("\n\n")
                withContext(Dispatchers.IO) { store.setOcrText(scan, text) }
                ocrBoxPages = results
                ocrPages = pages
                ocrText = text.ifBlank { null }
                reload++
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                ocrError = t.message ?: t.javaClass.simpleName
            } finally {
                ocrRunning = false
            }
        }
    }

    fun openOcr() {
        ocrSheet = true; ocrCopied = false
        val cached = store.ocrTextOf(scan)
        ocrText = cached
        ocrPages = null // page boundaries of a cached run are not stored
        ocrBoxPages = null
        translatedText = null
        translateError = null
        translateTarget = if (ocrLang == OcrLanguage.LATIN) TranslateLang.URDU else TranslateLang.ENGLISH
        if (cached == null) runOcr()
    }

    fun doExport(kind: ExportKind, target: Uri) {
        runOperation(ctx.getString(R.string.processing), success = ctx.getString(R.string.export_done)) {
            when (kind) {
                ExportKind.PDF -> PdfTools.copyTo(ctx.contentResolver, scan.file, target)
                ExportKind.JPG -> PdfTools.renderPage(scan.file, page, 200).let { b ->
                    PdfTools.writeBitmap(ctx.contentResolver, b, target); b.recycle()
                }
                ExportKind.ZIP -> {
                    val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
                        .resolve("zip-${System.currentTimeMillis()}").apply { mkdirs() }
                    val jpgs = PdfTools.exportJpgs(scan.file, dir) { p -> progress = p }
                    val zip = File(dir, scan.name + ".zip")
                    PdfTools.zip(zip, listOf(scan.file.name to scan.file) + jpgs.map { it.name to it })
                    PdfTools.copyTo(ctx.contentResolver, zip, target)
                    dir.deleteRecursively()
                }
            }
        }
    }

    val pdfExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { u -> if (u != null) doExport(ExportKind.PDF, u) }
    val jpgExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { u -> if (u != null) doExport(ExportKind.JPG, u) }
    val zipExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { u -> if (u != null) doExport(ExportKind.ZIP, u) }
    val txtExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { u ->
        val text = ocrText
        if (u != null && text != null) scope.launch {
            withContext(Dispatchers.IO) {
                ctx.contentResolver.openOutputStream(u)?.use { it.write(text.toByteArray()) }
            }
            message = ctx.getString(R.string.export_done); messageError = false
        }
    }
    val csvExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { u ->
        val text = ocrText
        if (u != null && text != null) scope.launch {
            withContext(Dispatchers.IO) {
                ctx.contentResolver.openOutputStream(u)?.use { CsvExporter.writeCsv(text, it) }
            }
            message = ctx.getString(R.string.export_done); messageError = false
        }
    }
    val protectExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { u ->
        if (u != null) {
            val pw = protectPassword
            protectPassword = ""
            runOperation(ctx.getString(R.string.processing), success = ctx.getString(R.string.export_done)) {
                val out = File(ctx.cacheDir, "protected-${System.currentTimeMillis()}.pdf")
                try {
                    PdfPro.protect(ctx, scan.file, pw, out)
                    PdfTools.copyTo(ctx.contentResolver, out, u)
                } finally {
                    out.delete()
                }
            }
        }
    }
    val compressExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { u ->
        if (u != null) runOperation(ctx.getString(R.string.processing), success = ctx.getString(R.string.export_done)) {
            val out = File(ctx.cacheDir, "compressed-${System.currentTimeMillis()}.pdf")
            try {
                PdfPro.compressPreset(ctx, scan.file, out, compressPreset) { p -> progress = p }
                PdfTools.copyTo(ctx.contentResolver, out, u)
            } finally {
                out.delete()
            }
        }
    }
    val normalizeExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { u ->
        if (u != null) runOperation(ctx.getString(R.string.processing), success = ctx.getString(R.string.export_done)) {
            val out = File(ctx.cacheDir, "resized-${System.currentTimeMillis()}.pdf")
            try {
                PdfPro.normalizePageSize(ctx, scan.file, out, normalizeSize) { p -> progress = p }
                PdfTools.copyTo(ctx.contentResolver, out, u)
            } finally {
                out.delete()
            }
        }
    }
    val splitSizeExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { u ->
        if (u != null) runOperation(ctx.getString(R.string.processing), success = ctx.getString(R.string.export_done)) {
            val outDir = File(ctx.cacheDir, "dsplit-${System.currentTimeMillis()}").apply { mkdirs() }
            val zip = File(ctx.cacheDir, "dsplit-${System.currentTimeMillis()}.zip")
            try {
                val parts = PdfPro.splitByMaxSize(ctx, scan.file, splitSizeLimit.bytes, outDir) { p -> progress = p }
                PdfTools.zip(zip, parts.map { it.name to it })
                PdfTools.copyTo(ctx.contentResolver, zip, u)
            } finally {
                outDir.deleteRecursively(); zip.delete()
            }
        }
    }
    val pdfaExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { u ->
        if (u != null) runOperation(ctx.getString(R.string.processing), success = ctx.getString(R.string.export_done)) {
            val out = File(ctx.cacheDir, "pdfa-${System.currentTimeMillis()}.pdf")
            try {
                PdfPro.exportPdfA(ctx, scan.file, out)
                PdfTools.copyTo(ctx.contentResolver, out, u)
            } finally {
                out.delete()
            }
        }
    }
    val longImageExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { u ->
        if (u != null) runOperation(ctx.getString(R.string.processing), success = ctx.getString(R.string.export_done)) {
            ctx.contentResolver.openOutputStream(u)?.use { out ->
                PdfExtras.exportLongImage(scan.file, out) { p -> progress = p }
            } ?: error("Cannot write output")
        }
    }
    val docxExport = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    ) { u ->
        if (u != null) runOperation(ctx.getString(R.string.processing), success = ctx.getString(R.string.export_done)) {
            val cachedText = store.ocrTextOf(scan)
            val embeddedText = runCatching { PdfPro.extractText(ctx, scan.file) }.getOrNull()
            val textPages = when {
                !cachedText.isNullOrBlank() -> listOf(cachedText)
                !embeddedText.isNullOrBlank() -> listOf(embeddedText)
                else -> emptyList()
            }
            ctx.contentResolver.openOutputStream(u)?.use { out ->
                DocxExporter.writeFromPdf(scan.file, scan.name, textPages, out)
            } ?: error("Cannot write output")
        }
    }
    val watermarkExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { u ->
        val txt = watermarkText.trim()
        if (u != null && txt.isNotEmpty()) runOperation(ctx.getString(R.string.processing), success = ctx.getString(R.string.export_done)) {
            val out = File(ctx.cacheDir, "wm-${System.currentTimeMillis()}.pdf")
            try {
                PdfExtras.addWatermark(scan.file, out, txt, alpha = watermarkAlpha.toInt(), onProgress = { p -> progress = p }, ctx = ctx)
                PdfTools.copyTo(ctx.contentResolver, out, u)
            } finally {
                out.delete()
            }
        }
    }
    val pageNumExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { u ->
        if (u != null) runOperation(ctx.getString(R.string.processing), success = ctx.getString(R.string.export_done)) {
            val out = File(ctx.cacheDir, "pnum-${System.currentTimeMillis()}.pdf")
            try {
                PdfExtras.addPageNumbers(scan.file, out, pageNumPos, pageNumTotal, onProgress = { p -> progress = p }, ctx = ctx)
                PdfTools.copyTo(ctx.contentResolver, out, u)
            } finally {
                out.delete()
            }
        }
    }
    val searchableExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { u ->
        if (u != null) scope.launch {
            val boxed = ocrBoxPages ?: runCatching {
                OcrEngine.recognizePagesWithBoxes(ctx, scan.file, ocrLang) { p -> ocrProgress = p }
            }.getOrNull()
            if (boxed == null) {
                message = ctx.getString(R.string.export_failed, "OCR"); messageError = true
                return@launch
            }
            withContext(Dispatchers.IO) {
                runCatching {
                    val out = File(ctx.cacheDir, "searchable-${System.currentTimeMillis()}.pdf")
                    try {
                        SearchablePdf.writeWithBoxes(ctx, scan.file, boxed, out)
                        PdfTools.copyTo(ctx.contentResolver, out, u)
                    } finally {
                        out.delete()
                    }
                }
            }.onSuccess { message = ctx.getString(R.string.export_done); messageError = false }
                .onFailure { message = ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName); messageError = true }
        }
    }
    val mergePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) runOperation(ctx.getString(R.string.processing), success = ctx.getString(R.string.page_added)) {
            val exportDir = File(ctx.cacheDir, "exports").apply { mkdirs() }
            val tempPdfs = mutableListOf<File>()
            try {
                val imgUris = uris.filter { ctx.contentResolver.getType(it)?.startsWith("image/") == true }
                val pdfUris = uris.filterNot { it in imgUris }
                pdfUris.forEachIndexed { idx, u ->
                    val tmp = File(exportDir, "merge-$idx-${System.currentTimeMillis()}.pdf")
                    ctx.contentResolver.openInputStream(u)?.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                        ?: error("Cannot read the PDF")
                    tempPdfs += tmp
                }
                if (imgUris.isNotEmpty()) {
                    val imgPdf = File(exportDir, "merge-imgs-${System.currentTimeMillis()}.pdf")
                    ImagePdf.write(ctx, imgUris, imgPdf, autoEnhance = true)
                    tempPdfs += imgPdf
                }
                if (tempPdfs.isNotEmpty()) {
                    store.ensureOriginalBackup(scan)
                    Projects.appendPdfs(store.dir, scan.file.name, scan.file, tempPdfs) { p -> progress = p }
                    store.refresh(scan)
                }
            } finally {
                tempPdfs.forEach { it.delete() }
            }
        }
    }
    val appendScan = rememberDocumentScanner(
        onScanned = { saved ->
            runOperation(ctx.getString(R.string.processing), success = ctx.getString(R.string.page_added)) {
                store.ensureOriginalBackup(scan)
                Projects.appendPdfs(store.dir, scan.file.name, scan.file, listOf(saved.file)) { p -> progress = p }
                store.refresh(scan)
                saved.file.delete(); saved.thumb.delete()
            }
        },
        onUnavailable = { message = ctx.getString(R.string.scanner_unavailable); messageError = true },
    )

    val meta = remember(scan.file.path, reload) { runCatching { store.metaOf(scan) }.getOrDefault(ScanMeta()) }
    val isTemplate = remember(scan.file.path, reload) { runCatching { store.templateOf(scan) != null }.getOrDefault(false) }
    val hasOriginal = remember(scan.file.path, reload) { runCatching { store.hasOriginal(scan) }.getOrDefault(false) }
    var showOriginal by remember(scan.file.path, reload) { mutableStateOf(false) }
    var origPreview by remember(scan.file.path, page, reload) { mutableStateOf<ImageBitmap?>(null) }
    var addSheet by remember { mutableStateOf(false) }
    val tap = rememberHapticTap()
    LaunchedEffect(showOriginal, page, scan.file.path, hasOriginal) {
        if (!showOriginal || !hasOriginal) { origPreview = null; return@LaunchedEffect }
        val origFile = File(File(scan.file.parentFile, ".orig"), scan.file.name)
        origPreview = withContext(Dispatchers.IO) {
            runCatching {
                val maxIdx = (PdfTools.pageCount(origFile) - 1).coerceAtLeast(0)
                PdfTools.renderPage(origFile, page.coerceIn(0, maxIdx), 140).asImageBitmap()
            }.getOrNull()
        }
    }
    val animatedZoom by androidx.compose.animation.core.animateFloatAsState(
        targetValue = zoom,
        animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow),
        label = "docZoom",
    )

    Column(Modifier.fillMaxSize()) {
        // Compact Apple-style header strip: metadata + 1-tap Share & Print pills.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    pluralStringResource(R.plurals.scan_pages, pageCount, pageCount) + " · " + sizeLabel(scan.sizeBytes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (meta.folder != null || meta.tags.isNotEmpty()) Text(
                    listOfNotNull(meta.folder, meta.tags.joinToString(" ") { "#$it" }).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val expiry = remember(scan.file.name, expiryReload) { ExpiryStore(ctx).forFile(scan.file.name) }
                if (expiry != null) {
                    val days = ExpiryParser.daysUntil(expiry.expiryEpochDay)
                    val label = when {
                        days < 0 -> stringResource(R.string.expiry_expired_days, (-days).toInt())
                        days == 0L -> stringResource(R.string.expiry_due_today)
                        else -> stringResource(R.string.expiry_in_days, days.toInt())
                    }
                    Text(
                        "${ExpiryParser.formatIsoDate(expiry.expiryEpochDay)} · $label",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (days <= 7) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.clickable {
                            expiryDraft = ExpiryParser.formatIsoDate(expiry.expiryEpochDay)
                            expiryDialog = true
                        },
                    )
                }
            }
            androidx.compose.material3.Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surface,
                border = hairlineBorder(),
                modifier = Modifier.size(40.dp).appleClickable {
                    runCatching { ctx.startActivity(store.shareIntent(scan)) }
                },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        androidx.compose.ui.res.painterResource(R.drawable.ic_share),
                        contentDescription = stringResource(R.string.share),
                        modifier = Modifier.size(19.dp),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            Button(
                onClick = { tap(); onPrint(store.uri(scan)) },
                shape = RoundedCornerShape(50),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 18.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 40.dp),
            ) {
                Text(stringResource(R.string.print_action))
            }
        }

        // Elevated floating paper stage with double-tap & pinch zoom.
        PaperStage(Modifier.fillMaxWidth().weight(1f)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp, vertical = 14.dp)
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = {
                                if (zoom > 1.2f) { zoom = 1f; pan = Offset.Zero }
                                else zoom = 2.5f
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, panChange, z, _ ->
                            zoom = (zoom * z).coerceIn(1f, 6f)
                            pan = if (zoom <= 1f) Offset.Zero else pan + panChange
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.material3.Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color.White,
                    shadowElevation = 6.dp,
                    modifier = Modifier.fillMaxSize().clipToBounds(),
                ) {
                    Box(Modifier.fillMaxSize()) {
                        val img = if (showOriginal && origPreview != null) origPreview else preview
                        androidx.compose.animation.Crossfade(
                            targetState = img,
                            animationSpec = androidx.compose.animation.core.tween(200),
                            label = "docPage",
                        ) { target ->
                            if (target != null) Image(
                                target,
                                stringResource(R.string.page_n, page + 1),
                                Modifier.fillMaxSize().graphicsLayer(
                                    scaleX = animatedZoom, scaleY = animatedZoom,
                                    translationX = pan.x, translationY = pan.y,
                                ),
                                contentScale = ContentScale.Fit,
                            ) else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                        if (busy != null || ocrRunning) {
                            ScanBeamOverlay(Modifier.fillMaxSize())
                        }
                    }
                }

                // CamScanner-style Compare pill (toggles Original vs Cleaned when .orig/ backup exists).
                if (hasOriginal) androidx.compose.material3.Surface(
                    shape = RoundedCornerShape(50),
                    color = if (showOriginal) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.80f),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 8.dp, end = 8.dp)
                        .appleClickable { showOriginal = !showOriginal },
                ) {
                    Row(
                        Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            androidx.compose.ui.res.painterResource(R.drawable.ic_compare),
                            contentDescription = null,
                            tint = if (showOriginal) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            stringResource(if (showOriginal) R.string.compare_original else R.string.compare_button),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (showOriginal) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.inverseOnSurface,
                        )
                    }
                }

                // Floating translucent page pill at bottom center of stage.
                if (pageCount > 0) androidx.compose.material3.Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.80f),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                    ) {
                        IconButton(
                            enabled = page > 0 && busy == null,
                            onClick = { tap(); page-- },
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                stringResource(R.string.prev),
                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Text(
                            stringResource(R.string.page_of, page + 1, pageCount),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier.padding(horizontal = 6.dp),
                        )
                        IconButton(
                            enabled = page < pageCount - 1 && busy == null,
                            onClick = { tap(); page++ },
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                stringResource(R.string.next),
                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }

        // Filmstrip + compact page-order tools (only shown cleanly above dock).
        if (pageCount > 1) {
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp, start = 12.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LazyRow(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(pageCount) { i -> PageThumb(scan.file, i, i == page, reload) { tap(); page = i } }
                }
                IconButton(enabled = page > 0 && busy == null, onClick = {
                    val from = page
                    runOperation(ctx.getString(R.string.processing), onDone = { page = from - 1 }) {
                        store.ensureOriginalBackup(scan)
                    Projects.movePage(store.dir, scan.file.name, scan.file, from, from - 1) { progress = it }
                    store.refresh(scan)
                    }
                }, modifier = Modifier.size(32.dp)) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.move_page_left), Modifier.size(18.dp)) }
                IconButton(enabled = page < pageCount - 1 && busy == null, onClick = {
                    val from = page
                    runOperation(ctx.getString(R.string.processing), onDone = { page = from + 1 }) {
                        store.ensureOriginalBackup(scan)
                    Projects.movePage(store.dir, scan.file.name, scan.file, from, from + 1) { progress = it }
                    store.refresh(scan)
                    }
                }, modifier = Modifier.size(32.dp)) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.move_page_right), Modifier.size(18.dp)) }
                IconButton(enabled = busy == null, onClick = {
                    val at = page
                    runOperation(ctx.getString(R.string.processing)) {
                        store.ensureOriginalBackup(scan)
                        Projects.rotatePage(store.dir, scan.file.name, scan.file, at) { progress = it }
                        store.refresh(scan)
                    }
                }, modifier = Modifier.size(32.dp)) { Icon(Icons.Filled.Refresh, stringResource(R.string.rotate_page), Modifier.size(18.dp)) }
                IconButton(enabled = pageCount > 1 && busy == null, onClick = { confirmDeletePage = true }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Delete, stringResource(R.string.delete_page), Modifier.size(18.dp))
                }
            }
        }

        if (busy != null) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SmoothLinearProgress(progress, Modifier.fillMaxWidth())
                Text("$busy ${(progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
            }
        }
        AnimatedFloatingBanner(
            text = message,
            isError = messageError,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).align(Alignment.CenterHorizontally),
        )

        // Single clean 5-item Apple bottom dock (zero horizontal button clipping).
        androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Column {
                androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DockActionItem(
                        icon = { Icon(Icons.Filled.Edit, null, Modifier.size(21.dp)) },
                        label = stringResource(R.string.dock_edit),
                        enabled = busy == null,
                        modifier = Modifier.weight(1f),
                    ) { if (isTemplate) onEditTemplate(scan) else onEditScan(scan) }
                    DockActionItem(
                        icon = { Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_annotate), null, Modifier.size(21.dp)) },
                        label = stringResource(R.string.dock_annotate),
                        enabled = busy == null,
                        modifier = Modifier.weight(1f),
                    ) { onAnnotate(scan, page) }
                    DockActionItem(
                        icon = { Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_ocr), null, Modifier.size(21.dp)) },
                        label = stringResource(R.string.dock_ocr),
                        enabled = busy == null,
                        modifier = Modifier.weight(1f),
                    ) { openOcr() }
                    DockActionItem(
                        icon = { Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_add_page), null, Modifier.size(21.dp)) },
                        label = stringResource(R.string.dock_add),
                        enabled = busy == null,
                        modifier = Modifier.weight(1f),
                    ) { addSheet = true }
                    DockActionItem(
                        icon = { Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_more), null, Modifier.size(21.dp)) },
                        label = stringResource(R.string.dock_more),
                        enabled = busy == null,
                        modifier = Modifier.weight(1f),
                    ) { exportMenu = true }
                }
            }
        }
    }

    if (addSheet) ModalBottomSheet(
        onDismissRequest = { addSheet = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.add_pages_sheet_title), style = MaterialTheme.typography.titleLarge)
            InsetGroup {
                InsetRow(
                    title = stringResource(R.string.append_scan),
                    icon = { Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_scan), null, Modifier.size(19.dp)) },
                    iconBg = Color(0xFF2563EB),
                ) { addSheet = false; appendScan() }
                InsetRow(
                    title = stringResource(R.string.merge_pdf),
                    icon = { Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_import), null, Modifier.size(19.dp)) },
                    iconBg = Color(0xFF7C3AED),
                    showDivider = false,
                ) { addSheet = false; mergePicker.launch(arrayOf("application/pdf", "image/*")) }
            }
        }
    }

    if (exportMenu) ModalBottomSheet(
        onDismissRequest = { exportMenu = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.dock_more), style = MaterialTheme.typography.titleLarge)
            InsetGroup(title = stringResource(R.string.ocr_title)) {
                InsetRow(
                    title = stringResource(R.string.region_ocr_title),
                    icon = { Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_ocr), null, Modifier.size(19.dp)) },
                    iconBg = Color(0xFF0EA5E9),
                ) { exportMenu = false; regionText = null; regionOcrOpen = true }
                InsetRow(
                    title = stringResource(R.string.insights_title),
                    icon = { Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_help), null, Modifier.size(19.dp)) },
                    iconBg = Color(0xFF64748B),
                    showDivider = pageCount == 1,
                ) {
                    exportMenu = false
                    infoText = runCatching { store.ocrTextOf(scan) }.getOrNull()
                    infoOpen = true
                }
                if (pageCount == 1) {
                    InsetRow(
                        title = stringResource(R.string.rotate_page),
                        icon = { Icon(Icons.Filled.Refresh, null, Modifier.size(19.dp)) },
                        iconBg = Color(0xFF2563EB),
                        showDivider = false,
                    ) {
                        exportMenu = false
                        val at = page
                        runOperation(ctx.getString(R.string.processing)) {
                        store.ensureOriginalBackup(scan)
                        Projects.rotatePage(store.dir, scan.file.name, scan.file, at) { progress = it }
                        store.refresh(scan)
                    }
                    }
                }
            }
            Text(
                stringResource(R.string.export_section_files),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 6.dp),
            )
            ExportSheetRow(stringResource(R.string.export_pdf)) { exportMenu = false; pdfExport.launch(scan.name + ".pdf") }
            ExportSheetRow(stringResource(R.string.export_docx)) { exportMenu = false; docxExport.launch(scan.name + ".docx") }
            ExportSheetRow(stringResource(R.string.export_long_image)) { exportMenu = false; longImageExport.launch(scan.name + "-long.jpg") }
            ExportSheetRow(stringResource(R.string.export_jpg)) { exportMenu = false; jpgExport.launch(scan.name + "-p" + (page + 1) + ".jpg") }
            ExportSheetRow(stringResource(R.string.export_zip)) { exportMenu = false; zipExport.launch(scan.name + ".zip") }
            ExportSheetRow(stringResource(R.string.export_pdfa)) { exportMenu = false; pdfaExport.launch(scan.name + "-archive.pdf") }

            Text(
                stringResource(R.string.export_section_tools),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 8.dp),
            )
            ExportSheetRow(stringResource(R.string.watermark_pdf)) { exportMenu = false; watermarkDialog = true }
            ExportSheetRow(stringResource(R.string.page_numbers_pdf)) { exportMenu = false; pageNumDialog = true }
            ExportSheetRow(stringResource(R.string.book_split_title)) { exportMenu = false; splitDialog = true }
            ExportSheetRow(stringResource(R.string.protect_pdf)) { exportMenu = false; protectDialog = true }
            ExportSheetRow(stringResource(R.string.compress_pdf)) { exportMenu = false; compressDialog = true }
            ExportSheetRow(stringResource(R.string.split_size_title)) { exportMenu = false; splitSizeDialog = true }
            ExportSheetRow(stringResource(R.string.normalize_size_title)) { exportMenu = false; normalizeDialog = true }
            ExportSheetRow(stringResource(R.string.expiry_reminder_title)) {
                exportMenu = false
                val existing = ExpiryStore(ctx).forFile(scan.file.name)?.expiryEpochDay
                val detected = if (existing == null) {
                    runCatching { ExpiryParser.detectExpiryEpochDay(store.ocrTextOf(scan).orEmpty()) }.getOrNull()
                } else null
                expiryDraft = (existing ?: detected)?.let { ExpiryParser.formatIsoDate(it) } ?: ""
                expiryDialog = true
            }
            if (hasOriginal) {
                ExportSheetRow(stringResource(R.string.restore_original)) {
                    exportMenu = false
                    runOperation(ctx.getString(R.string.processing), success = ctx.getString(R.string.restored_original)) {
                        store.restoreOriginal(scan)
                    }
                }
            }
        }
    }

    if (ocrSheet) ModalBottomSheet(
        onDismissRequest = { ocrSheet = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.ocr_title), style = MaterialTheme.typography.titleLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OcrLanguage.entries.forEach { lang ->
                    FilterChip(ocrLang == lang, { ocrLang = lang }, { Text(stringResource(ocrLangLabel(lang))) })
                }
            }
            if (ocrLang != OcrLanguage.LATIN) Text(
                stringResource(R.string.ocr_tess_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (ocrRunning) {
                SmoothLinearProgress(ocrProgress, Modifier.fillMaxWidth())
                Text(
                    stringResource(R.string.ocr_running) + " " + (ocrProgress * 100).toInt() + "%",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            ocrError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            val text = ocrText
            if (text != null) {
                SelectionContainer {
                    Text(
                        text,
                        Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = {
                        ctx.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("OCR text", text))
                        ocrCopied = true
                    }) { Text(stringResource(R.string.ocr_copy)) }
                    OutlinedButton(onClick = { txtExport.launch(scan.name + ".txt") }) { Text(stringResource(R.string.ocr_export)) }
                    TextButton(enabled = !ocrRunning, onClick = { runOcr() }) { Text(stringResource(R.string.ocr_rerun)) }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { searchableExport.launch(scan.name + "-searchable.pdf") }) {
                        Text(stringResource(R.string.ocr_searchable_pdf))
                    }
                    OutlinedButton(onClick = { csvExport.launch(scan.name + ".csv") }) {
                        Text(stringResource(R.string.export_csv))
                    }
                }
                if (ocrCopied) Text(
                    stringResource(R.string.ocr_copied),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall,
                )
                androidx.compose.material3.HorizontalDivider()
                Text(stringResource(R.string.translate_title), style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TranslateLang.entries.forEach { lang ->
                        FilterChip(
                            selected = translateTarget == lang,
                            onClick = { translateTarget = lang },
                            label = { Text(lang.shortLabel) },
                            enabled = !translateBusy,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(enabled = !translateBusy, onClick = {
                        translateBusy = true
                        translateError = null
                        val src = OfflineTranslate.sourceLangFor(ocrLang)
                        val dst = translateTarget
                        scope.launch {
                            val r = withContext(Dispatchers.IO) {
                                runCatching { OfflineTranslate.translate(text, src, dst) }
                            }
                            translateBusy = false
                            r.onSuccess { translatedText = it }
                                .onFailure { translateError = it.message ?: it.javaClass.simpleName }
                        }
                    }) { Text(stringResource(if (translateBusy) R.string.translate_running else R.string.translate_action)) }
                    if (!translatedText.isNullOrBlank()) TextButton(onClick = {
                        ctx.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("Translated OCR", translatedText))
                        ocrCopied = true
                    }) { Text(stringResource(R.string.ocr_copy)) }
                }
                if (translateBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                translateError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                translatedText?.let { tr ->
                    SelectionContainer {
                        Text(
                            tr,
                            Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            } else if (!ocrRunning && ocrError == null) {
                Text(stringResource(R.string.ocr_empty), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { runOcr() }) { Text(stringResource(R.string.ocr_run)) }
            }
        }
    }

    if (infoOpen) AlertDialog(
        onDismissRequest = { infoOpen = false },
        title = { Text(stringResource(R.string.insights_title)) },
        text = {
            val t = infoText
            if (t == null) Text(stringResource(R.string.insights_empty))
            else {
                val insights = remember(t) { DocumentAssistant.analyze(t) }
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (insights.headline.isNotBlank()) Text(insights.headline, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(R.string.insights_counts, insights.wordCount, insights.lineCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (insights.fields.isNotEmpty()) {
                        Text(stringResource(R.string.insights_fields), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
                        insights.fields.forEach { f ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    stringResource(fieldLabel(f.kind)) + ":",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(f.value, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        val phone = insights.fields.firstOrNull { it.kind == FieldKind.PHONE }?.value
                        val email = insights.fields.firstOrNull { it.kind == FieldKind.EMAIL }?.value
                        val url = insights.fields.firstOrNull { it.kind == FieldKind.URL }?.value
                        if (phone != null || email != null) OutlinedButton(
                            onClick = {
                                val intent = Intent(ContactsContract.Intents.Insert.ACTION).apply {
                                    type = ContactsContract.RawContacts.CONTENT_TYPE
                                    if (insights.headline.isNotBlank()) putExtra(ContactsContract.Intents.Insert.NAME, insights.headline.take(60))
                                    if (phone != null) putExtra(ContactsContract.Intents.Insert.PHONE, phone)
                                    if (email != null) putExtra(ContactsContract.Intents.Insert.EMAIL, email)
                                    if (url != null) putExtra(ContactsContract.Intents.Insert.NOTES, url)
                                }
                                runCatching { ctx.startActivity(intent) }
                            },
                            modifier = Modifier.padding(top = 8.dp),
                        ) { Text(stringResource(R.string.save_to_contacts)) }
                    } else Text(stringResource(R.string.insights_none), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            val t = infoText
            if (t != null) TextButton(onClick = {
                val insights = DocumentAssistant.analyze(t)
                val all = buildString {
                    if (insights.headline.isNotBlank()) appendLine(insights.headline)
                    insights.fields.forEach { appendLine("${ctx.getString(fieldLabel(it.kind))}: ${it.value}") }
                }
                ctx.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("Document info", all))
                infoOpen = false
            }) { Text(stringResource(R.string.ocr_copy)) } else TextButton(onClick = { infoOpen = false }) { Text(stringResource(R.string.close)) }
        },
        dismissButton = { TextButton(onClick = { infoOpen = false }) { Text(stringResource(R.string.close)) } },
    )

    if (watermarkDialog) AlertDialog(
        onDismissRequest = { watermarkDialog = false },
        title = { Text(stringResource(R.string.watermark_pdf)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    watermarkText, { watermarkText = it },
                    label = { Text(stringResource(R.string.watermark_text_hint)) },
                    singleLine = true,
                )
                Text("${stringResource(R.string.watermark_opacity)}: ${(watermarkAlpha / 255f * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                Slider(watermarkAlpha, { watermarkAlpha = it }, valueRange = 20f..180f)
            }
        },
        confirmButton = {
            TextButton(enabled = watermarkText.isNotBlank(), onClick = {
                watermarkDialog = false
                watermarkExport.launch(scan.name + "-watermarked.pdf")
            }) { Text(stringResource(R.string.apply_action)) }
        },
        dismissButton = { TextButton(onClick = { watermarkDialog = false }) { Text(stringResource(R.string.cancel)) } },
    )

    if (pageNumDialog) AlertDialog(
        onDismissRequest = { pageNumDialog = false },
        title = { Text(stringResource(R.string.page_numbers_pdf)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(pageNumPos == PageNumberPosition.BOTTOM_LEFT, { pageNumPos = PageNumberPosition.BOTTOM_LEFT }, { Text(stringResource(R.string.page_numbers_left)) })
                    FilterChip(pageNumPos == PageNumberPosition.BOTTOM_CENTER, { pageNumPos = PageNumberPosition.BOTTOM_CENTER }, { Text(stringResource(R.string.page_numbers_center)) })
                    FilterChip(pageNumPos == PageNumberPosition.BOTTOM_RIGHT, { pageNumPos = PageNumberPosition.BOTTOM_RIGHT }, { Text(stringResource(R.string.page_numbers_right)) })
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.page_numbers_include_total), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Switch(pageNumTotal, { pageNumTotal = it })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                pageNumDialog = false
                pageNumExport.launch(scan.name + "-numbered.pdf")
            }) { Text(stringResource(R.string.apply_action)) }
        },
        dismissButton = { TextButton(onClick = { pageNumDialog = false }) { Text(stringResource(R.string.cancel)) } },
    )

    if (splitDialog) AlertDialog(
        onDismissRequest = { splitDialog = false },
        title = { Text(stringResource(R.string.book_split_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${stringResource(R.string.book_split_ratio)}: ${(splitRatio * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                Slider(splitRatio, { splitRatio = it }, valueRange = 0.25f..0.75f)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.book_split_rtl), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Switch(splitRtl, { splitRtl = it })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                splitDialog = false
                val ratio = splitRatio
                val rtl = splitRtl
                runOperation(ctx.getString(R.string.processing)) {
                    val out = File(ctx.cacheDir, "split-${System.currentTimeMillis()}.pdf")
                    try {
                        PdfExtras.splitSpreads(scan.file, out, ratio, rtl) { p -> progress = p }
                        val saved = store.importPdf(out, "${scan.name} (split)")
                        message = ctx.getString(R.string.book_split_done, saved.name)
                        messageError = false
                    } finally {
                        out.delete()
                    }
                }
            }) { Text(stringResource(R.string.apply_action)) }
        },
        dismissButton = { TextButton(onClick = { splitDialog = false }) { Text(stringResource(R.string.cancel)) } },
    )

    if (regionOcrOpen) AlertDialog(
        onDismissRequest = { regionOcrOpen = false },
        title = { Text(stringResource(R.string.region_ocr_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.region_ocr_hint), style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OcrLanguage.entries.forEach { lang ->
                        FilterChip(ocrLang == lang, { ocrLang = lang }, { Text(stringResource(ocrLangLabel(lang))) })
                    }
                }
                val img = preview
                if (img != null) {
                    var box by remember { mutableStateOf(IntSize.Zero) }
                    var activeCorner by remember { mutableIntStateOf(-1) }
                    Box(Modifier.fillMaxWidth().aspectRatio(img.width.toFloat() / img.height)) {
                        Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        Canvas(
                            Modifier.fillMaxSize()
                                .onSizeChanged { box = it }
                                .pointerInput(Unit) {
                                    detectDragGestures(
                                        onDragStart = { pos ->
                                            if (box.width > 0 && box.height > 0) {
                                                val nx = pos.x / box.width
                                                val ny = pos.y / box.height
                                                val corners = listOf(
                                                    Offset(regionRect.left, regionRect.top),
                                                    Offset(regionRect.right, regionRect.top),
                                                    Offset(regionRect.left, regionRect.bottom),
                                                    Offset(regionRect.right, regionRect.bottom),
                                                )
                                                val idx = corners.indices.minByOrNull { (corners[it] - Offset(nx, ny)).getDistance() } ?: 0
                                                activeCorner = if ((corners[idx] - Offset(nx, ny)).getDistance() < 0.25f) idx else -1
                                            }
                                        },
                                        onDrag = { change, drag ->
                                            change.consume()
                                            if (activeCorner < 0 || box.width == 0 || box.height == 0) return@detectDragGestures
                                            val dx = drag.x / box.width
                                            val dy = drag.y / box.height
                                            val r = android.graphics.RectF(regionRect)
                                            val minS = 0.08f
                                            when (activeCorner) {
                                                0 -> { r.left = (r.left + dx).coerceIn(0f, r.right - minS); r.top = (r.top + dy).coerceIn(0f, r.bottom - minS) }
                                                1 -> { r.right = (r.right + dx).coerceIn(r.left + minS, 1f); r.top = (r.top + dy).coerceIn(0f, r.bottom - minS) }
                                                2 -> { r.left = (r.left + dx).coerceIn(0f, r.right - minS); r.bottom = (r.bottom + dy).coerceIn(r.top + minS, 1f) }
                                                else -> { r.right = (r.right + dx).coerceIn(r.left + minS, 1f); r.bottom = (r.bottom + dy).coerceIn(r.top + minS, 1f) }
                                            }
                                            regionRect = r
                                        },
                                        onDragEnd = { activeCorner = -1 },
                                        onDragCancel = { activeCorner = -1 },
                                    )
                                },
                        ) {
                            val l = regionRect.left * size.width
                            val t = regionRect.top * size.height
                            val r = regionRect.right * size.width
                            val b = regionRect.bottom * size.height
                            drawRect(Color.Black.copy(alpha = 0.45f), Offset.Zero, Size(size.width, t))
                            drawRect(Color.Black.copy(alpha = 0.45f), Offset(0f, b), Size(size.width, size.height - b))
                            drawRect(Color.Black.copy(alpha = 0.45f), Offset(0f, t), Size(l, b - t))
                            drawRect(Color.Black.copy(alpha = 0.45f), Offset(r, t), Size(size.width - r, b - t))
                            drawRect(Color.Cyan, Offset(l, t), Size(r - l, b - t), style = Stroke(3f))
                            listOf(Offset(l, t), Offset(r, t), Offset(l, b), Offset(r, b)).forEach { o ->
                                drawCircle(Color.White, 10f, o)
                                drawCircle(Color.Black, 10f, o, style = Stroke(2f))
                            }
                        }
                    }
                }
                if (regionRunning) LinearProgressIndicator(Modifier.fillMaxWidth())
                val rt = regionText
                if (rt != null) {
                    if (rt.isBlank()) {
                        Text(stringResource(R.string.region_ocr_empty), style = MaterialTheme.typography.bodySmall)
                    } else {
                        SelectionContainer {
                            Text(rt, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!regionText.isNullOrBlank()) TextButton(onClick = {
                    ctx.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("Area OCR", regionText))
                    message = ctx.getString(R.string.ocr_copied); messageError = false
                    regionOcrOpen = false
                }) { Text(stringResource(R.string.ocr_copy)) }
                TextButton(enabled = !regionRunning, onClick = {
                    regionRunning = true
                    scope.launch {
                        regionText = runCatching {
                            OcrEngine.recognizeRegion(ctx, scan.file, page, regionRect, ocrLang)
                        }.getOrElse { it.message ?: it.javaClass.simpleName }
                        regionRunning = false
                    }
                }) { Text(stringResource(R.string.region_ocr_run)) }
            }
        },
        dismissButton = { TextButton(onClick = { regionOcrOpen = false }) { Text(stringResource(R.string.close)) } },
    )

    if (compressDialog) AlertDialog(
        onDismissRequest = { compressDialog = false },
        title = { Text(stringResource(R.string.compress_pdf)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.compress_preset_hint), style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(compressPreset == CompressPreset.BALANCED, { compressPreset = CompressPreset.BALANCED }, { Text(stringResource(R.string.compress_balanced)) })
                    FilterChip(compressPreset == CompressPreset.SMALL_1MB, { compressPreset = CompressPreset.SMALL_1MB }, { Text(stringResource(R.string.compress_1mb)) })
                    FilterChip(compressPreset == CompressPreset.ULTRA_300KB, { compressPreset = CompressPreset.ULTRA_300KB }, { Text(stringResource(R.string.compress_300kb)) })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                compressDialog = false
                compressExport.launch(scan.name + "-compressed.pdf")
            }) { Text(stringResource(R.string.apply_action)) }
        },
        dismissButton = { TextButton(onClick = { compressDialog = false }) { Text(stringResource(R.string.cancel)) } },
    )

    if (splitSizeDialog) AlertDialog(
        onDismissRequest = { splitSizeDialog = false },
        title = { Text(stringResource(R.string.split_size_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.split_size_body), style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SplitSizeLimit.entries.forEach { lim ->
                        FilterChip(splitSizeLimit == lim, { splitSizeLimit = lim }, { Text(lim.label) })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                splitSizeDialog = false
                splitSizeExport.launch(scan.name + "-${splitSizeLimit.name.lowercase()}.zip")
            }) { Text(stringResource(R.string.split_action)) }
        },
        dismissButton = { TextButton(onClick = { splitSizeDialog = false }) { Text(stringResource(R.string.cancel)) } },
    )

    if (expiryDialog) {
        val parsedDay = ExpiryParser.parseIsoDate(expiryDraft)
        val hasExisting = remember(scan.file.name, expiryReload) { ExpiryStore(ctx).forFile(scan.file.name) != null }
        AlertDialog(
            onDismissRequest = { expiryDialog = false },
            title = { Text(stringResource(R.string.expiry_reminder_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.expiry_dialog_hint), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        expiryDraft, { expiryDraft = it },
                        label = { Text(stringResource(R.string.expiry_date_label)) },
                        placeholder = { Text("2027-12-31") },
                        singleLine = true,
                        isError = expiryDraft.isNotBlank() && parsedDay == null,
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = parsedDay != null, onClick = {
                    val day = parsedDay ?: return@TextButton
                    if (Build.VERSION.SDK_INT >= 33 &&
                        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    ExpiryStore(ctx).upsert(ExpiryReminder(scan.file.name, scan.name, day))
                    ExpiryReminders.schedule(ctx)
                    expiryReload++
                    expiryDialog = false
                    message = ctx.getString(R.string.expiry_saved)
                    messageError = false
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (hasExisting) TextButton(onClick = {
                        ExpiryStore(ctx).remove(scan.file.name)
                        expiryReload++
                        expiryDialog = false
                    }) { Text(stringResource(R.string.remove), color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { expiryDialog = false }) { Text(stringResource(R.string.cancel)) }
                }
            },
        )
    }

    if (normalizeDialog) AlertDialog(
        onDismissRequest = { normalizeDialog = false },
        title = { Text(stringResource(R.string.normalize_size_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.normalize_size_body), style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(normalizeSize == NormalizePageSize.A4, { normalizeSize = NormalizePageSize.A4 }, { Text("A4") })
                    FilterChip(normalizeSize == NormalizePageSize.LETTER, { normalizeSize = NormalizePageSize.LETTER }, { Text("Letter") })
                    FilterChip(normalizeSize == NormalizePageSize.LEGAL, { normalizeSize = NormalizePageSize.LEGAL }, { Text("Legal") })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                normalizeDialog = false
                normalizeExport.launch(scan.name + "-${normalizeSize.name.lowercase()}.pdf")
            }) { Text(stringResource(R.string.apply_action)) }
        },
        dismissButton = { TextButton(onClick = { normalizeDialog = false }) { Text(stringResource(R.string.cancel)) } },
    )

    if (protectDialog) AlertDialog(
        onDismissRequest = { protectDialog = false },
        title = { Text(stringResource(R.string.protect_pdf)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.protect_pdf_body), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    protectPassword, { protectPassword = it },
                    label = { Text(stringResource(R.string.password_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = protectPassword.isNotBlank(), onClick = {
                protectDialog = false
                protectExport.launch(scan.name + "-protected.pdf")
            }) { Text(stringResource(R.string.export_pdf)) }
        },
        dismissButton = { TextButton(onClick = { protectDialog = false }) { Text(stringResource(R.string.cancel)) } },
    )

    if (confirmDeletePage) AlertDialog(
        onDismissRequest = { confirmDeletePage = false },
        title = { Text(stringResource(R.string.delete_page)) },
        text = { Text(stringResource(R.string.delete_page_confirm, page + 1)) },
        confirmButton = {
            TextButton(onClick = {
                confirmDeletePage = false
                val from = page
                runOperation(ctx.getString(R.string.processing), onDone = { page = (from - 1).coerceAtLeast(0) }) {
                    store.ensureOriginalBackup(scan)
                    Projects.deletePage(store.dir, scan.file.name, scan.file, from) { progress = it }
                    store.refresh(scan)
                }
            }) { Text(stringResource(R.string.remove), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { confirmDeletePage = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

private fun fieldLabel(k: FieldKind): Int = when (k) {
    FieldKind.DATE -> R.string.field_date
    FieldKind.AMOUNT -> R.string.field_amount
    FieldKind.EMAIL -> R.string.field_email
    FieldKind.PHONE -> R.string.field_phone
    FieldKind.URL -> R.string.field_url
    FieldKind.ID -> R.string.field_id
}

private fun ocrLangLabel(l: OcrLanguage): Int = when (l) {
    OcrLanguage.LATIN -> R.string.ocr_lang_latin
    OcrLanguage.URDU -> R.string.ocr_lang_urdu
    OcrLanguage.ARABIC -> R.string.ocr_lang_arabic
    OcrLanguage.HINDI -> R.string.ocr_lang_hindi
    OcrLanguage.BENGALI -> R.string.ocr_lang_bengali
}

@Composable
private fun ExportSheetRow(label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text("›", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PageThumb(file: File, index: Int, selected: Boolean, reload: Int, onClick: () -> Unit) {
    var bmp by remember(file.path, index, reload) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(file.path, index, reload) {
        bmp = withContext(Dispatchers.IO) { runCatching { PdfTools.renderPage(file, index, 24).asImageBitmap() }.getOrNull() }
    }
    val desc = stringResource(R.string.page_n, index + 1)
    Box(
        Modifier.size(48.dp, 64.dp)
            .border(
                if (selected) 2.dp else 1.dp,
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
            )
            .clickable(onClick = onClick)
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
        bmp?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Text(
            "${index + 1}",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.BottomEnd)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
                .padding(horizontal = 3.dp),
        )
    }
}
