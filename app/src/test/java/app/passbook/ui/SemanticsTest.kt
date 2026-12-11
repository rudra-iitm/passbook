package app.passbook.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What a screen reader is given by the app's shared building blocks: a row is one stop and one sentence, a switch row is one
 * control, an icon button has a name, money is said as an amount, and the tab bar says where you are. Drawn on the JVM; what is
 * heard is worked out from the tree ([Heard]). Every name and number is made up.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi", application = android.app.Application::class)
class SemanticsTest {
    @get:Rule val page = createComposeRule()

    private fun show(content: @Composable () -> Unit) = page.setContent { PassbookTheme(dark = true) { Column(Modifier.testTag("page").width(360.dp)) { content() } } }
    private fun stops(): List<SemanticsNode> = Heard.stops(page.onNodeWithTag("page", useUnmergedTree = true).fetchSemanticsNode())
    private fun heard(): List<String> = stops().map(Heard::at)
    private fun SemanticsNode.role(): Role? = config.getOrNull(SemanticsProperties.Role)

    // ---- Rows ----

    @Test fun `a row that states a fact is one stop, said as one sentence with its figure in words`() {
        show { Card(padded = false) { ValueRow("Corner Depot", "3 payments · Kaveri ··4821", leading = { Logo(null, fallback = "Corner Depot") }, trailing = { Amount(-124_000, PbType.rowAmount, showPaise = false) }) } }
        // The initials on its tile are a picture of the name, not a second thing to hear.
        assertEquals(listOf("Corner Depot, 3 payments, Kaveri ending 4821, minus 1,240 rupees"), heard())
    }

    @Test fun `a row that opens something is one button with one action`() {
        var opened = 0
        show { ValueRow("Vikram Nair", "1 payment · ₹2,000", onClick = { opened++ }, leading = { Logo(null, fallback = "Vikram Nair") }, trailing = { Chip("Rent") }) }
        val row = stops().single()
        assertEquals("Vikram Nair, 1 payment, 2,000 rupees, Rent", Heard.at(row))
        assertEquals(Role.Button, row.role())
        page.onNodeWithTag("page").performClick()
        assertEquals(1, opened)
    }

    @Test fun `a list row with nothing to open is still one stop`() {
        show { ListRow("Repeats", caption = "Day 5 of each month") { Amount(79_900, PbType.figure, showPaise = false) } }
        assertEquals(listOf("Repeats, Day 5 of each month, 799 rupees"), heard())
    }

    @Test fun `a button in a row keeps its own stop beside the row's`() {
        show { ValueRow("Vikram Nair", "₹500 of ₹2,000 · 4 Dec", trailing = { QuietButton("Paid back", {}, Modifier.named("Mark Vikram Nair as paid back")) }) }
        assertEquals(listOf("Vikram Nair, 500 rupees of 2,000 rupees, 4 Dec", "Mark Vikram Nair as paid back"), heard())
        page.onNodeWithContentDescription("Mark Vikram Nair as paid back").assertHasClickAction()
    }

    @Test fun `rows inside a card that is one button are read as that button, not as stops of their own`() {
        show {
            Card(onClick = {}) {
                ValueRow("Kaveri Bank", "Account ··4821", trailing = { Amount(12_400_000, PbType.rowAmount, showPaise = false) })
                Field("Statements", "Confirmed to 30 Nov")
            }
        }
        val card = stops().single()
        assertEquals("Kaveri Bank, Account ending 4821, 1,24,000 rupees, Statements, Confirmed to 30 Nov", Heard.at(card))
        assertEquals(Role.Button, card.role())
    }

    @Test fun `a label and its value are read together`() {
        show { Field("Next due", "Tue, 5 Jan 2027", caption = "due in 26 days") }
        assertEquals(listOf("Next due, Tue, 5 Jan 2027, due in 26 days"), heard())
    }

    @Test fun `a detail line is one stop and its copy button says what it copies`() {
        show {
            DetailLine("Account ending", "··4821", copy = "4821", says = "4821")
            DetailAmount("Total due", 1_250_000)
        }
        assertEquals(listOf("Account ending, 4821", "Copy account ending", "Total due, 12,500 rupees"), heard())
    }

    @Test fun `a page's one figure is read with its label`() {
        show { PageHero("Owed to you in all") { Amount(1_250_000, PbType.amountDisplay, showPaise = false) } }
        assertEquals(listOf("Owed to you in all, 12,500 rupees"), heard())
    }

    // ---- The switch row ----

    @Test fun `a switch row is one control that flips from anywhere on it and says whether it is on`() {
        var on by mutableStateOf(false)
        show { ToggleRow("Use for every payment to Corner Depot", on, { on = it }, caption = "3 more like this") }
        val row = stops().single()
        assertEquals("Use for every payment to Corner Depot, 3 more like this", Heard.at(row))
        assertEquals(Role.Switch, row.role())
        assertEquals(ToggleableState.Off, row.config.getOrNull(SemanticsProperties.ToggleableState))
        page.onNodeWithTag("page").performClick()
        assertTrue(on)
        assertEquals(ToggleableState.On, stops().single().config.getOrNull(SemanticsProperties.ToggleableState))
    }

    // ---- Buttons ----

    @Test fun `an icon button has a name, is a button, and is 48dp to the finger whatever its glyph's size`() {
        var pressed = 0
        show { IconAction(Glyph.Close, "Clear search", { pressed++ }, size = 18.dp) }
        assertEquals(listOf("Clear search"), heard())
        assertEquals(Role.Button, stops().single().role())
        page.onNodeWithContentDescription("Clear search").assertHasClickAction().assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp).performClick()
        assertEquals(1, pressed)
    }

    @Test fun `the i beside a figure says what it is about`() {
        show { InfoButton("Balance", listOf("Worked back from the latest statement.")) }
        assertEquals(listOf("About: Balance"), heard())
    }

    // ---- Money and text ----

    @Test fun `a figure is said as an amount, with minus for money out and plus when its sign is drawn`() {
        show {
            Amount(-25_000, PbType.rowAmount, showPaise = false)
            Amount(480_050, PbType.rowAmount, showSign = true)
            Amount(1_250_000, PbType.rowAmount, showPaise = false, suffix = " owed")
        }
        assertEquals(listOf("minus 250 rupees", "plus 4,800 rupees and 50 paise", "12,500 rupees owed"), heard())
    }

    @Test fun `a line of text holding a figure or a masked number is said in words, and plain words are left alone`() {
        show {
            T("−₹250 · Kaveri ··4821", PbType.caption)
            T("Corner Depot", PbType.body)
        }
        val (figure, plain) = stops()
        assertEquals(listOf("minus 250 rupees, Kaveri ending 4821"), figure.config.getOrNull(SemanticsProperties.ContentDescription))
        assertNull(plain.config.getOrNull(SemanticsProperties.ContentDescription))
        assertEquals(listOf("minus 250 rupees, Kaveri ending 4821", "Corner Depot"), heard())
    }

    @Test fun `words the caller gives a line are said in place of the line's own`() {
        show {
            T("₹1.4L", PbType.caption, modifier = Modifier.semantics { contentDescription = "About one lakh forty thousand rupees" })
            T("—", PbType.rowAmount, modifier = Modifier.says("Loading"))
            T("—", PbType.rowAmount)
            T("—", PbType.rowAmount, modifier = Modifier.unspoken())
        }
        assertEquals(listOf("About one lakh forty thousand rupees", "Loading", "Not known"), heard())
    }

    @Test fun `a section title is a heading`() {
        show { Heading("Statements"); T("Three read so far.", PbType.body) }
        val (title, line) = stops()
        assertTrue(title.config.contains(SemanticsProperties.Heading))
        assertFalse(line.config.contains(SemanticsProperties.Heading))
    }

    // ---- Chips ----

    @Test fun `a chosen chip says it is selected, and a label too short to mean anything is said in full`() {
        show {
            Row(Modifier.selectableGroup()) {
                ChoiceChip("M", false, {}, says = "One month")
                ChoiceChip("3M", true, {}, says = "Three months")
                ChoiceChip("Kaveri ··4821", false, {})
            }
            Chip("Groceries", selected = true, onClick = {})
            Chip("Travel", onClick = {})
        }
        assertEquals(listOf("One month", "Three months", "Kaveri ending 4821", "Groceries", "Travel"), heard())
        page.onNodeWithContentDescription("One month").assertIsNotSelected()
        page.onNodeWithContentDescription("Three months").assertIsSelected()
        val (_, _, _, groceries, travel) = stops()
        assertEquals(true, groceries.config.getOrNull(SemanticsProperties.Selected))
        assertNull(travel.config.getOrNull(SemanticsProperties.Selected))
    }

    @Test fun `a chip standing in for a missing value says what it adds, not a plus sign`() {
        show { PromptChip("Who is this?", onClick = {}) }
        assertEquals(listOf("Add: Who is this?"), heard())
        assertEquals(Role.Button, stops().single().role())
    }

    // ---- What changes on its own ----

    @Test fun `a banner is spoken when it arrives, without cutting in, with its figure in words`() {
        show { Banner("Backup saved.", "It holds 142 transactions worth ₹4,29,809.", PillTone.Ok) }
        val banner = stops().single()
        assertEquals("Backup saved. It holds 142 transactions worth 4,29,809 rupees.", Heard.at(banner))
        assertEquals(LiveRegionMode.Polite, banner.config.getOrNull(SemanticsProperties.LiveRegion))
    }

    @Test fun `a button that is working says so`() {
        show { PrimaryButton("Connect Gmail", {}, loading = true) }
        assertEquals("Working", stops().single().config.getOrNull(SemanticsProperties.StateDescription))
    }

    // ---- Pictures ----

    @Test fun `a logo beside its name is drawn and not spoken`() {
        show { Logo(null, fallback = "Corner Depot") }
        assertEquals(emptyList<String>(), heard())
    }

    @Test fun `a logo that stands alone says the name it is given, and never its initials`() {
        show { Logo(null, fallback = "Corner Depot", says = "Corner Depot") }
        assertEquals(listOf("Corner Depot"), heard())
    }

    @Test fun `the bars of each day's net are one stop, told in a sentence from their own figures`() {
        show { DayBars(listOf("1 Dec" to 5_000_000L, "2 Dec" to -240_000L, "3 Dec" to -1_800_000L)) }
        assertEquals(listOf("Each day's net over 3 days: 1 ended ahead, 2 behind. Best 1 Dec, plus 50,000 rupees. Heaviest 3 Dec, minus 18,000 rupees."), heard())
    }

    // ---- Heights that give way to large text ----

    private fun showAt(fontScale: Float, content: @Composable () -> Unit) = page.setContent {
        PassbookTheme(dark = true) { CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) { Column(Modifier.testTag("page").width(360.dp)) { content() } } }
    }

    @Test fun `the main button is 56dp tall while its label fits on one line`() {
        showAt(1f) { PrimaryButton("Connect Gmail", {}, Modifier.testTag("button")) }
        page.onNodeWithTag("button").assertHeightIsEqualTo(56.dp)
    }

    @Test fun `at twice the text size a long label on the main button takes a second line, and the button grows to hold it`() {
        showAt(2f) { PrimaryButton("Read my statements on this phone", {}, Modifier.testTag("button")) }
        page.onNodeWithTag("button").assertHeightIsAtLeast(80.dp)
    }

    @Test fun `a chip with a mark in front is 48dp tall`() {
        showAt(1f) { ChoiceChip("Kaveri Bank", true, {}, Modifier.testTag("chip"), leading = { Logo(null, "Kaveri Bank", 20.dp) }) }
        page.onNodeWithTag("chip").assertHeightIsEqualTo(48.dp)
    }

    // ---- The tab bar ----

    @Test fun `the tab bar says each tab once, as a tab, and which one you are on`() {
        show { BottomBar(Tab.Ledger.route, {}) }
        val tabs = stops()
        assertEquals(Tab.entries.map { it.label }, tabs.map(Heard::at))
        assertTrue(tabs.all { it.role() == Role.Tab })
        assertEquals(Tab.entries.map { it == Tab.Ledger }, tabs.map { it.config.getOrNull(SemanticsProperties.Selected) })
        // The name drawn on the tab you are on is the name the tab already says: it is not there to be read a second time.
        val on = page.onNodeWithContentDescription("Transactions").assertIsSelected().fetchSemanticsNode()
        assertNull(on.config.getOrNull(SemanticsProperties.Text))
    }
}
