package app.uprint.android

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The in-app guide opens and covers all main feature areas, including Magic Color and Faded ink. */
@RunWith(AndroidJUnit4::class)
class GuideUiTest {
    @get:Rule val rule = createComposeRule()
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun guideShowsAllMainSections() {
        rule.setContent { AppTheme(darkTheme = false) { GuideScreen() } }
        for (id in listOf(
            R.string.guide_scan_title,
            R.string.guide_edit_title,
            R.string.guide_magic_title,
            R.string.guide_faded_title,
            R.string.guide_print_title,
            R.string.guide_idcard_title,
            R.string.guide_organize_title,
            R.string.guide_ocr_title,
            R.string.guide_markup_title,
            R.string.guide_printer_title,
            R.string.guide_backup_title,
            R.string.guide_settings_title,
            R.string.guide_tips_title,
        )) {
            rule.onNodeWithText(ctx.getString(id)).assertExists()
        }
    }
}
