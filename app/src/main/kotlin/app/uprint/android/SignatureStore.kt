package app.uprint.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/** Reusable signatures, kept as transparent PNGs in private app storage (never uploaded). */
class SignatureStore(private val ctx: Context) {
    val dir: File get() = File(ctx.filesDir, "signatures").apply { mkdirs() }

    /** Newest first. */
    fun list(): List<File> = dir.listFiles { f -> f.isFile && f.extension == "png" }.orEmpty()
        .sortedByDescending { it.lastModified() }

    fun save(bitmap: Bitmap): File {
        val f = File(dir, "signature-${System.currentTimeMillis()}.png")
        f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return f
    }

    fun load(file: File): Bitmap? = runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull()

    fun delete(file: File): Boolean = file.delete()

    /** Short label for the picker: the saved time in the user's locale. */
    fun label(file: File): String =
        java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(file.lastModified()))
}
