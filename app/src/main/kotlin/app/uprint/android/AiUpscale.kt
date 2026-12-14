package app.uprint.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.Log
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executors
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * On-device AI clean-up of a card photo with Real-ESRGAN x4 through Google's LiteRT: it sharpens and enlarges a blurry
 * scan. Runs fully on the phone, nothing is uploaded. The model takes 128x128 tiles, so the photo is cut into
 * overlapping tiles instead of needing one huge tensor, and the result is capped to keep the PDF a sensible size.
 *
 * Model: realesr-general-x4v3 (Real-ESRGAN, BSD-3-Clause), LiteRT build from the litert-community Hugging Face repo.
 */
class AiUpscaler(context: Context) : AutoCloseable {
    private val assets = context.applicationContext.assets
    // Inference runs on one dedicated thread, so a slow model never blocks the UI or the scan saving.
    private val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "id-card-ai").apply { isDaemon = true } }
    private val dispatcher = thread.asCoroutineDispatcher()
    private var interpreter: Interpreter? = null

    private fun load(): Interpreter {
        interpreter?.let { return it }
        Log.i(TAG, "loading $MODEL")
        val bytes = assets.open(MODEL).use { it.readBytes() }
        val buf = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply { put(bytes); rewind() }
        val options = Interpreter.Options().apply { setNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(1, 4)) }
        val i = Interpreter(buf, options)
        Log.i(TAG, "model loaded: input=${i.getInputTensor(0).shape().toList()} output=${i.getOutputTensor(0).shape().toList()}")
        interpreter = i
        return i
    }

    /**
     * Cleans up [src] with the AI model and returns the result (never [src] itself). [onProgress] gets 0..1 while the
     * tiles run. Cancelling the calling coroutine stops it between tiles.
     */
    suspend fun upscale(src: Bitmap, onProgress: (Float) -> Unit = {}): Bitmap = withContext(dispatcher) {
        load()
        val w = src.width
        val h = src.height
        // More input pixels than this only add run time; the model reconstructs detail anyway.
        val workScale = min(1f, WORK_MAX.toFloat() / max(w, h))
        val ww = max(1, (w * workScale).roundToInt())
        val wh = max(1, (h * workScale).roundToInt())
        val work = if (ww == w && wh == h) src else Bitmap.createScaledBitmap(src, ww, wh, true)
        try {
            upscaleWork(work, ww, wh, onProgress)
        } finally {
            if (work !== src) work.recycle()
        }
    }

    private suspend fun upscaleWork(work: Bitmap, ww: Int, wh: Int, onProgress: (Float) -> Unit): Bitmap {
        val interp = interpreter!!
        val px = IntArray(ww * wh)
        work.getPixels(px, 0, ww, 0, 0, ww, wh)
        // The model is x4; the output is capped so a card does not become a huge image in the PDF.
        val outScale = min(4f, OUT_MAX.toFloat() / max(ww, wh))
        val out = Bitmap.createBitmap(max(1, (ww * outScale).roundToInt()), max(1, (wh * outScale).roundToInt()), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        fun positions(size: Int): List<Int> {
            if (size <= TILE) return listOf(0)
            val list = (0..(size - TILE) step STEP).toMutableList()
            if (list.last() != size - TILE) list.add(size - TILE)
            return list
        }
        val xs = positions(ww)
        val ys = positions(wh)
        val total = xs.size * ys.size
        var done = 0
        // Input as a direct ByteBuffer, not a flat FloatArray: for arrays the Java API guesses the shape
        // ([49152], rank 1) and resizes the model's [1,128,128,3] input, which breaks the first convolution.
        val inBuf = ByteBuffer.allocateDirect(TILE * TILE * 3 * 4).order(ByteOrder.nativeOrder())
        val inFloats: FloatBuffer = inBuf.asFloatBuffer()
        // The output is a ByteBuffer too: a flat FloatArray is rejected (the tensor is [1,3,512,512]).
        val outBuf = ByteBuffer.allocateDirect(OUT_PLANE * 3 * 4).order(ByteOrder.nativeOrder())
        val outFloats: FloatBuffer = outBuf.asFloatBuffer()
        Log.i(TAG, "upscale ${ww}x$wh -> ${out.width}x${out.height}, $total tiles")
        for (y0 in ys) for (x0 in xs) {
            coroutineContext.ensureActive()
            val started = System.currentTimeMillis()
            inFloats.rewind()
            for (py in 0 until TILE) {
                val row = min(y0 + py, wh - 1) * ww
                for (pxx in 0 until TILE) {
                    val p = px[row + min(x0 + pxx, ww - 1)]
                    inFloats.put(((p shr 16) and 0xFF) / 255f)
                    inFloats.put(((p shr 8) and 0xFF) / 255f)
                    inFloats.put((p and 0xFF) / 255f)
                }
            }
            // Clear both buffers: the interpreter advances their positions, and the next copy must start at 0.
            inBuf.clear()
            outBuf.clear()
            interp.run(inBuf, outBuf)
            val tilePx = IntArray(OUT_PLANE)
            for (i in 0 until OUT_PLANE) {
                val r = (outFloats.get(i) * 255f).roundToInt().coerceIn(0, 255)
                val g = (outFloats.get(OUT_PLANE + i) * 255f).roundToInt().coerceIn(0, 255)
                val b = (outFloats.get(2 * OUT_PLANE + i) * 255f).roundToInt().coerceIn(0, 255)
                tilePx[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            val tile = Bitmap.createBitmap(OUT_SIDE, OUT_SIDE, Bitmap.Config.ARGB_8888)
            tile.setPixels(tilePx, 0, OUT_SIDE, 0, 0, OUT_SIDE, OUT_SIDE)
            // Edge tiles are padded, so only the part that covers the real photo is drawn.
            val vw = min(TILE, ww - x0)
            val vh = min(TILE, wh - y0)
            val srcRect = Rect(0, 0, (OUT_SIDE * vw / TILE.toFloat()).roundToInt().coerceIn(1, OUT_SIDE),
                (OUT_SIDE * vh / TILE.toFloat()).roundToInt().coerceIn(1, OUT_SIDE))
            canvas.drawBitmap(tile, srcRect, RectF(x0 * outScale, y0 * outScale, (x0 + vw) * outScale, (y0 + vh) * outScale), paint)
            tile.recycle()
            done++
            Log.i(TAG, "tile $done/$total in ${System.currentTimeMillis() - started} ms")
            onProgress(done / total.toFloat())
        }
        return out
    }

    /** Frees the model after any running AI call finishes. */
    override fun close() {
        runCatching { thread.execute { runCatching { interpreter?.close() } } }
        thread.shutdown()
    }

    companion object {
        private const val TAG = "IdCardAI"
        private const val MODEL = "realesr_general_x4v3.tflite"
        private const val TILE = 128
        /** Tile step: 128 - 16 px overlap, so the tile edges blend away. */
        private const val STEP = 112
        private const val OUT_SIDE = 512
        private const val OUT_PLANE = OUT_SIDE * OUT_SIDE
        /** Longest side given to the model; more pixels only cost time. */
        private const val WORK_MAX = 1024
        /** Longest side of the result; about 700 dpi across a real-size card, plenty for printing. */
        private const val OUT_MAX = 2400
    }
}
