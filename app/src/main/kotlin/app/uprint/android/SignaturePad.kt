package app.uprint.android

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlin.math.roundToInt

private data class PadStroke(val points: List<Offset>, val color: Color)

/**
 * Draw a signature with a finger, pick black/blue ink, clear it and save it as a transparent PNG.
 * The drawing itself is pointer-based; every button is a normal 48dp control with a label.
 */
@Composable
fun SignaturePadDialog(onDismiss: () -> Unit, onSave: (Bitmap) -> Unit) {
    val density = LocalDensity.current
    val strokeWidthPx = with(density) { 3.dp.toPx() }
    val strokes = remember { mutableStateListOf<PadStroke>() }
    var color by remember { mutableStateOf(Color.Black) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val padDesc = stringResource(R.string.signature_pad_desc)

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.signature_new), style = MaterialTheme.typography.titleLarge)
                Canvas(
                    Modifier.fillMaxWidth().height(220.dp)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
                        .background(Color.White, MaterialTheme.shapes.medium)
                        .onSizeChanged { size = it }
                        .semantics { contentDescription = padDesc }
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { pos -> strokes.add(PadStroke(listOf(pos), color)) },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val last = strokes.lastOrNull() ?: return@detectDragGestures
                                    strokes[strokes.lastIndex] = last.copy(points = last.points + change.position)
                                },
                            )
                        },
                ) {
                    strokes.forEach { s ->
                        val path = Path().apply {
                            if (s.points.isNotEmpty()) {
                                moveTo(s.points.first().x, s.points.first().y)
                                s.points.drop(1).forEach { lineTo(it.x, it.y) }
                            }
                        }
                        drawPath(path, s.color, style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(color == Color.Black, { color = Color.Black }, { Text(stringResource(R.string.signature_black)) })
                    FilterChip(color == Color.Blue, { color = Color.Blue }, { Text(stringResource(R.string.signature_blue)) })
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { strokes.clear() }, enabled = strokes.isNotEmpty()) {
                        Text(stringResource(R.string.signature_clear))
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                    Button(
                        enabled = strokes.isNotEmpty() && size.width > 0,
                        onClick = { onSave(renderPad(strokes, size.width, size.height, strokeWidthPx)) },
                    ) { Text(stringResource(R.string.save)) }
                }
            }
        }
    }
}

/** Renders strokes on a transparent bitmap, trimmed to the ink bounds so placement is tight. */
private fun renderPad(strokes: List<PadStroke>, w: Int, h: Int, strokeWidth: Float): Bitmap {
    val points = strokes.flatMap { it.points }
    val pad = strokeWidth * 2
    val left = (points.minOf { it.x } - pad).coerceAtLeast(0f)
    val top = (points.minOf { it.y } - pad).coerceAtLeast(0f)
    val right = (points.maxOf { it.x } + pad).coerceAtMost(w.toFloat())
    val bottom = (points.maxOf { it.y } + pad).coerceAtMost(h.toFloat())
    val bmp = Bitmap.createBitmap(
        (right - left).roundToInt().coerceAtLeast(1),
        (bottom - top).roundToInt().coerceAtLeast(1),
        Bitmap.Config.ARGB_8888,
    )
    val canvas = android.graphics.Canvas(bmp)
    canvas.translate(-left, -top)
    val paint = Paint().apply {
        isAntiAlias = true
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        this.strokeWidth = strokeWidth
    }
    strokes.forEach { s ->
        if (s.points.size < 2) return@forEach
        paint.color = s.color.toArgb()
        val path = android.graphics.Path().apply {
            moveTo(s.points.first().x, s.points.first().y)
            s.points.drop(1).forEach { lineTo(it.x, it.y) }
        }
        canvas.drawPath(path, paint)
    }
    return bmp
}
