package app.uprint.android

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color as UiColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.uprint.android.IdCardSheet.Enhance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

/** What the user changed on one page: crop (0..1 of the page), rotation in quarter turns, clean-up. */
internal data class PageEdit(
    val crop: RectF = RectF(0f, 0f, 1f, 1f),
    val rotate: Int = 0,
    val enhance: Enhance = Enhance.ORIGINAL,
    val dewarp: DewarpParams = DewarpParams(),
) {
    fun copyOf() = copy(crop = RectF(crop))
}

private const val VIEW_DPI = 120
private const val SAVE_DPI = 200

private inline fun <T> withRenderer(file: File, block: (PdfRenderer) -> T): T =
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use(block) }

private fun renderPage(r: PdfRenderer, index: Int, dpi: Int): Bitmap = r.openPage(index).use { p ->
    val w = (p.width * dpi / 72f).roundToInt().coerceAtLeast(1)
    val h = (p.height * dpi / 72f).roundToInt().coerceAtLeast(1)
    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
        b.eraseColor(Color.WHITE)
        p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
    }
}

/** Crop, rotate (quarter turns) and clean up [src]; may return [src] itself when nothing changes. */
internal fun applyEdit(src: Bitmap, e: PageEdit): Bitmap {
    val l = (e.crop.left * src.width).roundToInt().coerceIn(0, src.width - 1)
    val t = (e.crop.top * src.height).roundToInt().coerceIn(0, src.height - 1)
    val r = (e.crop.right * src.width).roundToInt().coerceIn(l + 1, src.width)
    val b = (e.crop.bottom * src.height).roundToInt().coerceIn(t + 1, src.height)
    var out = if (l == 0 && t == 0 && r == src.width && b == src.height) src else Bitmap.createBitmap(src, l, t, r - l, b - t)
    if (e.rotate % 4 != 0) {
        val m = Matrix().apply { postRotate(90f * (e.rotate % 4)) }
        val rotated = Bitmap.createBitmap(out, 0, 0, out.width, out.height, m, true)
        if (rotated !== out && out !== src) out.recycle()
        out = rotated
    }
    if (e.enhance != Enhance.ORIGINAL) out = IdCardSheet.enhance(out, e.enhance)
    if (e.dewarp.curvature > 0.001f) {
        val warped = BookDewarp.warpBitmap(out, e.dewarp)
        if (warped !== out) {
            if (out !== src) out.recycle()
            out = warped
        }
    }
    return out
}

/**
 * Rewrites [file] page by page with the edits applied (same paper size), then replaces it. Pages set to
 * [Enhance.AI] go through [ai] (slow; it reports 0..1 for that page); [onProgress] is 0..1 over all pages.
 */
internal suspend fun writeEditedPdf(file: File, edits: List<PageEdit>, onProgress: (Float) -> Unit,
                                   ai: (suspend (Bitmap, (Float) -> Unit) -> Bitmap)? = null) {
    val tmp = File(file.parentFile, file.name + ".edited")
    val doc = PdfDocument()
    try {
        withRenderer(file) { r ->
            for (i in 0 until r.pageCount) {
                val edit = edits.getOrElse(i) { PageEdit() }
                var pageW = 0
                var pageH = 0
                val src = r.openPage(i).use { p ->
                    pageW = p.width
                    pageH = p.height
                    val w = (p.width * SAVE_DPI / 72f).roundToInt().coerceAtLeast(1)
                    val h = (p.height * SAVE_DPI / 72f).roundToInt().coerceAtLeast(1)
                    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
                        b.eraseColor(Color.WHITE)
                        p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    }
                }
                var bmp = applyEdit(src, edit)
                if (edit.enhance == Enhance.AI && ai != null) {
                    val up = ai(bmp) { part -> onProgress((i + part) / r.pageCount) }
                    if (up !== bmp) { bmp.recycle(); bmp = up }
                }
                val page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, i + 1).create())
                page.canvas.drawColor(Color.WHITE)
                val s = min(pageW / bmp.width.toFloat(), pageH / bmp.height.toFloat())
                val dw = bmp.width * s
                val dh = bmp.height * s
                page.canvas.drawBitmap(bmp, null, RectF((pageW - dw) / 2f, (pageH - dh) / 2f, (pageW + dw) / 2f, (pageH + dh) / 2f),
                    Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
                doc.finishPage(page)
                if (bmp !== src) bmp.recycle()
                src.recycle()
                onProgress((i + 1f) / r.pageCount)
            }
        }
        tmp.outputStream().use { doc.writeTo(it) }
    } catch (t: Throwable) {
        tmp.delete()
        throw t
    } finally {
        doc.close()
    }
    if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
}

/**
 * Edits a saved scan (from My scans): crop with draggable corners, rotate, clean-up filter, with undo / redo, and
 * saves the result back into the same PDF (same paper size, new pages from the edited images).
 */
@Composable
fun EditScanScreen(scan: SavedScan, onSaved: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { ScanStore(ctx) }
    val scope = rememberCoroutineScope()
    var pageCount by remember { mutableIntStateOf(0) }
    var page by remember { mutableIntStateOf(0) }
    var raw by remember { mutableStateOf<Bitmap?>(null) }
    val edits = remember { mutableStateMapOf<Int, PageEdit>() }
    val undo = remember { mutableStateListOf<Pair<Int, PageEdit>>() }
    val redo = remember { mutableStateListOf<Pair<Int, PageEdit>>() }
    var saving by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var error by remember { mutableStateOf<String?>(null) }
    var saveJob by remember { mutableStateOf<Job?>(null) }
    val ai = remember { AiUpscaler(ctx) }
    DisposableEffect(Unit) { onDispose { ai.close() } }
    val edit = edits[page] ?: PageEdit()

    LaunchedEffect(scan.file.path) {
        pageCount = withContext(Dispatchers.IO) { runCatching { withRenderer(scan.file) { it.pageCount } }.getOrDefault(0) }
    }
    LaunchedEffect(scan.file.path, page, pageCount) {
        if (pageCount == 0) return@LaunchedEffect
        raw = withContext(Dispatchers.IO) {
            runCatching { withRenderer(scan.file) { r -> renderPage(r, page.coerceIn(0, r.pageCount - 1), VIEW_DPI) } }.getOrNull()
        }
    }
    // Rotation and clean-up are shown live; the crop is drawn over the page while adjusting it.
    val shown = remember(raw, edit.rotate, edit.enhance) {
        raw?.let { applyEdit(it, PageEdit(crop = RectF(0f, 0f, 1f, 1f), rotate = edit.rotate, enhance = edit.enhance, dewarp = edit.dewarp)) }
    }
    fun change(new: PageEdit) {
        undo.add(page to edit.copyOf())
        redo.clear()
        edits[page] = new
    }
    fun undoOnce() {
        val (p, e) = undo.removeLastOrNull() ?: return
        redo.add(p to (edits[p] ?: PageEdit()).copyOf())
        edits[p] = e
        page = p
    }
    fun redoOnce() {
        val (p, e) = redo.removeLastOrNull() ?: return
        undo.add(p to (edits[p] ?: PageEdit()).copyOf())
        edits[p] = e
        page = p
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (pageCount > 1) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(enabled = page > 0 && !saving, onClick = { page-- }) { Text(stringResource(R.string.prev)) }
            Text(stringResource(R.string.preview_page, page + 1, pageCount))
            TextButton(enabled = page < pageCount - 1 && !saving, onClick = { page++ }) { Text(stringResource(R.string.next)) }
        }
        val img = shown
        if (img != null) Box(Modifier.fillMaxWidth().aspectRatio(img.width.toFloat() / img.height)) {
            Image(img.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            CropBox(edit.crop, enabled = !saving,
                onChange = { c -> edits[page] = edit.copy(crop = RectF(c)) },
                onCommit = { before -> undo.add(page to edit.copy(crop = RectF(before))); redo.clear() },
                modifier = Modifier.fillMaxSize())
        } else CircularProgressIndicator()
        Text(stringResource(R.string.edit_hint), style = MaterialTheme.typography.bodySmall)
        // Accessible alternative to the drag-only crop handles.
        CropSliders(edit.crop, enabled = !saving) { c -> edits[page] = edit.copy(crop = c) }
        Text(stringResource(R.string.dewarp_label), style = MaterialTheme.typography.labelLarge)
        EdgeSlider(stringResource(R.string.dewarp_spine), edit.dewarp.spineX, 0.1f, 0.9f, enabled = !saving) { v ->
            edits[page] = edit.copy(dewarp = edit.dewarp.copy(spineX = v))
        }
        EdgeSlider(stringResource(R.string.dewarp_curve), edit.dewarp.curvature, 0f, 1f, enabled = !saving) { v ->
            edits[page] = edit.copy(dewarp = edit.dewarp.copy(curvature = v))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val rotateLeft = stringResource(R.string.rotate_left)
            val rotateRight = stringResource(R.string.rotate_right)
            OutlinedButton(enabled = !saving, onClick = { change(edit.copyOf().copy(rotate = (edit.rotate + 3) % 4)) },
                modifier = Modifier.testTag("rotate_left").semantics { contentDescription = rotateLeft }) { Text("⟲") }
            OutlinedButton(enabled = !saving, onClick = { change(edit.copyOf().copy(rotate = (edit.rotate + 1) % 4)) },
                modifier = Modifier.testTag("rotate_right").semantics { contentDescription = rotateRight }) { Text("⟳") }
            TextButton(enabled = undo.isNotEmpty() && !saving, onClick = { undoOnce() }, modifier = Modifier.testTag("undo")) { Text(stringResource(R.string.edit_undo)) }
            TextButton(enabled = redo.isNotEmpty() && !saving, onClick = { redoOnce() }, modifier = Modifier.testTag("redo")) { Text(stringResource(R.string.edit_redo)) }
        }
        Text(stringResource(R.string.id_clean_label), style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Enhance.values().forEach { m ->
                FilterChip(edit.enhance == m, { change(edit.copyOf().copy(enhance = m)) }, { Text(stringResource(m.label())) },
                    modifier = Modifier.testTag("enhance_" + m.name), enabled = !saving)
            }
        }
        if (edit.enhance == Enhance.AI) Text(stringResource(R.string.edit_ai_note), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (saving) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.weight(1f))
            TextButton(onClick = { saveJob?.cancel() }) { Text(stringResource(R.string.cancel)) }
        }
        // Undoing back to the first state leaves an entry in the map, so compare with the untouched page instead.
        Button(enabled = !saving && pageCount > 0 && edits.values.any { it != PageEdit() }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("save"), onClick = {
            saving = true; error = null; progress = 0f
            saveJob = scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        writeEditedPdf(scan.file, List(pageCount) { edits[it] ?: PageEdit() }, onProgress = { progress = it }) { bmp, report ->
                            ai.upscale(bmp) { part -> report(part) }
                        }
                        store.refresh(scan)
                    }
                    Toast.makeText(ctx, R.string.edit_saved, Toast.LENGTH_SHORT).show()
                    onSaved()
                } catch (c: CancellationException) {
                    error = ctx.getString(R.string.status_cancelled)
                    throw c
                } catch (t: Throwable) {
                    error = t.message ?: t.javaClass.simpleName
                } finally {
                    saving = false
                    saveJob = null
                }
            }
        }) { Text(stringResource(if (saving) R.string.setting_up else R.string.edit_save)) }
    }
}

private fun cornersOf(r: RectF) = listOf(Offset(r.left, r.top), Offset(r.right, r.top), Offset(r.left, r.bottom), Offset(r.right, r.bottom))

/** The dimmed area outside [crop] plus its four draggable corner handles. */
@Composable
private fun CropBox(crop: RectF, enabled: Boolean, onChange: (RectF) -> Unit, onCommit: (RectF) -> Unit, modifier: Modifier) {
    var box by remember { mutableStateOf(IntSize.Zero) }
    var active by remember { mutableIntStateOf(-1) }
    var before by remember { mutableStateOf(RectF(0f, 0f, 1f, 1f)) }
    val current by rememberUpdatedState(crop)
    val cropDesc = stringResource(R.string.crop_box_desc)
    Canvas(modifier.onSizeChanged { box = it }
        .semantics { contentDescription = cropDesc }
        .pointerInput(enabled) {
        if (!enabled) return@pointerInput
        detectDragGestures(
            onDragStart = { pos ->
                if (box.width > 0 && box.height > 0) {
                    val n = Offset(pos.x / box.width, pos.y / box.height)
                    val corners = cornersOf(current)
                    val i = corners.indices.minByOrNull { (corners[it] - n).getDistance() } ?: 0
                    active = if ((corners[i] - n).getDistance() < 0.2f) i else -1
                    before = RectF(current)
                }
            },
            onDrag = { change, drag ->
                change.consume()
                if (active < 0 || box.width == 0 || box.height == 0) return@detectDragGestures
                val dx = drag.x / box.width
                val dy = drag.y / box.height
                val c = RectF(current)
                val minSize = 0.1f
                when (active) {
                    0 -> { c.left = (c.left + dx).coerceIn(0f, c.right - minSize); c.top = (c.top + dy).coerceIn(0f, c.bottom - minSize) }
                    1 -> { c.right = (c.right + dx).coerceIn(c.left + minSize, 1f); c.top = (c.top + dy).coerceIn(0f, c.bottom - minSize) }
                    2 -> { c.left = (c.left + dx).coerceIn(0f, c.right - minSize); c.bottom = (c.bottom + dy).coerceIn(c.top + minSize, 1f) }
                    else -> { c.right = (c.right + dx).coerceIn(c.left + minSize, 1f); c.bottom = (c.bottom + dy).coerceIn(c.top + minSize, 1f) }
                }
                onChange(c)
            },
            onDragEnd = { if (active >= 0) onCommit(before); active = -1 },
            onDragCancel = { active = -1 })
    }) {
        val l = crop.left * size.width
        val t = crop.top * size.height
        val r = crop.right * size.width
        val b = crop.bottom * size.height
        val dim = UiColor.Black.copy(alpha = 0.5f)
        drawRect(dim, Offset.Zero, Size(size.width, t))
        drawRect(dim, Offset(0f, b), Size(size.width, size.height - b))
        drawRect(dim, Offset(0f, t), Size(l, b - t))
        drawRect(dim, Offset(r, t), Size(size.width - r, b - t))
        drawRect(UiColor.White, Offset(l, t), Size(r - l, b - t), style = Stroke(2f))
        cornersOf(crop).forEach { c ->
            val o = Offset(c.x * size.width, c.y * size.height)
            drawCircle(UiColor.White, 9f, o)
            drawCircle(UiColor.Black, 9f, o, style = Stroke(2f))
        }
    }
}

/** Four sliders that move the crop edges precisely; the accessible alternative to dragging corners. */
@Composable
private fun CropSliders(crop: RectF, enabled: Boolean, onChange: (RectF) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.crop_adjust), style = MaterialTheme.typography.labelLarge)
        EdgeSlider(stringResource(R.string.crop_left), crop.left, 0f, (crop.right - 0.1f).coerceAtLeast(0f), enabled) { v ->
            onChange(RectF(v, crop.top, crop.right, crop.bottom))
        }
        EdgeSlider(stringResource(R.string.crop_top), crop.top, 0f, (crop.bottom - 0.1f).coerceAtLeast(0f), enabled) { v ->
            onChange(RectF(crop.left, v, crop.right, crop.bottom))
        }
        EdgeSlider(stringResource(R.string.crop_right), crop.right, (crop.left + 0.1f).coerceAtMost(1f), 1f, enabled) { v ->
            onChange(RectF(crop.left, crop.top, v, crop.bottom))
        }
        EdgeSlider(stringResource(R.string.crop_bottom), crop.bottom, (crop.top + 0.1f).coerceAtMost(1f), 1f, enabled) { v ->
            onChange(RectF(crop.left, crop.top, crop.right, v))
        }
    }
}

@Composable
private fun EdgeSlider(label: String, value: Float, min: Float, max: Float, enabled: Boolean, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.width(56.dp), style = MaterialTheme.typography.bodySmall)
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = min..max.coerceAtLeast(min + 0.01f),
            enabled = enabled,
            modifier = Modifier.weight(1f),
        )
        Text("${(value * 100).roundToInt()}%", Modifier.width(44.dp), style = MaterialTheme.typography.labelSmall)
    }
}
