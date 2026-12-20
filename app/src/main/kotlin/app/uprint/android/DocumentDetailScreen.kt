package app.uprint.android

import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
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
                val pages = OcrEngine.recognizePages(ctx, scan.file, ocrLang) { p -> ocrProgress = p }
                val text = pages.filter { it.isNotBlank() }.joinToString("\n\n")
                withContext(Dispatchers.IO) { store.setOcrText(scan, text) }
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
                PdfPro.compress(ctx, scan.file, out)
                PdfTools.copyTo(ctx.contentResolver, out, u)
            } finally {
                out.delete()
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
    val searchableExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { u ->        if (u != null) scope.launch {
            val pages = ocrPages ?: runCatching {
                OcrEngine.recognizePages(ctx, scan.file, ocrLang) { p -> ocrProgress = p }
            }.getOrNull()
            if (pages == null) {
                message = ctx.getString(R.string.export_failed, "OCR"); messageError = true
                return@launch
            }
            withContext(Dispatchers.IO) {
                runCatching {
                    val out = File(ctx.cacheDir, "searchable-${System.currentTimeMillis()}.pdf")
                    SearchablePdf.write(ctx, scan.file, pages, out)
                    PdfTools.copyTo(ctx.contentResolver, out, u)
                    out.delete()
                }
            }.onSuccess { message = ctx.getString(R.string.export_done); messageError = false }
                .onFailure { message = ctx.getString(R.string.export_failed, it.message ?: it.javaClass.simpleName); messageError = true }
        }
    }
    val mergePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) runOperation(ctx.getString(R.string.processing), success = ctx.getString(R.string.page_added)) {
            val tmp = File(ctx.cacheDir, "exports").apply { mkdirs() }.resolve("merge-${System.currentTimeMillis()}.pdf")
            ctx.contentResolver.openInputStream(u)?.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                ?: error("Cannot read the PDF")
            PdfTools.append(scan.file, listOf(tmp)) { p -> progress = p }
            tmp.delete()
        }
    }
    val appendScan = rememberDocumentScanner(
        onScanned = { saved ->
            runOperation(ctx.getString(R.string.processing), success = ctx.getString(R.string.page_added)) {
                PdfTools.append(scan.file, listOf(saved.file)) { p -> progress = p }
                saved.file.delete(); saved.thumb.delete()
            }
        },
        onUnavailable = { message = ctx.getString(R.string.scanner_unavailable); messageError = true },
    )

    val meta = remember(scan.file.path, reload) { runCatching { store.metaOf(scan) }.getOrDefault(ScanMeta()) }
    val isTemplate = remember(scan.file.path, reload) { runCatching { store.templateOf(scan) != null }.getOrDefault(false) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(scan.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    pluralStringResource(R.plurals.scan_pages, pageCount, pageCount) + " • " + sizeLabel(scan.sizeBytes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (meta.folder != null || meta.tags.isNotEmpty()) Text(
                    listOfNotNull(meta.folder, meta.tags.joinToString(" ") { "#$it" }).joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        // Preview: pinch to zoom, drag to pan.
        Box(
            Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp)
                .clipToBounds().background(Color.White)
                .pointerInput(Unit) {
                    detectTransformGestures { _, panChange, z, _ ->
                        zoom = (zoom * z).coerceIn(1f, 6f)
                        pan = if (zoom <= 1f) Offset.Zero else pan + panChange
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val img = preview
            if (img != null) Image(
                img,
                stringResource(R.string.page_n, page + 1),
                Modifier.fillMaxSize().graphicsLayer(
                    scaleX = zoom, scaleY = zoom, translationX = pan.x, translationY = pan.y,
                ),
                contentScale = ContentScale.Fit,
            ) else CircularProgressIndicator()
        }

        Text(
            stringResource(R.string.page_of, page + 1, pageCount),
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelMedium,
        )

        if (pageCount > 0) LazyRow(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(pageCount) { i -> PageThumb(scan.file, i, i == page, reload) { page = i } }
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(enabled = page > 0 && busy == null, onClick = {
                val from = page
                runOperation(ctx.getString(R.string.processing), onDone = { page = from - 1 }) {
                    PdfTools.movePage(scan.file, from, from - 1) { progress = it }
                }
            }) { Icon(Icons.Filled.KeyboardArrowLeft, stringResource(R.string.move_page_left)) }
            IconButton(enabled = page < pageCount - 1 && busy == null, onClick = {
                val from = page
                runOperation(ctx.getString(R.string.processing), onDone = { page = from + 1 }) {
                    PdfTools.movePage(scan.file, from, from + 1) { progress = it }
                }
            }) { Icon(Icons.Filled.KeyboardArrowRight, stringResource(R.string.move_page_right)) }
            IconButton(enabled = pageCount > 1 && busy == null, onClick = { confirmDeletePage = true }) {
                Icon(Icons.Filled.Delete, stringResource(R.string.delete_page))
            }
            IconButton(enabled = busy == null, onClick = {
                val at = page
                runOperation(ctx.getString(R.string.processing)) { PdfPro.rotatePage(ctx, scan.file, at) }
            }) { Icon(Icons.Filled.Refresh, stringResource(R.string.rotate_page)) }
            IconButton(enabled = busy == null, onClick = { if (isTemplate) onEditTemplate(scan) else onEditScan(scan) }) {
                Icon(Icons.Filled.Edit, stringResource(if (isTemplate) R.string.edit_template else R.string.crop_enhance))
            }
        }

        if (busy != null) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SmoothLinearProgress(progress, Modifier.fillMaxWidth())
                Text("$busy ${(progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
            }
        }
        message?.let {
            Text(
                it,
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                color = if (messageError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = { onPrint(store.uri(scan)) }) { Text(stringResource(R.string.print_action)) }
                OutlinedButton(onClick = { runCatching { ctx.startActivity(store.shareIntent(scan)) } }) { Text(stringResource(R.string.share)) }
                Box {
                    OutlinedButton(onClick = { exportMenu = true }) { Text(stringResource(R.string.export)) }
                    DropdownMenu(exportMenu, onDismissRequest = { exportMenu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.export_pdf)) }, onClick = { exportMenu = false; pdfExport.launch(scan.name + ".pdf") })
                        DropdownMenuItem(text = { Text(stringResource(R.string.export_jpg)) }, onClick = { exportMenu = false; jpgExport.launch(scan.name + "-p" + (page + 1) + ".jpg") })
                        DropdownMenuItem(text = { Text(stringResource(R.string.export_zip)) }, onClick = { exportMenu = false; zipExport.launch(scan.name + ".zip") })
                        DropdownMenuItem(text = { Text(stringResource(R.string.protect_pdf)) }, onClick = { exportMenu = false; protectDialog = true })
                        DropdownMenuItem(text = { Text(stringResource(R.string.compress_pdf)) }, onClick = { exportMenu = false; compressExport.launch(scan.name + "-compressed.pdf") })
                        DropdownMenuItem(text = { Text(stringResource(R.string.export_pdfa)) }, onClick = { exportMenu = false; pdfaExport.launch(scan.name + "-archive.pdf") })
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(enabled = busy == null, onClick = { appendScan() }) { Text(stringResource(R.string.append_scan)) }
                OutlinedButton(enabled = busy == null, onClick = { mergePicker.launch(arrayOf("application/pdf")) }) { Text(stringResource(R.string.merge_pdf)) }
                OutlinedButton(enabled = busy == null, onClick = { openOcr() }) { Text(stringResource(R.string.ocr_title)) }
                OutlinedButton(enabled = busy == null, onClick = { onAnnotate(scan, page) }) { Text(stringResource(R.string.annotate_title)) }
                OutlinedButton(enabled = busy == null, onClick = {
                    infoText = runCatching { store.ocrTextOf(scan) }.getOrNull()
                    infoOpen = true
                }) { Text(stringResource(R.string.insights_title)) }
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
                OutlinedButton(onClick = { searchableExport.launch(scan.name + "-searchable.pdf") }) {
                    Text(stringResource(R.string.ocr_searchable_pdf))
                }
                if (ocrCopied) Text(
                    stringResource(R.string.ocr_copied),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall,
                )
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
                    PdfTools.deletePage(scan.file, from) { progress = it }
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
