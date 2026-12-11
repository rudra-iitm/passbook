package app.passbook.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.passbook.bills.Bill
import app.passbook.bills.BillStates
import app.passbook.bills.BillTxn
import app.passbook.bills.DueCalendar
import app.passbook.data.MoneyTime
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/** The calendar on the Bills page, drawn and tapped. The bill, the card and the amounts are made up. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h1200dp-xhdpi", application = android.app.Application::class)
class DueCalendarCardTest {
    @get:Rule val page = createComposeRule()
    private val today = LocalDate.of(2026, 12, 11)
    private fun noon(d: LocalDate) = d.atTime(12, 0).atZone(MoneyTime.zone).toInstant().toEpochMilli()
    private val fibre = BillStates.compute(Bill(7, "Lakeside Fibre", "lakeside fibre", 799_00, "monthly", LocalDate.of(2026, 11, 15).toEpochDay(), Bill.ACTIVE, Bill.MANUAL, 0),
        listOf(BillTxn(1, noon(LocalDate.of(2026, 11, 15)), -799_00, "Lakeside Fibre", "Lakeside Fibre", "Bills", "expense", "cloud", "UPI", "Kaveri Bank", "4821")), today, MoneyTime.zone)
    private val card = DueCalendar.Other("Malabar card", 11_563_00, LocalDate.of(2026, 12, 20), DueCalendar.Kind.Card)

    private fun show(opened: MutableList<Long> = ArrayList()) = page.setContent { PassbookTheme(dark = true) { DueCalendarCard(listOf(fibre), listOf(card), today, openBill = { opened += it }) } }

    @Test fun theMonthIsNamedWithWhatItStillAsksFor() {
        show()
        page.onNodeWithText("Calendar · December 2026").assertExists()
        page.onNodeWithText("₹12,362 to go out").assertExists()
        page.onNodeWithText("Tap a marked day to see what falls on it.").assertExists()
    }

    @Test fun aMarkedDaySaysItsDateAndTotalAndOpensItsLines() {
        val opened = ArrayList<Long>()
        show(opened)
        page.onNodeWithContentDescription("15 December: 1 payment, 799 rupees").performClick()
        page.onNodeWithText("Bill · to come").assertExists()
        page.onNodeWithText("Lakeside Fibre").performClick()
        assertEquals(listOf(7L), opened)
        page.onNodeWithContentDescription("20 December: 1 payment, 11,563 rupees").performClick()
        page.onNodeWithText("Card bill · to come").assertExists()
    }

    @Test fun theArrowsMoveAMonthAtATime() {
        show()
        page.onNodeWithContentDescription("Later month").performClick()
        page.onNodeWithText("Calendar · January 2027").assertExists()
        page.onNodeWithText("₹799 to go out").assertExists()
        page.onNodeWithContentDescription("Earlier month").performClick(); page.onNodeWithContentDescription("Earlier month").performClick()
        page.onNodeWithText("Calendar · November 2026").assertExists()
        page.onNodeWithText("₹799 paid, nothing more due").assertExists()
    }
}
