package app.passbook.ui

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.passbook.data.MoneyTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.math.BigDecimal
import java.time.LocalDate

/**
 * One fund's page as a screen reader meets it: its titles are headings, every label is read with its value in one stop, the gain
 * and the price chart are said in words, and nothing is left as a rupee sign, a row of dots or a pair of initials. The page is
 * tall enough that nothing is left unbuilt below the fold. The fund, the bank and every figure are made up.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h2400dp-xhdpi", application = android.app.Application::class)
class HoldingPageSemanticsTest {
    @get:Rule val page = createComposeRule()

    private val juniper = "Juniper Flexi Cap Fund Direct Growth"
    private val today: LocalDate = MoneyTime.today()
    private fun noon(day: LocalDate): Long = day.atTime(12, 0).atZone(MoneyTime.zone).toInstant().toEpochMilli()

    // Four prices, in rupees × 10,000: ₹50 three months ago, a dip to ₹48.50, then up to ₹64.25 yesterday.
    private val prices = listOf(TrendPoint(noon(today.minusDays(90)), 500_000), TrendPoint(noon(today.minusDays(60)), 485_000), TrendPoint(noon(today.minusDays(30)), 625_000), TrendPoint(noon(today.minusDays(1)), 642_500))
    private val caption = "From ₹50.0000 to ₹64.2500: the price on each day you bought and the latest from AMFI."

    /** 260 units bought for ₹15,000 and worth ₹16,705; or, not [valued], the same fund before any price has been checked. */
    private fun fund(valued: Boolean = true, yearly: String = "Too early for a yearly return") = HoldingDetail(
        title = "Fund", name = juniper,
        valueLabel = if (valued) "Value" else "Not valued", valueMinor = if (valued) 1_670_500L else null,
        priceLine = if (valued) "NAV ₹64.2500 · 9 Dec" else "Prices have not been checked yet", priceCaution = !valued,
        notice = if (valued) null else HoldingDetail.Notice("Not valued.", "Prices have not been checked yet."),
        units = "260 units", costMinor = 1_500_000L, costNote = "Added up from 3 purchases read from email.",
        gain = if (valued) HoldingDetail.gainOf(170_500, BigDecimal("11.37")) else null, gainNote = if (valued) null else "A gain is shown once the fund has a price.",
        yearly = yearly, yearlyNote = "Shown once the first purchase is a year old.",
        purchases = listOf(
            HoldingDetail.Purchase("J3", "7 Nov 2024", 500_000, "80 units", HoldingDetail.Standing.NoStatement, null, HoldingDetail.Payment(41, "Paid from Tamarind Bank Savings ··3021")),
            HoldingDetail.Purchase("J2", "7 Oct 2024", 500_000, "80 units", HoldingDetail.Standing.NoStatement, null, null),
        ),
        purchasesNote = "2 purchases read from email.",
        facts = listOf(HoldingDetail.Fact("Price from", "AMFI daily NAV"), HoldingDetail.Fact("Units from", "Purchase emails")),
        notes = listOf("Units sold are not subtracted."),
        pricePoints = prices, priceCaption = caption,
    )

    private fun show(d: HoldingDetail, openTxn: (Long) -> Unit = {}) = page.setContent {
        PassbookTheme(dark = true) { val c = LocalPb.current; LazyColumn(Modifier.testTag("page")) { holdingPage(d, c, openTxn) } }
    }
    private fun root(): SemanticsNode = page.onNodeWithTag("page", useUnmergedTree = true).fetchSemanticsNode()
    private fun heard(): List<String> = Heard.all(root())
    private fun headings(): List<String> {
        val out = ArrayList<String>()
        fun walk(n: SemanticsNode) { if (n.config.contains(SemanticsProperties.Heading)) out += Heard.at(n); n.children.forEach(::walk) }
        walk(root())
        return out
    }

    @Test fun `one fund's page is read in whole sentences, each label with its value`() {
        show(fund())
        val said = heard()
        // No rupee sign or row of dots is left for the reader to make sense of, and the mark's initials are not read out.
        assertTrue(said.toString(), said.none { '₹' in it || '·' in it || it == "JF" })
        assertTrue(said.toString(), said.containsAll(listOf(
            juniper, "Value, 16,705 rupees", "NAV 64.2500 rupees, 9 Dec", "Gain of 1,705 rupees, 11.37 percent, on what went in",
            "What you hold", "Units, 260 units", "Put in, 15,000 rupees", "Return a year (XIRR), Too early for a yearly return",
            "Prices seen for this fund", HoldingDetail.pricesSpoken(prices), Spoken.text(caption),
            "Purchases", "7 Nov 2024, 80 units, Paid from Tamarind Bank Savings ending 3021, 5,000 rupees", "7 Oct 2024, 80 units, No bank payment matched to it, 5,000 rupees",
            "Where these figures come from", "Price from, AMFI daily NAV", "Units from, Purchase emails",
        )))
    }

    @Test fun `the fund's name and each block's title are headings to jump between`() {
        show(fund())
        assertEquals(listOf(juniper, "What you hold", "Prices seen for this fund", "Purchases", "Where these figures come from"), headings())
    }

    @Test fun `the price chart is told from its own points, each price in rupees and never as an amount`() {
        show(fund())
        val chart = heard().single { it.startsWith("Price of this fund") }
        // A point holds rupees × 10,000. Said as an amount, ₹64.25 would come out as 6,425 rupees.
        assertTrue(chart, chart.contains(": 50 rupees at the start, 64.25 rupees at the end; lowest 48.5 rupees on "))
    }

    @Test fun `a fund with no value says so once, and the dash drawn for it is not read`() {
        show(fund(valued = false))
        val said = heard()
        assertEquals(said.toString(), 1, said.count { it == "Not valued" })
        assertTrue(said.toString(), said.none { it == "—" || it.contains("Not known") })
        assertTrue(said.toString(), "Not valued. Prices have not been checked yet." in said)
    }

    @Test fun `a yearly return that is a rate is read with its label too`() {
        show(fund(yearly = "12.4%"))
        assertTrue(heard().toString(), "Return a year (XIRR), 12.4%" in heard())
    }

    @Test fun `a purchase paired with a bank payment is a button that opens it, and one with none is not a button`() {
        var opened = 0L
        show(fund()) { opened = it }
        val rows = Heard.stops(root()).filter { "80 units" in Heard.at(it) }
        assertEquals(listOf(Role.Button, null), rows.map { it.config.getOrNull(SemanticsProperties.Role) })
        page.onNodeWithText("7 Nov 2024", useUnmergedTree = true).performClick()
        assertEquals(41L, opened)
    }
}
