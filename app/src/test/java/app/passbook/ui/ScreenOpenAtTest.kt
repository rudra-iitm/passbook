package app.passbook.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A page asked to open at one of its parts. Settings' "Email reader" row leads to a row at the foot of Sources, several screens
 * down; it used to land at the top. The page here is a stand-in as long as that: forty rows, then the part asked for.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi", application = android.app.Application::class)
class ScreenOpenAtTest {
    @get:Rule val page = createComposeRule()

    private fun show(showKey: Any? = null, around: Any? = null) = page.setContent {
        PassbookTheme(dark = true) {
            CompositionLocalProvider(LocalOpenAt provides around) {
                Screen(Color.Black, "Sources", root = false, showKey = showKey) {
                    items(40, key = { "row-$it" }) { BasicText("Row $it", Modifier.fillMaxWidth().height(72.dp)) }
                    item(key = "settings") { BasicText("Email reader", Modifier.fillMaxWidth().height(72.dp)) }
                }
            }
        }
    }
    private fun built(text: String) = page.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @Test fun `asked for nothing, a page opens at its top`() {
        show()
        page.waitForIdle()
        page.onNodeWithText("Row 0").assertIsDisplayed()
        assertTrue("the foot of the page is far below and not built", !built("Email reader"))
    }

    @Test fun `asked for a part, it opens there`() {
        show(showKey = "settings")
        page.waitForIdle()
        page.onNodeWithText("Email reader").assertIsDisplayed()
        assertTrue(!built("Row 0"))
    }

    // Sources takes no such argument of its own, so whoever opens it says so around it.
    @Test fun `the part can be asked for from outside the page`() {
        show(around = "settings")
        page.waitForIdle()
        page.onNodeWithText("Email reader").assertIsDisplayed()
    }

    @Test fun `asked for a part it does not have, it stays at its top`() {
        show(showKey = "no such part")
        page.waitForIdle()
        page.onNodeWithText("Row 0").assertIsDisplayed()
        assertTrue(!built("Email reader"))
    }
}
