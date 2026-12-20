package app.uprint.android

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Pro is disabled today: the paywall must contribute nothing to the UI. */
@RunWith(AndroidJUnit4::class)
class ProSectionDormantTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun paywallRendersNothingWhileProIsDisabled() {
        val title = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.pro_title)
        rule.setContent { AppTheme { ProSection() } }
        rule.onNodeWithText(title).assertDoesNotExist()
    }
}
