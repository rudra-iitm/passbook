package app.passbook.ui

import app.passbook.data.Account
import app.passbook.data.PaidInto
import app.passbook.data.TxnRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The day a card's figure is true on, in the three places that draw it: the card's own page, Home's cards widget and the card's
 * account page. One rule ([CardAsOf], through [CardView.owedAsOf]) for all three. The cards, the bank and the shops are invented;
 * times are Indian, and today is 10 December 2026.
 */
class CardFigureDateTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 10)
    private var next = 0L
    private fun at(day: String, time: String = "12:00") = LocalDateTime.parse("${day}T$time").atZone(zone).toInstant().toEpochMilli()
    private fun row(day: String, rupees: Long, payee: String, category: String, kind: String, account: Account, time: String = "12:00") =
        TxnRow(++next, at(day, time), rupees * 100, payee, null, category, kind, account.name, account.masked, false, day.take(7), payee, null, "CARD")

    private val bank = Account(1, "Kaveri Bank Savings", "bank", "4821", 80_000_00, at("2026-12-05", "08:40"), "alerts", null)
    // The statement to 30 November said ₹23,110 was owed. The stored date is still that evening.
    private val malabar = Account(3, "Malabar Card", "card", "7716", -13_641_00, at("2026-11-30", "21:31"), "statement plus alerts since", null)
    private val larch = Account(4, "Larch Card", "card", "8043", 1_500_00, at("2026-12-09", "09:00"), "statement", null)
    private val unread = Account(5, "Tamarind Card", "card", "6120", null, null, null, null)

    // Since then the balance has counted ₹531 spent on the card on 1 December and ₹10,000 of the bill paid from the bank on the 5th.
    private val spent = row("2026-12-01", -531, "Corner Depot", "Shopping", "expense", malabar, "14:05")
    private val billPaid = row("2026-12-05", -10_000, "Malabar Card ··7716", "Card payment", "transfer", bank, "08:40")
    private val all = listOf(spent, billPaid, row("2026-12-03", -240, "Brindle Books", "Shopping", "expense", larch))
    private val paid = listOf(PaidInto(billPaid.id, "${malabar.name}|${malabar.masked}"))
    private val accounts = listOf(bank, malabar, larch, unread)

    @Test fun everyCardIsDatedAsItsOwnPageDatesIt() {
        val dates = cardsAsOf(accounts, all, paid, today, zone)
        val pages = cardViews(accounts, all, emptyList(), paid, today, zone).associate { it.account.id to it.owedAsOf }
        assertEquals(pages, dates)
        // The bill paid from the bank is the newest thing the figure counts, though it is no row of the card's own.
        assertEquals(billPaid.postedAt, dates[malabar.id])
        // A balance newer than every payment keeps its own time; a card with no figure has no day; a bank account is not among them.
        assertEquals(larch.balanceAsOf, dates[larch.id]); assertNull(dates[unread.id]); assertFalse(dates.containsKey(bank.id))
    }

    @Test fun homesWidgetDatesACardsFigureToTheNewestPaymentItCounts() {
        val dates = cardsAsOf(accounts, all, paid, today, zone)
        // ₹13,641 is what was owed on 5 December. On 30 November, the stored date, it was ₹23,110.
        assertEquals("5 Dec", cardWidgetCaption(malabar, dates[malabar.id]))
        assertEquals("in credit · 9 Dec", cardWidgetCaption(larch, dates[larch.id]))
        assertEquals("needs a statement", cardWidgetCaption(unread, dates[unread.id]))
        // Without the bill paid from the bank the newest thing counted is the payment on the card itself.
        assertEquals("1 Dec", cardWidgetCaption(malabar, cardsAsOf(accounts, all, emptyList(), today, zone)[malabar.id]))
    }

    @Test fun theAccountPageDatesACardsFigureTheSameWay() {
        val day = cardsAsOf(listOf(malabar), all, paid, today, zone)[malabar.id]
        assertEquals(billPaid.postedAt, day)
        assertEquals(day, accountFigureAt(null, day, malabar.balanceAsOf, spent.postedAt))
        // A point held on the chart is the day asked about; a bank account has no card's day and keeps its balance's own.
        assertEquals(at("2026-12-02"), accountFigureAt(at("2026-12-02"), day, malabar.balanceAsOf, spent.postedAt))
        assertEquals(bank.balanceAsOf, accountFigureAt(null, null, bank.balanceAsOf, at("2026-12-01")))
        assertEquals(at("2026-12-01"), accountFigureAt(null, null, null, at("2026-12-01")))
    }

    /** Neither place dates a card's figure with the stored date on its own any more: both go through the card page's helper. */
    @Test fun bothPlacesAskTheCardPagesHelper() {
        fun src(page: String) = File("src/main/java/app/passbook/ui/$page").readText()
        assertTrue(src("HomeScreen.kt").contains("cardsAsOf(accounts, allRows, paid)"))
        assertTrue(src("HomeWidgets.kt").contains("cardWidgetCaption(a, asOf[a.id])"))
        assertFalse(src("HomeWidgets.kt").contains("(a.balanceAsOf?.let { Dates.dayMonth(it) } ?: \"needs a statement\")"))
        assertTrue(src("AccountScreens.kt").contains("cardsAsOf(listOf(a), everyRow.orEmpty(), paid)"))
        assertTrue(src("AccountScreens.kt").contains("accountFigureAt(held?.at, cardAsOf, a.balanceAsOf, series.lastOrNull()?.at)"))
    }
}
