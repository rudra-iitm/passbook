package app.passbook.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Two small choosers as a screen reader meets them: a category's mark and colour, and the tax year. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h2000dp-xhdpi", application = android.app.Application::class)
class ChooserSemanticsTest {
    @get:Rule val page = createComposeRule()

    private fun show(content: @Composable () -> Unit) = page.setContent { PassbookTheme(dark = true) { Column(Modifier.testTag("page")) { content() } } }
    private fun heard(): List<String> = Heard.all(page.onNodeWithTag("page", useUnmergedTree = true).fetchSemanticsNode())

    @Test fun `a mark and a colour are said as what they show`() {
        show { LookChooser(null, null, {}, {}, fallbackGlyph = Glyph.Tag, fallbackName = "Office travel") }
        val heard = heard()
        // The headings of the two groups, then each choice by a plain name.
        assertTrue("$heard", heard.containsAll(listOf("Mark", "Tag, the usual mark", "House", "Shop", "Card", "Document", "Picture", "Box", "Colour", "Default", "Indigo", "Amber", "Blue")))
        // Never the name a mark has in the code, nor a colour's place in a list.
        assertTrue("$heard", heard.none { it == "CardIcon" || it == "Doc" || it == "Home" || it == "Store" || it.startsWith("Colour ") })
        // Nothing chosen yet: the category's own mark and the default colour are the ones selected.
        page.onNodeWithContentDescription("Tag, the usual mark").assertIsSelected()
    }

    @Test fun `a tax year chip is short to read and says its months`() {
        show { TaxYearChoice(thisYear = 2026, year = 2026, onPick = {}) }
        // Two stops, one a year. The months written under the chips are drawn only, since the chip chosen has said them.
        assertEquals(listOf("April 2026 to March 2027", "April 2025 to March 2026"), heard())
        page.onNodeWithText("2026-27", useUnmergedTree = true).assertExists()
        page.onNodeWithText("2025-26", useUnmergedTree = true).assertExists()
    }
}
