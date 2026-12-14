package app.uprint.android

import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** UI-level test of the page editor: the tools are there and undo / redo follow the edits. */
@RunWith(AndroidJUnit4::class)
class EditScanUiTest {
    @get:Rule val rule = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun samplePdf(): File {
        val file = File(context.cacheDir, "edit-ui.pdf")
        val doc = PdfDocument()
        val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        page.canvas.drawColor(Color.WHITE)
        page.canvas.drawRect(40f, 40f, 555f, 802f, Paint().apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 6f })
        doc.finishPage(page)
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
        return file
    }

    @Test fun showsTheToolsAndUndoRedoFollowTheEdits() {
        val file = samplePdf()
        try {
            rule.setContent { EditScanScreen(SavedScan(file, 1), onSaved = {}, onBack = {}) }
            rule.onNodeWithTag("enhance_AI").assertExists()
            rule.onNodeWithTag("save").assertIsNotEnabled()
            rule.onNodeWithTag("rotate_right").performClick()
            rule.onNodeWithTag("save").assertIsEnabled()
            rule.onNodeWithTag("undo").assertIsEnabled().performClick()
            rule.onNodeWithTag("save").assertIsNotEnabled()
            rule.onNodeWithTag("redo").assertIsEnabled().performClick()
            rule.onNodeWithTag("save").assertIsEnabled()
            rule.waitForIdle()
        } finally {
            file.delete()
        }
    }
}
