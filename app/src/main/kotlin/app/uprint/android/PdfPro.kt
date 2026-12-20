package app.uprint.android

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import java.io.File

/** PDF operations that work on the page objects directly (lossless, no re-rendering). */
internal object PdfPro {
    /** Rotates one page by [degrees]; text stays text. Rewrites the file atomically. */
    fun rotatePage(ctx: Context, file: File, pageIndex: Int, degrees: Int = 90) {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        val tmp = File(file.parentFile, file.name + ".rot")
        try {
            PDDocument.load(file).use { doc ->
                if (pageIndex !in 0 until doc.numberOfPages) return
                val page = doc.getPage(pageIndex)
                page.rotation = (((page.rotation + degrees) % 360) + 360) % 360
                doc.save(tmp)
            }
            if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    /** Writes an encrypted copy that needs [password] to open (AES, 128-bit). */
    fun protect(ctx: Context, source: File, password: String, out: File) {
        require(password.isNotBlank()) { "Password is empty" }
        PDFBoxResourceLoader.init(ctx.applicationContext)
        PDDocument.load(source).use { doc ->
            val permission = AccessPermission().apply {
                setCanPrint(true)
                setCanExtractContent(true)
                setCanModify(false)
                setCanModifyAnnotations(false)
                setCanFillInForm(false)
                setCanAssembleDocument(false)
            }
            val policy = StandardProtectionPolicy(password, password, permission).apply { encryptionKeyLength = 128 }
            doc.protect(policy)
            doc.save(out)
        }
    }
}
