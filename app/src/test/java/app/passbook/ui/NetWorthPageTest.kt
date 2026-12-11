package app.passbook.ui

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.passbook.data.Account
import app.passbook.data.NetWorthDay
import app.passbook.prices.DailyPrices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * The net worth page drawn whole, tall enough that nothing is left unbuilt below the fold: the change under the figure, what is
 * owned by kind, and what is owed card by card. Every bank, card and amount is invented.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h2600dp-xhdpi", application = android.app.Application::class)
class NetWorthPageTest {
    @get:Rule val page = createComposeRule()
    private val today = LocalDate.of(2026, 12, 11)
    private fun account(id: Long, name: String, kind: String, rupees: Long?) = Account(id, name, kind, "${4000 + id}", rupees?.let { it * 100 }, null, null, null)
    private val accounts = listOf(account(1, "Kaveri Bank", "bank", 40_000), account(2, "Sahyadri Bank", "bank", 20_000), account(3, "Malabar Card", "card", -10_000), account(4, "Nilgiri Card", "card", 500))
    private val worth = NetWorth.of(accounts, InvestedValue(40_000_00, 0, 0, listOf(30_000_00, 10_000_00), listedParts = listOf(10_000_00)), "Groww statement", emptyList())
    private fun day(d: LocalDate, net: Long) = NetWorthDay(d.toString(), net * 100, 0, 0, 0, 0, 0)
    private val status = DailyPrices.Status(checkedAt = 1, okAt = 1_797_000_000_000, fundsDay = LocalDate.of(2026, 12, 10), sharesDay = LocalDate.of(2026, 12, 10))

    private fun show(days: List<NetWorthDay>, opened: MutableList<String> = ArrayList()) = page.setContent {
        PassbookTheme(dark = true) { NetWorthPage(worth, accounts, days, emptyList(), status, today, openAccount = { opened += "account $it" }, openCards = { opened += "cards" }, openInvest = { opened += "invest" }) }
    }

    @Test fun theFigureComesWithItsChangeSinceTheLastRecordedDayAndThisMonth() {
        // Net worth today: 60,000 in bank + 40,000 invested + 500 held on a card - 10,000 owed = 90,500.
        show(listOf(day(LocalDate.of(2026, 11, 30), 85_000), day(LocalDate.of(2026, 12, 10), 89_000)))
        page.onNodeWithText("▲ ₹1,500", substring = true).assertExists()
        page.onNodeWithText("since 10 Dec", substring = true).assertExists()
        page.onNodeWithText("▲ ₹5,500 this month, since 30 Nov").assertExists()
        page.onNodeWithText("funds as of 10 Dec", substring = true).assertExists()
    }

    @Test fun onTheFirstDayThePageSaysTheChangeStartsTomorrowAndDrawsNoLine() {
        show(emptyList())
        page.onNodeWithText("Today is the first day on record. The change since the day before shows from tomorrow.").assertExists()
        page.onNodeWithText("The line starts today: one point is added each day from here on.").assertExists()
    }

    @Test fun whatIsOwnedIsListedByKindWithItsShareAndOpensItsPage() {
        val opened = ArrayList<String>()
        show(emptyList(), opened)
        page.onNodeWithText("2 accounts · 59.7% of what you have").assertExists()
        page.onNodeWithText("29.9% of what you have · NAV of 10 Dec").assertExists()
        page.onNodeWithText("10.0% of what you have · close of 10 Dec").assertExists()
        page.onNodeWithText("Mutual funds").assertHasClickAction().performClick()
        page.onNodeWithText("Stocks and ETFs").performClick()
        assertEquals(listOf("invest", "invest"), opened)
    }

    @Test fun eachBankAccountAndEachCardHasItsOwnRow() {
        val opened = ArrayList<String>()
        show(emptyList(), opened)
        // A card is named by its bank, as on the Cards page: "Malabar Card" reads "Malabar", with "Card" and its digits on the line beneath.
        page.onNodeWithText("Kaveri Bank").performClick(); page.onNodeWithText("Malabar").performClick()
        assertEquals(listOf("account 1", "cards"), opened)
        page.onNodeWithText("All cards").assertExists()
        assertTrue("a card in credit is listed as owing nothing", page.onAllNodesWithText("nothing owed", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun aCardsRowSaysWhatItsStatementAsksForAndByWhen() {
        val bill = CardBill("Malabar Rewards", "Malabar", "4003", 6_000_00, today.plusDays(9), app.passbook.bills.BillStatus.Upcoming)
        page.setContent { PassbookTheme(dark = true) { NetWorthPage(worth, accounts, emptyList(), emptyList(), status, today, cardBills = listOf(bill)) } }
        page.onNodeWithText("₹6,000 due in 9 days, 20 Dec", substring = true).assertExists()
    }

    @Test fun theLineCanShowWhatIsOwnedOrWhatIsOwedInstead() {
        show(listOf(day(LocalDate.of(2026, 12, 9), 85_000), day(LocalDate.of(2026, 12, 10), 89_000)))
        page.onNodeWithText("Net worth over time").assertExists()
        page.onNodeWithText("Owed").performClick()
        page.onNodeWithText("What you owe, over time").assertExists()
        page.onNodeWithText("Assets").performClick()
        page.onNodeWithText("What you have, over time").assertExists()
    }
}
