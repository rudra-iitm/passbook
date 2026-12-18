package app.passbook.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import app.passbook.bills.Bill
import app.passbook.bills.BillTxn
import app.passbook.bills.BillWords
import app.passbook.bills.BillsDao
import app.passbook.data.MoneyTime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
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
 * Two whole pages as a screen reader meets them, to check that the shared pieces add up on a real page: the list of bills and one
 * bill. The page is tall enough that nothing is left unbuilt below the fold. The bills, payees, bank and amounts are made up.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h2000dp-xhdpi", application = android.app.Application::class)
class ScreenSemanticsTest {
    @get:Rule val page = createComposeRule()

    private val today: LocalDate = MoneyTime.today()
    private fun noon(day: LocalDate): Long = day.atTime(12, 0).atZone(MoneyTime.zone).toInstant().toEpochMilli()
    private fun paid(id: Long, payee: String, day: LocalDate, rupees: Long) =
        BillTxn(id, noon(day), -rupees * 100, payee, payee, "Subscriptions", "expense", "cloud", "UPI", "Kaveri Bank", "4821")

    // One bill due in five days, last paid twenty-five days ago; and a gym paid on the same day three months running, which is suggested.
    private val added = today.minusDays(40)
    private val lastPaid = today.minusDays(25)
    private val gymLast = today.minusMonths(1).minusDays(2)
    private val fibre = Bill(1, "Lakeside Fibre", "lakeside fibre", 799_00, "monthly", today.plusDays(5).toEpochDay(), Bill.ACTIVE, Bill.MANUAL, noon(added))
    // The same bill five days past its due date, last paid the month before.
    private val lateFibre = fibre.copy(anchorEpochDay = today.minusDays(5).toEpochDay())
    private val latePayments = listOf(paid(1, "Lakeside Fibre", today.minusDays(5).minusMonths(1), 799))
    private val payments = listOf(
        paid(2, "Harbour Gym", today.minusMonths(3).minusDays(2), 1_500), paid(3, "Harbour Gym", today.minusMonths(2).minusDays(2), 1_500),
        paid(4, "Harbour Gym", gymLast, 1_500), paid(1, "Lakeside Fibre", lastPaid, 799),
    ).sortedBy { it.postedAt }

    /** The bills table and the ledger's outgoing payments, held in memory. */
    private class Bills(bills: List<Bill>, paid: List<BillTxn>) : BillsDao {
        private val all = MutableStateFlow(bills)
        private val out = MutableStateFlow(paid)
        private fun change(id: Long, to: (Bill) -> Bill) { all.value = all.value.map { if (it.id == id) to(it) else it } }
        override fun bills(): Flow<List<Bill>> = all
        override fun bill(id: Long): Flow<Bill?> = all.map { list -> list.firstOrNull { it.id == id } }
        override suspend fun insert(bill: Bill): Long { all.value = all.value + bill; return bill.id }
        override suspend fun setStatus(id: Long, status: String) = change(id) { it.copy(status = status) }
        override suspend fun setExpectedAmount(id: Long, amountMinor: Long) = change(id) { it.copy(expectedAmountMinor = amountMinor) }
        override suspend fun setAnchor(id: Long, epochDay: Long) = change(id) { it.copy(anchorEpochDay = epochDay) }
        override suspend fun setLastPaidAt(id: Long, at: Long) = change(id) { it.copy(lastPaidAt = at) }
        override fun outgoing(): Flow<List<BillTxn>> = out
    }

    private fun show(content: @Composable () -> Unit) = page.setContent { PassbookTheme(dark = true) { Box(Modifier.testTag("page")) { content() } } }
    private fun root(): SemanticsNode = page.onNodeWithTag("page", useUnmergedTree = true).fetchSemanticsNode()
    private fun heard(): List<String> = Heard.all(root())
    /** The page is read off the main thread, so what is heard is asked for until [line] is among it. */
    private fun waitToHear(line: String) = page.waitUntil(10_000) { line in heard() }
    private fun headings(): List<String> {
        val out = ArrayList<String>()
        fun walk(n: SemanticsNode) { if (n.config.contains(SemanticsProperties.Heading)) out += Heard.at(n); n.children.forEach(::walk) }
        walk(root())
        return out
    }

    /**
     * The calendar's stops, after the lists it is drawn from: its month, the two arrows, what the month comes to, each marked day
     * as a date with its total in words, and the line that says a marked day can be tapped. Which days are marked depends on the
     * day the test runs, so they are worked out as the page works them out.
     */
    private fun calendarStops(): List<String> {
        val month = app.passbook.bills.DueCalendar.month(java.time.YearMonth.from(today), listOf(app.passbook.bills.BillStates.compute(fibre, payments, today, MoneyTime.zone)), emptyList(), MoneyTime.zone)
        return listOf("Calendar, ${java.time.YearMonth.from(today).format(java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy", java.util.Locale.ENGLISH))}", "Earlier month", "Later month",
            Spoken.text(app.passbook.bills.DueCalendar.words(month, app.passbook.bills.Detector::rupees))) +
            month.days.map { DueCalendarWords.day(month.month.atDay(it), month.on(it)) } + (if (month.entries.isEmpty()) emptyList() else listOf("Tap a marked day to see what falls on it."))
    }

    @Test fun `the bills page is a short list of stops, each a whole sentence`() {
        show { BillsScreen(Bills(listOf(fibre), payments), onBack = {}, openBill = {}) }
        waitToHear("Suggestions")
        assertEquals(listOf(
            "Back", "Bills", "Add a bill",
            "Due in the next 30 days, 799 rupees, 1 bill, to ${today.plusDays(30).shortDate()}", "About: Bills",
            "Overdue now, None", "Paid this cycle, None",
            "Upcoming", "Lakeside Fibre, Monthly, due in 5 days, 799 rupees",
        ) + calendarStops() + listOf(
            "Suggestions", "Harbour Gym, 1,500 rupees every month, seen 3 times", "Expected around ${gymLast.plusMonths(1).shortDate()}, not seen yet",
            "Ignore Harbour Gym", "Add Harbour Gym as a bill",
        ), heard())
        assertEquals(listOf("Bills", "Upcoming", "Suggestions"), headings())
        // The two answers to a suggestion say which suggestion they answer, and are still buttons.
        page.onNodeWithContentDescription("Ignore Harbour Gym").assertHasClickAction()
        page.onNodeWithContentDescription("Add Harbour Gym as a bill").assertHasClickAction()
    }

    @Test fun `one bill's page says its facts in whole sentences and says a stepped amount again when it changes`() {
        show { BillDetailScreen(Bills(listOf(fibre), payments), 1, onBack = {}, openTxn = {}) }
        val stepper = "Expected amount, 799 rupees, in steps of 50 rupees"
        waitToHear(stepper)
        val said = heard()
        // No rupee sign, row of dots or loose initials is left for the reader to make sense of.
        assertTrue(said.toString(), said.none { '₹' in it || '·' in it || it == "LF" })
        assertTrue(said.toString(), said.containsAll(listOf(
            "Lakeside Fibre, Added by you, ${Dates.dayMonth(noon(added))}, Upcoming",
            "Expected amount, 799 rupees, Due in 5 days, No payment for this due date has been read yet.",
            "Due date, ${Dates.longDate(noon(today.plusDays(5)))}, After that, ${BillWords.date(today.plusDays(5).plusMonths(1), today)}",
            "Type an amount",
            "Last paid, ${Dates.longDate(noon(lastPaid))}, 799 rupees, Kaveri Bank ending 4821",
            "Decrease expected amount", "Increase expected amount",
            "${Dates.longDate(noon(lastPaid))}, Kaveri Bank ending 4821, 799 rupees",
        )))
        assertEquals(listOf("Bill", "Adjust", "Payments matched, 1"), headings())
        // How far off the due date is, is said in one stop and not again beside the date.
        assertEquals(said.toString(), 1, said.count { "5 days" in it })
        page.onNodeWithText("Type an amount").assertHasClickAction()
        val value = Heard.stops(root()).single { Heard.at(it) == stepper }
        assertEquals(LiveRegionMode.Polite, value.config.getOrNull(SemanticsProperties.LiveRegion))
        page.onNodeWithContentDescription("Increase expected amount").performClick()
        waitToHear("Expected amount, 849 rupees, in steps of 50 rupees")
    }

    @Test fun `a bill five days late is overdue on the list, in the totals and on its own page`() {
        show { BillsScreen(Bills(listOf(lateFibre), latePayments), onBack = {}, openBill = {}) }
        waitToHear("Overdue")
        val list = heard()
        assertTrue(list.toString(), list.containsAll(listOf(
            "Due in the next 30 days, 799 rupees, 1 bill, to ${today.plusDays(30).shortDate()}",
            "Overdue now, 799 rupees", "Overdue",
            "Lakeside Fibre, Monthly, was due 5 days ago, due again in ${java.time.temporal.ChronoUnit.DAYS.between(today, today.minusDays(5).plusMonths(1))} days, 799 rupees",
        )))
        assertEquals(listOf("Bills", "Overdue"), headings())
    }

    @Test fun `a late bill's own page calls it overdue once and never due`() {
        show { BillDetailScreen(Bills(listOf(lateFibre), latePayments), 1, onBack = {}, openTxn = {}) }
        waitToHear("Decrease expected amount")
        val said = heard()
        val due = today.minusDays(5)
        assertTrue(said.toString(), said.containsAll(listOf(
            "Lakeside Fibre, Added by you, ${Dates.dayMonth(noon(added))}, Overdue",
            "Expected amount, 799 rupees, Was due 5 days ago, No matching payment since the one on ${BillWords.date(due.minusMonths(1), today)}.",
            "Due date, ${Dates.longDate(noon(due))}, After that, ${BillWords.date(due.plusMonths(1), today)}",
        )))
        assertEquals(said.toString(), 1, said.count { "5 days" in it })
        assertTrue(said.toString(), said.none { it.startsWith("Next due") || it.endsWith(", Due") || it.endsWith(", Upcoming") })
    }

    @Test fun `any amount can be typed for a bill, and only an amount can be saved`() {
        var saved: Long? = null
        show { ExpectedAmountForm("Lakeside Fibre") { saved = it } }
        assertEquals(listOf("Expected amount"), headings())
        page.onNodeWithText("Save").assertIsNotEnabled()
        page.onNode(hasSetTextAction()).performTextInput("eight hundred")
        page.onNodeWithText("Save").assertIsNotEnabled()
        page.onNode(hasSetTextAction()).performTextReplacement("1,249.50")
        page.onNodeWithText("Save").assertIsEnabled().performClick()
        page.runOnIdle { assertEquals(1_249_50L, saved) }
    }
}
