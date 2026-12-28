package app.uprint.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color as UiColor
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.uprint.android.IdCardSheet.Enhance
import app.uprint.core.DocumentCleaner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Four normalized corner points (0..1 of page): TL, TR, BR, BL. */
internal data class CropQuad(
    val tlX: Float = 0f, val tlY: Float = 0f,
    val trX: Float = 1f, val trY: Float = 0f,
    val brX: Float = 1f, val brY: Float = 1f,
    val blX: Float = 0f, val blY: Float = 1f,
) {
    val isFull: Boolean
        get() = tlX <= 0.001f && tlY <= 0.001f &&
            trX >= 0.999f && trY <= 0.001f &&
            brX >= 0.999f && brY >= 0.999f &&
            blX <= 0.001f && blY >= 0.999f

    fun points(): List<Pair<Float, Float>> = listOf(tlX to tlY, trX to trY, brX to brY, blX to blY)

    fun withPoint(index: Int, x: Float, y: Float): CropQuad {
        val cx = x.coerceIn(0f, 1f)
        val cy = y.coerceIn(0f, 1f)
        return when (index) {
            0 -> copy(tlX = cx, tlY = cy)
            1 -> copy(trX = cx, trY = cy)
            2 -> copy(brX = cx, brY = cy)
            else -> copy(blX = cx, blY = cy)
        }
    }

    /** Computes the unwarped rectangle dimensions in pixels for a source image of [w]×[h]. */
    fun targetSize(w: Int, h: Int): Pair<Int, Int> {
        val top = hypot((trX - tlX) * w, (trY - tlY) * h)
        val bottom = hypot((brX - blX) * w, (brY - blY) * h)
        val left = hypot((blX - tlX) * w, (blY - tlY) * h)
        val right = hypot((brX - trX) * w, (brY - trY) * h)
        val outW = max(top, bottom).roundToInt().coerceIn(32, max(w, 32))
        val outH = max(left, right).roundToInt().coerceIn(32, max(h, 32))
        return outW to outH
    }
}

/** What the user changed on one page: crop (rect or 4-corner perspective), rotation, clean-up, manual sliders. */
internal data class PageEdit(
    val crop: RectF = RectF(0f, 0f, 1f, 1f),
    val rotate: Int = 0,
    val enhance: Enhance = Enhance.ORIGINAL,
    val dewarp: DewarpParams = DewarpParams(),
    val quad: CropQuad = CropQuad(),
    val perspectiveMode: Boolean = false,
    val brightness: Float = 0f, // -100..100
    val contrast: Float = 1f,   // 0.5..2.0
    val sharpness: Float = 0f,  // 0..1
) {
    fun copyOf() = copy(crop = RectF(crop))
    val hasManualAdjust: Boolean
        get() = kotlin.math.abs(brightness) > 0.5f || kotlin.math.abs(contrast - 1f) > 0.01f || sharpness > 0.01f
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

/** Crop (rect or 4-corner perspective), rotate (quarter turns), clean up, and apply manual sliders. */
internal fun applyEdit(src: Bitmap, e: PageEdit): Bitmap {
    var out: Bitmap = if (e.perspectiveMode && !e.quad.isFull) {
        applyPerspectiveCrop(src, e.quad)
    } else {
        val l = (e.crop.left * src.width).roundToInt().coerceIn(0, src.width - 1)
        val t = (e.crop.top * src.height).roundToInt().coerceIn(0, src.height - 1)
        val r = (e.crop.right * src.width).roundToInt().coerceIn(l + 1, src.width)
        val b = (e.crop.bottom * src.height).roundToInt().coerceIn(t + 1, src.height)
        if (l == 0 && t == 0 && r == src.width && b == src.height) src else Bitmap.createBitmap(src, l, t, r - l, b - t)
    }
    if (e.rotate % 4 != 0) {
        val m = Matrix().apply { postRotate(90f * (e.rotate % 4)) }
        val rotated = Bitmap.createBitmap(out, 0, 0, out.width, out.height, m, true)
        if (rotated !== out && out !== src) out.recycle()
        out = rotated
    }
    if (e.enhance != Enhance.ORIGINAL) {
        val enhanced = IdCardSheet.enhance(out, e.enhance)
        if (enhanced !== out) {
            if (out !== src) out.recycle()
            out = enhanced
        }
    }
    if (e.hasManualAdjust) {
        val adjusted = applyManualAdjustments(out, e.brightness, e.contrast, e.sharpness)
        if (adjusted !== out && out !== src) out.recycle()
        out = adjusted
    }
    if (e.dewarp.curvature > 0.001f) {
        val warped = BookDewarp.warpBitmap(out, e.dewarp)
        if (warped !== out) {
            if (out !== src) out.recycle()
            out = warped
        }
    }
    return out
}

/** Unwarps a 4-corner trapezoid selection into a flat rectangle using `Matrix.setPolyToPoly`. */
private fun applyPerspectiveCrop(src: Bitmap, quad: CropQuad): Bitmap {
    val w = src.width.toFloat()
    val h = src.height.toFloat()
    val (outW, outH) = quad.targetSize(src.width, src.height)
    val srcPts = floatArrayOf(
        quad.tlX * w, quad.tlY * h,
        quad.trX * w, quad.trY * h,
        quad.brX * w, quad.brY * h,
        quad.blX * w, quad.blY * h,
    )
    val dstPts = floatArrayOf(
        0f, 0f,
        outW.toFloat(), 0f,
        outW.toFloat(), outH.toFloat(),
        0f, outH.toFloat(),
    )
    val m = Matrix()
    if (!m.setPolyToPoly(srcPts, 0, dstPts, 0, 4)) return src
    val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.drawColor(Color.WHITE)
    canvas.drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
    return out
}

/** Applies brightness (-100..100), contrast (0.5..2.0) and optional 3×3 unsharp sharpness (0..1). */
private fun applyManualAdjustments(src: Bitmap, brightness: Float, contrast: Float, sharpness: Float): Bitmap {
    var cur = src
    if (kotlin.math.abs(brightness) > 0.5f || kotlin.math.abs(contrast - 1f) > 0.01f) {
        val out = Bitmap.createBitmap(cur.width, cur.height, Bitmap.Config.ARGB_8888)
        val c = contrast.coerceIn(0.5f, 2f)
        val t = (128f * (1f - c)) + brightness.coerceIn(-100f, 100f)
        val cm = ColorMatrix(floatArrayOf(
            c, 0f, 0f, 0f, t,
            0f, c, 0f, 0f, t,
            0f, 0f, c, 0f, t,
            0f, 0f, 0f, 1f, 0f,
        ))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(cm)
        }
        Canvas(out).drawBitmap(cur, 0f, 0f, paint)
        cur = out
    }
    if (sharpness > 0.02f) {
        val k = sharpness.coerceIn(0f, 1f) * 0.8f
        val w = cur.width
        val h = cur.height
        val px = IntArray(w * h)
        val dst = IntArray(w * h)
        cur.getPixels(px, 0, w, 0, 0, w, h)
        System.arraycopy(px, 0, dst, 0, px.size)
        val centerWeight = 1f + 4f * k
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val i = row + x
                val c = px[i]
                val l = px[i - 1]
                val r = px[i + 1]
                val u = px[i - w]
                val d = px[i + w]
                val rr = (((c shr 16) and 0xFF) * centerWeight - (((l shr 16) and 0xFF) + ((r shr 16) and 0xFF) + ((u shr 16) and 0xFF) + ((d shr 16) and 0xFF)) * k).roundToInt().coerceIn(0, 255)
                val gg = (((c shr 8) and 0xFF) * centerWeight - (((l shr 8) and 0xFF) + ((r shr 8) and 0xFF) + ((u shr 8) and 0xFF) + ((d shr 8) and 0xFF)) * k).roundToInt().coerceIn(0, 255)
                val bb = ((c and 0xFF) * centerWeight - ((l and 0xFF) + (r and 0xFF) + (u and 0xFF) + (d and 0xFF)) * k).roundToInt().coerceIn(0, 255)
                dst[i] = (c and 0xFF000000.toInt()) or (rr shl 16) or (gg shl 8) or bb
            }
        }
        val sharpened = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        sharpened.setPixels(dst, 0, w, 0, 0, w, h)
        if (cur !== src) cur.recycle()
        cur = sharpened
    }
    return cur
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
    var autoCropping by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }
    var hasOriginal by remember(scan.file.path) { mutableStateOf(store.hasOriginal(scan)) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var cropZoom by remember { mutableFloatStateOf(1f) }
    var cropPan by remember { mutableStateOf(Offset.Zero) }
    var previewSize by remember { mutableStateOf(IntSize.Zero) }
    val ai = remember { AiUpscaler(ctx) }
    DisposableEffect(Unit) { onDispose { ai.close() } }
    val edit = edits[page] ?: PageEdit()
    LaunchedEffect(page) { cropZoom = 1f; cropPan = Offset.Zero }

    LaunchedEffect(scan.file.path, reloadTick) {
        pageCount = withContext(Dispatchers.IO) { runCatching { withRenderer(scan.file) { it.pageCount } }.getOrDefault(0) }
    }
    LaunchedEffect(scan.file.path, page, pageCount, reloadTick) {
        if (pageCount == 0) return@LaunchedEffect
        raw = withContext(Dispatchers.IO) {
            runCatching { withRenderer(scan.file) { r -> renderPage(r, page.coerceIn(0, r.pageCount - 1), VIEW_DPI) } }.getOrNull()
        }
    }
    // Rotation, clean-up, dewarp, and manual sliders render off the main thread with a tiny debounce so sliders stay 60fps.
    var shown by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(raw, edit.rotate, edit.enhance, edit.dewarp, edit.brightness, edit.contrast, edit.sharpness) {
        val src = raw ?: run { shown = null; return@LaunchedEffect }
        if (shown != null) kotlinx.coroutines.delay(30)
        val previewEdit = PageEdit(
            crop = RectF(0f, 0f, 1f, 1f),
            rotate = edit.rotate,
            enhance = edit.enhance,
            dewarp = edit.dewarp,
            brightness = edit.brightness,
            contrast = edit.contrast,
            sharpness = edit.sharpness,
        )
        shown = withContext(Dispatchers.Default) { applyEdit(src, previewEdit) }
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
        val imgBmp = remember(img) { img?.asImageBitmap() }
        if (img != null && imgBmp != null) {
            Box(
                Modifier.fillMaxWidth()
                    .aspectRatio(img.width.toFloat() / img.height)
                    .clipToBounds()
                    .onSizeChanged { previewSize = it },
            ) {
                Image(
                    imgBmp,
                    null,
                    Modifier.fillMaxSize().graphicsLayer(
                        scaleX = cropZoom,
                        scaleY = cropZoom,
                        translationX = cropPan.x,
                        translationY = cropPan.y,
                    ),
                    contentScale = ContentScale.Fit,
                )
                val onTransform: (Float, Offset) -> Unit = { z, p ->
                    val cz = z.coerceIn(1f, 5f)
                    cropZoom = cz
                    cropPan = clampCropPan(p, cz, previewSize)
                }
                if (edit.perspectiveMode) {
                    QuadCropBox(
                        quad = edit.quad,
                        imageBitmap = imgBmp,
                        zoom = cropZoom,
                        pan = cropPan,
                        enabled = !saving,
                        onTransform = onTransform,
                        onChange = { q -> edits[page] = edit.copy(quad = q) },
                        onCommit = { before -> undo.add(page to edit.copy(quad = before)); redo.clear() },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    CropBox(
                        crop = edit.crop,
                        imageBitmap = imgBmp,
                        zoom = cropZoom,
                        pan = cropPan,
                        enabled = !saving,
                        onTransform = onTransform,
                        onChange = { c -> edits[page] = edit.copy(crop = RectF(c)) },
                        onCommit = { before -> undo.add(page to edit.copy(crop = RectF(before))); redo.clear() },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val zoomOutDesc = stringResource(R.string.zoom_out)
                val zoomInDesc = stringResource(R.string.zoom_in)
                val zoomResetDesc = stringResource(R.string.zoom_reset)
                OutlinedButton(
                    enabled = !saving && cropZoom > 1.01f,
                    onClick = {
                        val next = (cropZoom - 0.5f).coerceAtLeast(1f)
                        val scale = next / cropZoom
                        cropZoom = next
                        cropPan = clampCropPan(cropPan * scale, next, previewSize)
                    },
                    modifier = Modifier.testTag("zoom_out").semantics { contentDescription = zoomOutDesc },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                ) { Text("−") }
                TextButton(
                    enabled = !saving,
                    onClick = {
                        if (cropZoom > 1.01f) {
                            cropZoom = 1f
                            cropPan = Offset.Zero
                        } else {
                            cropZoom = 2.5f
                            cropPan = Offset.Zero
                        }
                    },
                    modifier = Modifier.testTag("zoom_reset").semantics { contentDescription = zoomResetDesc },
                ) { Text("${"%.1f".format(cropZoom)}×") }
                OutlinedButton(
                    enabled = !saving && cropZoom < 4.99f,
                    onClick = {
                        val next = (cropZoom + 0.5f).coerceAtMost(5f)
                        val scale = next / cropZoom
                        cropZoom = next
                        cropPan = clampCropPan(cropPan * scale, next, previewSize)
                    },
                    modifier = Modifier.testTag("zoom_in").semantics { contentDescription = zoomInDesc },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                ) { Text("+") }
            }
            Text(
                stringResource(R.string.zoom_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else CircularProgressIndicator()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(if (edit.perspectiveMode) R.string.perspective_hint else R.string.edit_hint),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { showHelp = true }, enabled = !saving, modifier = Modifier.testTag("edit_help")) {
                Text(stringResource(R.string.edit_help_title))
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = !edit.perspectiveMode,
                onClick = { change(edit.copyOf().copy(perspectiveMode = false)) },
                label = { Text(stringResource(R.string.crop_mode_rect)) },
                enabled = !saving,
            )
            FilterChip(
                selected = edit.perspectiveMode,
                onClick = { change(edit.copyOf().copy(perspectiveMode = true)) },
                label = { Text(stringResource(R.string.crop_mode_quad)) },
                enabled = !saving,
            )
            OutlinedButton(
                enabled = raw != null && !saving && !autoCropping,
                onClick = {
                    val src = raw ?: return@OutlinedButton
                    val targetPage = page
                    val isQuad = edit.perspectiveMode
                    autoCropping = true
                    scope.launch {
                        if (isQuad) {
                            val quad = withContext(Dispatchers.Default) {
                                runCatching {
                                    val px = IntArray(src.width * src.height)
                                    src.getPixels(px, 0, src.width, 0, 0, src.width, src.height)
                                    DocumentCleaner.detectQuad(px, src.width, src.height)
                                }.getOrNull()
                            }
                            autoCropping = false
                            if (page != targetPage || raw !== src) return@launch
                            if (quad == null) {
                                Toast.makeText(ctx, R.string.auto_crop_none, Toast.LENGTH_SHORT).show()
                            } else {
                                val before = edits[targetPage] ?: PageEdit()
                                undo.add(targetPage to before.copyOf())
                                redo.clear()
                                edits[targetPage] = before.copy(
                                    quad = CropQuad(quad[0], quad[1], quad[2], quad[3], quad[4], quad[5], quad[6], quad[7]),
                                )
                            }
                        } else {
                            val box = withContext(Dispatchers.Default) {
                                runCatching {
                                    val px = IntArray(src.width * src.height)
                                    src.getPixels(px, 0, src.width, 0, 0, src.width, src.height)
                                    DocumentCleaner.autoCrop(px, src.width, src.height)
                                }.getOrNull()
                            }
                            autoCropping = false
                            if (page != targetPage || raw !== src) return@launch
                            if (box == null) {
                                Toast.makeText(ctx, R.string.auto_crop_none, Toast.LENGTH_SHORT).show()
                            } else {
                                val before = edits[targetPage] ?: PageEdit()
                                undo.add(targetPage to before.copyOf())
                                redo.clear()
                                edits[targetPage] = before.copy(
                                    crop = RectF(
                                        box[0].toFloat() / src.width,
                                        box[1].toFloat() / src.height,
                                        box[2].toFloat() / src.width,
                                        box[3].toFloat() / src.height,
                                    ),
                                )
                            }
                        }
                    }
                },
                modifier = Modifier.testTag("auto_crop"),
            ) { Text(stringResource(R.string.auto_crop)) }
            if (edit.perspectiveMode && !edit.quad.isFull) TextButton(
                enabled = !saving,
                onClick = { change(edit.copyOf().copy(quad = CropQuad())) },
            ) { Text(stringResource(R.string.reset_adjust)) }
        }
        // Accessible alternative to the drag-only crop handles.
        if (!edit.perspectiveMode) {
            CropSliders(edit.crop, enabled = !saving) { c -> edits[page] = edit.copy(crop = c) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.adjust_label), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            if (edit.hasManualAdjust) TextButton(
                enabled = !saving,
                onClick = { change(edit.copyOf().copy(brightness = 0f, contrast = 1f, sharpness = 0f)) },
            ) { Text(stringResource(R.string.reset_adjust)) }
        }
        RawSlider(stringResource(R.string.adjust_brightness), edit.brightness, -100f, 100f, "${edit.brightness.roundToInt()}", !saving) { v ->
            edits[page] = edit.copy(brightness = v)
        }
        RawSlider(stringResource(R.string.adjust_contrast), edit.contrast, 0.5f, 2.0f, "${(edit.contrast * 100).roundToInt()}%", !saving) { v ->
            edits[page] = edit.copy(contrast = v)
        }
        RawSlider(stringResource(R.string.adjust_sharpness), edit.sharpness, 0f, 1f, "${(edit.sharpness * 100).roundToInt()}%", !saving) { v ->
            edits[page] = edit.copy(sharpness = v)
        }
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
        else Text(stringResource(edit.enhance.helpRes()), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (hasOriginal) OutlinedButton(
            enabled = !saving,
            modifier = Modifier.fillMaxWidth().testTag("restore_original"),
            onClick = {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { store.restoreOriginal(scan) }
                    if (ok) {
                        edits.clear()
                        undo.clear()
                        redo.clear()
                        hasOriginal = false
                        reloadTick++
                        Toast.makeText(ctx, R.string.restored_original, Toast.LENGTH_SHORT).show()
                    }
                }
            },
        ) { Text(stringResource(R.string.restore_original)) }
        if (pageCount > 1) OutlinedButton(
            enabled = !saving,
            modifier = Modifier.fillMaxWidth().testTag("apply_all_pages"),
            onClick = {
                for (p in 0 until pageCount) {
                    val existing = edits[p] ?: PageEdit()
                    edits[p] = existing.copy(
                        enhance = edit.enhance,
                        brightness = edit.brightness,
                        contrast = edit.contrast,
                        sharpness = edit.sharpness,
                        dewarp = edit.dewarp,
                    )
                }
                Toast.makeText(ctx, R.string.edit_applied_all, Toast.LENGTH_SHORT).show()
            },
        ) { Text(stringResource(R.string.edit_apply_all)) }
        if (showHelp) AlertDialog(
            onDismissRequest = { showHelp = false },
            title = { Text(stringResource(R.string.edit_help_title)) },
            text = { Text(stringResource(R.string.edit_help_body)) },
            confirmButton = { TextButton(onClick = { showHelp = false }) { Text(stringResource(R.string.guide_close)) } },
        )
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

private fun clampCropPan(pan: Offset, zoom: Float, size: IntSize): Offset {
    if (zoom <= 1f || size.width == 0 || size.height == 0) return Offset.Zero
    val maxX = size.width * (zoom - 1f) * 0.5f
    val maxY = size.height * (zoom - 1f) * 0.5f
    return Offset(pan.x.coerceIn(-maxX, maxX), pan.y.coerceIn(-maxY, maxY))
}

private fun normToScreen(nx: Float, ny: Float, w: Float, h: Float, zoom: Float, pan: Offset): Offset =
    Offset((nx - 0.5f) * w * zoom + w * 0.5f + pan.x, (ny - 0.5f) * h * zoom + h * 0.5f + pan.y)

/** CamScanner-style corner magnifier shown in the opposite top corner while dragging a handle. */
private fun DrawScope.drawMagnifierLoupe(imageBitmap: ImageBitmap, nx: Float, ny: Float) {
    val radius = 52.dp.toPx()
    val margin = 12.dp.toPx()
    val cx = if (nx >= 0.5f) margin + radius else size.width - margin - radius
    val cy = margin + radius
    val diameter = radius * 2f

    val imgW = imageBitmap.width
    val imgH = imageBitmap.height
    val srcSide = (min(imgW, imgH) / 4f).roundToInt().coerceIn(32, min(imgW, imgH).coerceAtLeast(32))
    val half = srcSide / 2
    val sx = (nx * imgW).roundToInt() - half
    val sy = (ny * imgH).roundToInt() - half
    val clampedX = sx.coerceIn(0, (imgW - srcSide).coerceAtLeast(0))
    val clampedY = sy.coerceIn(0, (imgH - srcSide).coerceAtLeast(0))
    val actualW = min(srcSide, imgW - clampedX).coerceAtLeast(1)
    val actualH = min(srcSide, imgH - clampedY).coerceAtLeast(1)

    val circle = Path().apply {
        addOval(Rect(cx - radius, cy - radius, cx + radius, cy + radius))
    }
    clipPath(circle) {
        drawRect(UiColor.Black, Offset(cx - radius, cy - radius), Size(diameter, diameter))
        drawImage(
            image = imageBitmap,
            srcOffset = IntOffset(clampedX, clampedY),
            srcSize = IntSize(actualW, actualH),
            dstOffset = IntOffset((cx - radius).roundToInt(), (cy - radius).roundToInt()),
            dstSize = IntSize(diameter.roundToInt(), diameter.roundToInt()),
        )
    }
    val ch = 12.dp.toPx()
    drawLine(UiColor.Cyan, Offset(cx - ch, cy), Offset(cx + ch, cy), strokeWidth = 2.5f)
    drawLine(UiColor.Cyan, Offset(cx, cy - ch), Offset(cx, cy + ch), strokeWidth = 2.5f)
    drawCircle(UiColor.White, radius, Offset(cx, cy), style = Stroke(4f))
    drawCircle(UiColor.Black, radius + 2f, Offset(cx, cy), style = Stroke(2f))
}

private fun cornersOf(r: RectF) = listOf(Offset(r.left, r.top), Offset(r.right, r.top), Offset(r.left, r.bottom), Offset(r.right, r.bottom))

/**
 * The dimmed area outside [crop] plus its four draggable corner handles, with unified pinch-to-zoom,
 * one-finger pan when zoomed, constant-size screen-space handles, and a magnifier loupe while dragging.
 */
@Composable
private fun CropBox(
    crop: RectF,
    imageBitmap: ImageBitmap,
    zoom: Float,
    pan: Offset,
    enabled: Boolean,
    onTransform: (Float, Offset) -> Unit,
    onChange: (RectF) -> Unit,
    onCommit: (RectF) -> Unit,
    modifier: Modifier,
) {
    var box by remember { mutableStateOf(IntSize.Zero) }
    var active by remember { mutableIntStateOf(-1) }
    var before by remember { mutableStateOf(RectF(0f, 0f, 1f, 1f)) }
    val current by rememberUpdatedState(crop)
    val currentZoom by rememberUpdatedState(zoom)
    val currentPan by rememberUpdatedState(pan)
    val currentOnTransform by rememberUpdatedState(onTransform)
    val cropDesc = stringResource(R.string.crop_box_desc)
    Canvas(modifier.onSizeChanged { box = it }
        .semantics { contentDescription = cropDesc }
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            val hitPx = 44.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (box.width <= 0 || box.height <= 0) return@awaitEachGesture
                val screenCorners = cornersOf(current).map {
                    normToScreen(it.x, it.y, box.width.toFloat(), box.height.toFloat(), currentZoom, currentPan)
                }
                val nearest = screenCorners.indices.minByOrNull { (screenCorners[it] - down.position).getDistance() } ?: 0
                active = if ((screenCorners[nearest] - down.position).getDistance() <= hitPx) nearest else -1
                before = RectF(current)
                var committed = active >= 0
                do {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.size >= 2) {
                        active = -1
                        committed = false
                        val zChange = event.calculateZoom()
                        val pChange = event.calculatePan()
                        val prevZ = currentZoom
                        val nextZ = (prevZ * zChange).coerceIn(1f, 5f)
                        val nextP = if (nextZ <= 1f) Offset.Zero else (currentPan * (nextZ / prevZ) + pChange)
                        currentOnTransform(nextZ, nextP)
                        event.changes.forEach { it.consume() }
                    } else if (pressed.size == 1) {
                        val ch = pressed[0]
                        val delta = ch.positionChange()
                        if (active >= 0) {
                            ch.consume()
                            val dx = delta.x / (box.width * currentZoom)
                            val dy = delta.y / (box.height * currentZoom)
                            val c = RectF(current)
                            val minSize = 0.1f
                            when (active) {
                                0 -> { c.left = (c.left + dx).coerceIn(0f, c.right - minSize); c.top = (c.top + dy).coerceIn(0f, c.bottom - minSize) }
                                1 -> { c.right = (c.right + dx).coerceIn(c.left + minSize, 1f); c.top = (c.top + dy).coerceIn(0f, c.bottom - minSize) }
                                2 -> { c.left = (c.left + dx).coerceIn(0f, c.right - minSize); c.bottom = (c.bottom + dy).coerceIn(c.top + minSize, 1f) }
                                else -> { c.right = (c.right + dx).coerceIn(c.left + minSize, 1f); c.bottom = (c.bottom + dy).coerceIn(c.top + minSize, 1f) }
                            }
                            onChange(c)
                        } else if (currentZoom > 1.01f && delta != Offset.Zero) {
                            ch.consume()
                            currentOnTransform(currentZoom, currentPan + delta)
                        }
                    }
                } while (pressed.isNotEmpty())
                if (committed && active >= 0) onCommit(before)
                active = -1
            }
        }) {
        val tl = normToScreen(crop.left, crop.top, size.width, size.height, zoom, pan)
        val br = normToScreen(crop.right, crop.bottom, size.width, size.height, zoom, pan)
        val l = tl.x; val t = tl.y; val r = br.x; val b = br.y
        val dim = UiColor.Black.copy(alpha = 0.5f)
        drawRect(dim, Offset.Zero, Size(size.width, t.coerceAtLeast(0f)))
        drawRect(dim, Offset(0f, b), Size(size.width, (size.height - b).coerceAtLeast(0f)))
        drawRect(dim, Offset(0f, t), Size(l.coerceAtLeast(0f), (b - t).coerceAtLeast(0f)))
        drawRect(dim, Offset(r, t), Size((size.width - r).coerceAtLeast(0f), (b - t).coerceAtLeast(0f)))
        drawRect(UiColor.White, Offset(l, t), Size((r - l).coerceAtLeast(0f), (b - t).coerceAtLeast(0f)), style = Stroke(2.5f))
        cornersOf(crop).forEach { c ->
            val o = normToScreen(c.x, c.y, size.width, size.height, zoom, pan)
            drawCircle(UiColor.White, 11f, o)
            drawCircle(UiColor.Black, 11f, o, style = Stroke(2.5f))
        }
        if (active >= 0) {
            val pt = cornersOf(crop)[active]
            drawMagnifierLoupe(imageBitmap, pt.x, pt.y)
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

@Composable
private fun RawSlider(label: String, value: Float, min: Float, max: Float, display: String, enabled: Boolean, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.width(72.dp), style = MaterialTheme.typography.bodySmall)
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = min..max,
            enabled = enabled,
            modifier = Modifier.weight(1f),
        )
        Text(display, Modifier.width(44.dp), style = MaterialTheme.typography.labelSmall)
    }
}

/** Interactive 4-corner perspective crop overlay with pinch-to-zoom, pan, and magnifier loupe. */
@Composable
private fun QuadCropBox(
    quad: CropQuad,
    imageBitmap: ImageBitmap,
    zoom: Float,
    pan: Offset,
    enabled: Boolean,
    onTransform: (Float, Offset) -> Unit,
    onChange: (CropQuad) -> Unit,
    onCommit: (CropQuad) -> Unit,
    modifier: Modifier,
) {
    var box by remember { mutableStateOf(IntSize.Zero) }
    var active by remember { mutableIntStateOf(-1) }
    var before by remember { mutableStateOf(CropQuad()) }
    val current by rememberUpdatedState(quad)
    val currentZoom by rememberUpdatedState(zoom)
    val currentPan by rememberUpdatedState(pan)
    val currentOnTransform by rememberUpdatedState(onTransform)
    val desc = stringResource(R.string.perspective_hint)
    Canvas(modifier.onSizeChanged { box = it }
        .semantics { contentDescription = desc }
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            val hitPx = 44.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (box.width <= 0 || box.height <= 0) return@awaitEachGesture
                val screenPts = current.points().map {
                    normToScreen(it.first, it.second, box.width.toFloat(), box.height.toFloat(), currentZoom, currentPan)
                }
                val nearest = screenPts.indices.minByOrNull { (screenPts[it] - down.position).getDistance() } ?: 0
                active = if ((screenPts[nearest] - down.position).getDistance() <= hitPx) nearest else -1
                before = current
                var committed = active >= 0
                do {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.size >= 2) {
                        active = -1
                        committed = false
                        val zChange = event.calculateZoom()
                        val pChange = event.calculatePan()
                        val prevZ = currentZoom
                        val nextZ = (prevZ * zChange).coerceIn(1f, 5f)
                        val nextP = if (nextZ <= 1f) Offset.Zero else (currentPan * (nextZ / prevZ) + pChange)
                        currentOnTransform(nextZ, nextP)
                        event.changes.forEach { it.consume() }
                    } else if (pressed.size == 1) {
                        val ch = pressed[0]
                        val delta = ch.positionChange()
                        if (active >= 0) {
                            ch.consume()
                            val pts = current.points()
                            val (px, py) = pts[active]
                            val nx = px + delta.x / (box.width * currentZoom)
                            val ny = py + delta.y / (box.height * currentZoom)
                            onChange(current.withPoint(active, nx, ny))
                        } else if (currentZoom > 1.01f && delta != Offset.Zero) {
                            ch.consume()
                            currentOnTransform(currentZoom, currentPan + delta)
                        }
                    }
                } while (pressed.isNotEmpty())
                if (committed && active >= 0) onCommit(before)
                active = -1
            }
        }) {
        val pts = quad.points().map { normToScreen(it.first, it.second, size.width, size.height, zoom, pan) }
        val path = Path().apply {
            moveTo(pts[0].x, pts[0].y)
            lineTo(pts[1].x, pts[1].y)
            lineTo(pts[2].x, pts[2].y)
            lineTo(pts[3].x, pts[3].y)
            close()
        }
        drawPath(path, UiColor.Cyan.copy(alpha = 0.14f))
        drawPath(path, UiColor.Cyan, style = Stroke(3f))
        pts.forEach { o ->
            drawCircle(UiColor.White, 12f, o)
            drawCircle(UiColor.Black, 12f, o, style = Stroke(2.5f))
        }
        if (active >= 0) {
            val (nx, ny) = quad.points()[active]
            drawMagnifierLoupe(imageBitmap, nx, ny)
        }
    }
}

/** Short on-screen explanation of the selected clean-up filter (shown under the filter chips). */
private fun Enhance.helpRes(): Int = when (this) {
    Enhance.ORIGINAL -> R.string.filter_note_original
    Enhance.CLEAN -> R.string.filter_note_clean
    Enhance.MAGIC -> R.string.filter_note_magic
    Enhance.FADED -> R.string.filter_note_faded
    Enhance.GRAY -> R.string.filter_note_gray
    Enhance.B_W -> R.string.filter_note_bw
    Enhance.AI -> R.string.edit_ai_note
}
