package app.uprint.android

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class AnnotateTool { SELECT, PEN, HIGHLIGHT, TEXT, REDACT }

/**
 * Places signatures, pen/highlighter marks and text on one page, then flattens them into the PDF.
 * Dragging is the touch gesture; every item can also be selected from a chip and adjusted with
 * sliders, which keeps the feature usable with TalkBack and a keyboard.
 */
@Composable
fun AnnotateScreen(scan: SavedScan, pageIndex: Int, onSaved: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { SignatureStore(ctx) }
    val scans = remember { ScanStore(ctx) }
    val stampStore = remember { StampStore(ctx) }
    val scope = rememberCoroutineScope()
    val measurer = rememberTextMeasurer()
    var pageBmp by remember { mutableStateOf<ImageBitmap?>(null) }
    var pagePx by remember { mutableStateOf(IntSize.Zero) }
    var boxPx by remember { mutableStateOf(IntSize.Zero) }
    val annotations = remember { mutableStateListOf<PageAnnotation>() }
    val undo = remember { mutableStateListOf<List<PageAnnotation>>() }
    val redo = remember { mutableStateListOf<List<PageAnnotation>>() }
    var selectedId by remember { mutableStateOf<Long?>(null) }
    var dragId by remember { mutableStateOf<Long?>(null) }
    var resizing by remember { mutableStateOf(false) }
    var redactStart by remember { mutableStateOf<Offset?>(null) }
    var tool by remember { mutableStateOf(AnnotateTool.SELECT) }
    var nextId by remember { mutableLongStateOf(1L) }
    var signatures by remember { mutableStateOf(store.list()) }
    var padOpen by remember { mutableStateOf(false) }
    var savedStamps by remember { mutableStateOf(stampStore.list()) }
    var stampDialog by remember { mutableStateOf(false) }
    var stampTitle by remember { mutableStateOf("APPROVED") }
    var stampSubtitle by remember { mutableStateOf("") }
    var stampIncludeDate by remember { mutableStateOf(true) }
    var stampShape by remember { mutableStateOf(StampShape.CIRCULAR) }
    var stampInk by remember { mutableStateOf(StampInk.BLUE) }
    var textAt by remember { mutableStateOf<Offset?>(null) }
    var textDraft by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var message by remember { mutableStateOf<String?>(null) }
    var hadAnnotations by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    val primary = MaterialTheme.colorScheme.primary
    val todayStamp = remember { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) }
    val stamps = remember(todayStamp) { listOf("PAID", "APPROVED", "CONFIDENTIAL", "COPY", todayStamp) }

    LaunchedEffect(scan.file.path, pageIndex) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val bmp = PdfTools.renderPage(scan.file, pageIndex, 120)
                val proj = Projects.ensure(scans.dir, scan.file.name, scan.file)
                val saved = proj.pages.getOrNull(pageIndex)?.let { p ->
                    Projects.annotationsFrom(Projects.attachmentsDir(scans.dir, scan.file.name), p.annotationsJson)
                }.orEmpty()
                bmp to saved
            }.getOrNull()
        }
        if (loaded != null) {
            val (bmp, saved) = loaded
            pageBmp = bmp.asImageBitmap()
            pagePx = IntSize(bmp.width, bmp.height)
            if (annotations.isEmpty() && saved.isNotEmpty()) {
                annotations.addAll(saved)
                hadAnnotations = true
                nextId = (saved.maxOfOrNull { it.id } ?: 0L) + 1L
            }
        }
    }

    fun snapshot() { undo.add(annotations.toList()); redo.clear() }
    fun undoOnce() {
        val last = undo.removeLastOrNull() ?: return
        redo.add(annotations.toList()); annotations.clear(); annotations.addAll(last); selectedId = null
    }
    fun redoOnce() {
        val next = redo.removeLastOrNull() ?: return
        undo.add(annotations.toList()); annotations.clear(); annotations.addAll(next); selectedId = null
    }
    fun signatureHeight(width: Float, bmp: Bitmap): Float =
        if (pagePx.height == 0) width
        else width * (pagePx.width.toFloat() / pagePx.height) * (bmp.height.toFloat() / bmp.width)
    fun addSignature(bmp: Bitmap) {
        if (pagePx.height == 0) return
        snapshot()
        val width = 0.4f
        val id = nextId++
        annotations.add(PageAnnotation.Signature(id, bmp, NormalizedRect(0.3f, 0.45f, 0.3f + width, 0.45f + signatureHeight(width, bmp))))
        selectedId = id
        tool = AnnotateTool.SELECT
    }
    fun updateSelected(block: (PageAnnotation) -> PageAnnotation) {
        val idx = annotations.indexOfFirst { it.id == selectedId }
        if (idx >= 0) annotations[idx] = block(annotations[idx])
    }

    Column(Modifier.fillMaxSize()) {
        // Tool bar
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(
                AnnotateTool.SELECT to R.string.tool_select,
                AnnotateTool.PEN to R.string.tool_pen,
                AnnotateTool.HIGHLIGHT to R.string.tool_highlight,
                AnnotateTool.TEXT to R.string.tool_text,
                AnnotateTool.REDACT to R.string.tool_redact,
            ).forEach { (t, label) ->
                FilterChip(tool == t, { tool = t }, { Text(stringResource(label)) })
            }
        }
        // Quick stamps + zoom controls
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                enabled = zoom > 1.01f,
                onClick = { val nz = (zoom - 0.5f).coerceAtLeast(1f); pan = if (nz <= 1f) Offset.Zero else pan * (nz / zoom); zoom = nz },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
            ) { Text("−") }
            TextButton(onClick = { zoom = if (zoom > 1.01f) 1f else 2f; pan = Offset.Zero }) {
                Text("${"%.1f".format(zoom)}×")
            }
            OutlinedButton(
                enabled = zoom < 3.99f,
                onClick = { val nz = (zoom + 0.5f).coerceAtMost(4f); pan *= (nz / zoom); zoom = nz },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
            ) { Text("+") }
            stamps.forEach { label ->
                FilterChip(
                    selected = false,
                    onClick = {
                        snapshot()
                        val id = nextId++
                        annotations.add(PageAnnotation.Text(id, label, 0.25f, 0.45f, 0.042f))
                        selectedId = id
                        tool = AnnotateTool.SELECT
                    },
                    label = { Text(label) },
                )
            }
            FilterChip(
                selected = false,
                onClick = { savedStamps = stampStore.list(); stampDialog = true },
                label = { Text(stringResource(R.string.rubber_stamp_title)) },
            )
        }

        // Page canvas
        val canvasDesc = stringResource(R.string.annotation_canvas_desc, pageIndex + 1)
        Canvas(
            Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp).clipToBounds()
                .onSizeChanged { boxPx = it }
                .semantics { contentDescription = canvasDesc }
                .pointerInput(tool, pagePx, boxPx, zoom, pan) {
                    val r = zoomedFittedRect(boxPx, pagePx, zoom, pan)
                    if (r.width <= 0f || r.height <= 0f) return@pointerInput
                    when (tool) {
                        AnnotateTool.PEN, AnnotateTool.HIGHLIGHT -> detectDragGestures(
                            onDragStart = { pos ->
                                if (r.contains(pos)) {
                                    snapshot()
                                    val id = nextId++
                                    val pen = tool == AnnotateTool.PEN
                                    annotations.add(
                                        PageAnnotation.Ink(
                                            id, listOf(toNorm(pos, r)),
                                            if (pen) Color.Black.toArgb() else Color(0xFFFFD54F).toArgb(),
                                            if (pen) 0.004f else 0.018f,
                                            highlighter = !pen,
                                        ),
                                    )
                                    dragId = id
                                }
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                val id = dragId ?: return@detectDragGestures
                                val idx = annotations.indexOfFirst { it.id == id }
                                val ink = annotations.getOrNull(idx) as? PageAnnotation.Ink ?: return@detectDragGestures
                                annotations[idx] = ink.copy(points = ink.points + toNorm(change.position, r))
                            },
                            onDragEnd = { dragId = null },
                            onDragCancel = { dragId = null },
                        )
                        AnnotateTool.TEXT -> detectTapGestures { pos ->
                            if (r.contains(pos)) { textAt = toNorm(pos, r); textDraft = "" }
                        }
                        AnnotateTool.REDACT -> detectDragGestures(
                            onDragStart = { pos ->
                                if (r.contains(pos)) {
                                    snapshot()
                                    val n = toNorm(pos, r)
                                    val id = nextId++
                                    annotations.add(PageAnnotation.Redaction(id, NormalizedRect(n.x, n.y, n.x, n.y)))
                                    dragId = id
                                    redactStart = n
                                    selectedId = id
                                }
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                val id = dragId ?: return@detectDragGestures
                                val start = redactStart ?: return@detectDragGestures
                                val idx = annotations.indexOfFirst { it.id == id }
                                if (idx < 0) return@detectDragGestures
                                val n = toNorm(change.position, r)
                                annotations[idx] = PageAnnotation.Redaction(
                                    id,
                                    NormalizedRect(min(start.x, n.x), min(start.y, n.y), max(start.x, n.x), max(start.y, n.y)),
                                )
                            },
                            onDragEnd = {
                                val id = dragId
                                val idx = annotations.indexOfFirst { it.id == id }
                                if (idx >= 0) {
                                    val a = annotations[idx] as PageAnnotation.Redaction
                                    if (a.rect.width < 0.01f || a.rect.height < 0.01f) annotations.removeAt(idx) else selectedId = id
                                }
                                dragId = null
                                redactStart = null
                            },
                            onDragCancel = { dragId = null; redactStart = null },
                        )
                        AnnotateTool.SELECT -> detectDragGestures(
                            onDragStart = { pos ->
                                val n = toNorm(pos, r)
                                val hit = annotations.lastOrNull { hitTest(it, n.x, n.y) }
                                selectedId = hit?.id
                                dragId = hit?.id
                                resizing = hit is PageAnnotation.Signature && nearCorner(hit.rect, n.x, n.y)
                                if (hit != null) snapshot()
                            },
                            onDrag = { change, drag ->
                                change.consume()
                                val id = dragId
                                if (id == null) {
                                    if (zoom > 1.01f) {
                                        val maxX = boxPx.width * (zoom - 1f) * 0.5f
                                        val maxY = boxPx.height * (zoom - 1f) * 0.5f
                                        pan = Offset(
                                            (pan.x + drag.x).coerceIn(-maxX, maxX),
                                            (pan.y + drag.y).coerceIn(-maxY, maxY),
                                        )
                                    }
                                    return@detectDragGestures
                                }
                                val idx = annotations.indexOfFirst { it.id == id }
                                if (idx < 0) return@detectDragGestures
                                val dx = drag.x / r.width
                                val dy = drag.y / r.height
                                when (val a = annotations[idx]) {
                                    is PageAnnotation.Signature -> {
                                        if (resizing) {
                                            val width = (a.rect.width + dx).coerceIn(0.1f, 0.95f)
                                            annotations[idx] = a.copy(rect = NormalizedRect(a.rect.left, a.rect.top, a.rect.left + width, a.rect.top + signatureHeight(width, a.bitmap)))
                                        } else annotations[idx] = a.copy(rect = a.rect.moved(dx, dy))
                                    }
                                    is PageAnnotation.Text -> annotations[idx] = a.copy(
                                        x = (a.x + dx).coerceIn(0f, 0.95f),
                                        y = (a.y + dy).coerceIn(0.02f, 0.98f),
                                    )
                                    is PageAnnotation.Redaction -> annotations[idx] = a.copy(rect = a.rect.moved(dx, dy))
                                    is PageAnnotation.Ink -> {}
                                }
                            },
                            onDragEnd = { dragId = null; resizing = false },
                            onDragCancel = { dragId = null; resizing = false },
                        )
                    }
                },
        ) {
            val img = pageBmp ?: return@Canvas
            val r = zoomedFittedRect(IntSize(size.width.toInt(), size.height.toInt()), pagePx, zoom, pan)
            drawImage(
                img,
                dstOffset = IntOffset(r.left.roundToInt(), r.top.roundToInt()),
                dstSize = IntSize(r.width.roundToInt(), r.height.roundToInt()),
            )
            annotations.forEach { a ->
                when (a) {
                    is PageAnnotation.Signature -> {
                        val w = (a.rect.width * r.width).roundToInt()
                        val h = (a.rect.height * r.height).roundToInt()
                        if (w > 0 && h > 0) drawImage(
                            a.bitmap.asImageBitmap(),
                            dstOffset = IntOffset((r.left + a.rect.left * r.width).roundToInt(), (r.top + a.rect.top * r.height).roundToInt()),
                            dstSize = IntSize(w, h),
                        )
                    }
                    is PageAnnotation.Text -> drawText(
                        measurer, a.text,
                        topLeft = Offset(r.left + a.x * r.width, r.top + a.y * r.height),
                        style = TextStyle(color = Color.Black, fontSize = (a.size * r.height).toSp()),
                    )
                    is PageAnnotation.Ink -> {
                        if (a.points.size >= 2) {
                            val path = Path().apply {
                                moveTo(r.left + a.points.first().x * r.width, r.top + a.points.first().y * r.height)
                                a.points.drop(1).forEach { lineTo(r.left + it.x * r.width, r.top + it.y * r.height) }
                            }
                            drawPath(
                                path, Color(a.colorArgb),
                                alpha = if (a.highlighter) 0.35f else 1f,
                                style = Stroke(width = (a.width * r.width).coerceAtLeast(1f), cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                        }
                    }
                    is PageAnnotation.Redaction -> drawRect(
                        Color.Black,
                        topLeft = Offset(r.left + a.rect.left * r.width, r.top + a.rect.top * r.height),
                        size = Size(a.rect.width * r.width, a.rect.height * r.height),
                    )
                }
            }
            annotations.firstOrNull { it.id == selectedId }?.let { sel ->
                val box = selectionRect(sel, r)
                if (box != null) {
                    drawRect(primary, topLeft = box.topLeft, size = box.size, style = Stroke(2f))
                    drawCircle(primary, 8f, Offset(box.right, box.bottom))
                }
            }
        }

        // Placed items + undo/redo
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(enabled = undo.isNotEmpty(), onClick = { undoOnce() }) { Text(stringResource(R.string.edit_undo)) }
            TextButton(enabled = redo.isNotEmpty(), onClick = { redoOnce() }) { Text(stringResource(R.string.edit_redo)) }
            LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(annotations.toList(), key = { it.id }) { a ->
                    FilterChip(a.id == selectedId, { selectedId = a.id }, { Text(labelOf(a)) })
                }
            }
        }

        // Signature picker
        LazyRow(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item {
                OutlinedButton(onClick = { padOpen = true }) { Text(stringResource(R.string.signature_new)) }
            }
            items(signatures, key = { it.path }) { f ->
                val bmp = remember(f) { store.load(f) }
                if (bmp != null) Card(
                    Modifier.size(96.dp, 48.dp).clickable { addSignature(bmp) },
                ) {
                    Box(Modifier.fillMaxSize().background(Color.White).padding(4.dp), contentAlignment = Alignment.Center) {
                        Image(bmp.asImageBitmap(), stringResource(R.string.signature_place), Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    }
                }
            }
        }

        // Controls for the selected item (also the keyboard/TalkBack fallback for dragging)
        val sel = annotations.firstOrNull { it.id == selectedId }
        if (sel != null) Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.annotation_selected, labelOf(sel)), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                IconButton(onClick = { snapshot(); annotations.removeAll { it.id == sel.id }; selectedId = null }) {
                    Icon(Icons.Filled.Delete, stringResource(R.string.annotation_delete))
                }
            }
            when (sel) {
                is PageAnnotation.Signature -> {
                    ControlSlider(stringResource(R.string.position_x), sel.rect.left, 0f..(1f - sel.rect.width).coerceAtLeast(0.01f)) { v ->
                        updateSelected { (it as PageAnnotation.Signature).copy(rect = NormalizedRect(v, it.rect.top, v + it.rect.width, it.rect.bottom)) }
                    }
                    ControlSlider(stringResource(R.string.position_y), sel.rect.top, 0f..(1f - sel.rect.height).coerceAtLeast(0.01f)) { v ->
                        updateSelected { (it as PageAnnotation.Signature).copy(rect = NormalizedRect(it.rect.left, v, it.rect.right, v + it.rect.height)) }
                    }
                    ControlSlider(stringResource(R.string.annotation_size), sel.rect.width, 0.1f..0.9f) { v ->
                        updateSelected { a -> (a as PageAnnotation.Signature).let { s -> s.copy(rect = NormalizedRect(s.rect.left, s.rect.top, s.rect.left + v, s.rect.top + signatureHeight(v, s.bitmap))) } }
                    }
                }
                is PageAnnotation.Text -> {
                    ControlSlider(stringResource(R.string.position_x), sel.x, 0f..0.9f) { v -> updateSelected { (it as PageAnnotation.Text).copy(x = v) } }
                    ControlSlider(stringResource(R.string.position_y), sel.y, 0.02f..0.98f) { v -> updateSelected { (it as PageAnnotation.Text).copy(y = v) } }
                    ControlSlider(stringResource(R.string.annotation_size), sel.size, 0.01f..0.08f) { v -> updateSelected { (it as PageAnnotation.Text).copy(size = v) } }
                }
                is PageAnnotation.Ink -> Text(stringResource(R.string.annotation_ink_selected), style = MaterialTheme.typography.bodySmall)
                is PageAnnotation.Redaction -> {
                    ControlSlider(stringResource(R.string.position_x), sel.rect.left, 0f..(1f - sel.rect.width).coerceAtLeast(0.01f)) { v ->
                        updateSelected { (it as PageAnnotation.Redaction).copy(rect = NormalizedRect(v, it.rect.top, v + it.rect.width, it.rect.bottom)) }
                    }
                    ControlSlider(stringResource(R.string.position_y), sel.rect.top, 0f..(1f - sel.rect.height).coerceAtLeast(0.01f)) { v ->
                        updateSelected { (it as PageAnnotation.Redaction).copy(rect = NormalizedRect(it.rect.left, v, it.rect.right, v + it.rect.height)) }
                    }
                    ControlSlider(stringResource(R.string.annotation_width), sel.rect.width, 0.02f..1f) { v ->
                        updateSelected { a -> (a as PageAnnotation.Redaction).let { x -> x.copy(rect = NormalizedRect(x.rect.left, x.rect.top, (x.rect.left + v).coerceAtMost(1f), x.rect.bottom)) } }
                    }
                    ControlSlider(stringResource(R.string.annotation_height), sel.rect.height, 0.02f..1f) { v ->
                        updateSelected { a -> (a as PageAnnotation.Redaction).let { x -> x.copy(rect = NormalizedRect(x.rect.left, x.rect.top, x.rect.right, (x.rect.top + v).coerceAtMost(1f))) } }
                    }
                }
            }
        }

        if (saving) {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp))
        }
        message?.let { Text(it, Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (annotations.isEmpty()) Text(
                stringResource(R.string.annotation_empty),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            ) else Box(Modifier.weight(1f))
            Button(enabled = (annotations.isNotEmpty() || hadAnnotations) && !saving, onClick = {
                saving = true; progress = 0f; message = null
                val items = annotations.toList()
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            scans.ensureOriginalBackup(scan)
                            val proj = Projects.ensure(scans.dir, scan.file.name, scan.file)
                            require(pageIndex in proj.pages.indices) { "Page does not exist" }
                            val attDir = Projects.attachmentsDir(scans.dir, scan.file.name)
                            val json = Projects.annotationsToJson(attDir, items)
                            val updated = proj.copy(pages = proj.pages.mapIndexed { i, p ->
                                if (i == pageIndex) p.copy(annotationsJson = json) else p
                            })
                            Projects.saveAndRender(scans.dir, scan.file.name, scan.file, updated, onProgress = { p -> progress = p })
                            scans.refresh(scan)
                        }
                    }
                    saving = false
                    result.onSuccess {
                        hadAnnotations = annotations.isNotEmpty()
                        onSaved()
                    }.onFailure { message = it.message ?: it.javaClass.simpleName }
                }
            }) { Text(stringResource(if (saving) R.string.annotation_saving else R.string.annotation_save)) }
        }
    }

    if (padOpen) SignaturePadDialog(
        onDismiss = { padOpen = false },
        onSave = { bmp ->
            store.save(bmp)
            signatures = store.list()
            padOpen = false
            addSignature(bmp)
        },
    )

    textAt?.let { at ->
        AlertDialog(
            onDismissRequest = { textAt = null },
            title = { Text(stringResource(R.string.annotation_add_text)) },
            text = { OutlinedTextField(textDraft, { textDraft = it }, label = { Text(stringResource(R.string.annotation_text_label)) }, minLines = 3) },
            confirmButton = {
                TextButton(enabled = textDraft.isNotBlank(), onClick = {
                    snapshot()
                    val id = nextId++
                    annotations.add(PageAnnotation.Text(id, textDraft, at.x.coerceIn(0f, 0.9f), at.y.coerceIn(0.02f, 0.98f), 0.03f))
                    selectedId = id; tool = AnnotateTool.SELECT; textAt = null
                }) { Text(stringResource(R.string.add_action)) }
            },
            dismissButton = { TextButton(onClick = { textAt = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (stampDialog) {
        val spec = StampSpec(stampTitle, stampSubtitle, stampIncludeDate, stampShape, stampInk)
        val previewBmp = remember(stampTitle, stampSubtitle, stampIncludeDate, stampShape, stampInk) {
            StampMaker.render(spec, 256)
        }
        AlertDialog(
            onDismissRequest = { stampDialog = false },
            title = { Text(stringResource(R.string.rubber_stamp_title)) },
            text = {
                Column(Modifier.height(420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (savedStamps.isNotEmpty()) {
                        Text(stringResource(R.string.stamp_saved), style = MaterialTheme.typography.labelLarge)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(savedStamps, key = { it.path }) { f ->
                                val bmp = remember(f.path) { stampStore.load(f) }
                                if (bmp != null) Box(
                                    Modifier.size(72.dp).background(Color.White).border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                        .clickable { addSignature(bmp); stampDialog = false },
                                ) {
                                    Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize().padding(4.dp), contentScale = ContentScale.Fit)
                                    Text(
                                        "×",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.align(Alignment.TopEnd).clickable {
                                            stampStore.delete(f)
                                            savedStamps = stampStore.list()
                                        }.padding(horizontal = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(110.dp).background(Color.White).border(1.dp, MaterialTheme.colorScheme.outlineVariant), contentAlignment = Alignment.Center) {
                        Image(previewBmp.asImageBitmap(), null, Modifier.fillMaxSize().padding(6.dp), contentScale = ContentScale.Fit)
                    }
                    OutlinedTextField(stampTitle, { stampTitle = it }, label = { Text(stringResource(R.string.stamp_title_label)) }, singleLine = true)
                    OutlinedTextField(stampSubtitle, { stampSubtitle = it }, label = { Text(stringResource(R.string.stamp_subtitle_label)) }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(stampShape == StampShape.CIRCULAR, { stampShape = StampShape.CIRCULAR }, { Text(stringResource(R.string.stamp_circular)) })
                        FilterChip(stampShape == StampShape.RECTANGULAR, { stampShape = StampShape.RECTANGULAR }, { Text(stringResource(R.string.stamp_rectangular)) })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StampInk.entries.forEach { ink ->
                            FilterChip(stampInk == ink, { stampInk = ink }, { Text(stringResource(ink.labelRes)) })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.stamp_include_date), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Switch(stampIncludeDate, { stampIncludeDate = it })
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = stampTitle.isNotBlank(), onClick = {
                    val savedFile = stampStore.save(spec)
                    savedStamps = stampStore.list()
                    stampStore.load(savedFile)?.let { addSignature(it) }
                    stampDialog = false
                }) { Text(stringResource(R.string.stamp_save_place)) }
            },
            dismissButton = { TextButton(onClick = { stampDialog = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun ControlSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.width(40.dp), style = MaterialTheme.typography.bodySmall)
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.weight(1f),
        )
        Text("${(value * 100).roundToInt()}%", Modifier.width(44.dp), style = MaterialTheme.typography.labelSmall)
    }
}

private fun labelOf(a: PageAnnotation): String = when (a) {
    is PageAnnotation.Signature -> "Signature #${a.id}"
    is PageAnnotation.Text -> "\"${a.text.take(10)}\" #${a.id}"
    is PageAnnotation.Ink -> (if (a.highlighter) "Highlight" else "Pen") + " #${a.id}"
    is PageAnnotation.Redaction -> "Redaction #${a.id}"
}

private fun hitTest(a: PageAnnotation, x: Float, y: Float): Boolean = when (a) {
    is PageAnnotation.Signature -> a.rect.contains(x, y)
    is PageAnnotation.Text -> x in a.x..(a.x + 0.45f) && y in a.y..(a.y + a.size * 1.6f)
    is PageAnnotation.Ink -> false
    is PageAnnotation.Redaction -> a.rect.contains(x, y)
}

private fun nearCorner(r: NormalizedRect, x: Float, y: Float): Boolean =
    (x - r.right).let { it * it } + (y - r.bottom).let { it * it } < 0.04f * 0.04f

private fun selectionRect(a: PageAnnotation, r: Rect): Rect? = when (a) {
    is PageAnnotation.Signature -> Rect(
        r.left + a.rect.left * r.width, r.top + a.rect.top * r.height,
        r.left + a.rect.right * r.width, r.top + a.rect.bottom * r.height,
    )
    is PageAnnotation.Text -> Rect(
        r.left + a.x * r.width, r.top + a.y * r.height,
        r.left + (a.x + 0.45f) * r.width, r.top + (a.y + a.size * 1.6f) * r.height,
    )
    is PageAnnotation.Ink -> null
    is PageAnnotation.Redaction -> Rect(
        r.left + a.rect.left * r.width, r.top + a.rect.top * r.height,
        r.left + a.rect.right * r.width, r.top + a.rect.bottom * r.height,
    )
}

private fun zoomedFittedRect(container: IntSize, content: IntSize, zoom: Float, pan: Offset): Rect {
    val base = fittedRect(container, content)
    if (base == Rect.Zero || zoom <= 1.001f) return base
    val w = base.width * zoom
    val h = base.height * zoom
    val cx = base.left + base.width / 2f + pan.x
    val cy = base.top + base.height / 2f + pan.y
    return Rect(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
}

private fun fittedRect(container: IntSize, content: IntSize): Rect {
    if (container.width == 0 || container.height == 0 || content.width == 0 || content.height == 0) return Rect.Zero
    val scale = min(container.width.toFloat() / content.width, container.height.toFloat() / content.height)
    val w = content.width * scale
    val h = content.height * scale
    val left = (container.width - w) / 2f
    val top = (container.height - h) / 2f
    return Rect(left, top, left + w, top + h)
}

private fun toNorm(pos: Offset, r: Rect): Offset =
    Offset(((pos.x - r.left) / r.width).coerceIn(0f, 1f), ((pos.y - r.top) / r.height).coerceIn(0f, 1f))
