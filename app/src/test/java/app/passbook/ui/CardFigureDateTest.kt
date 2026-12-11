package app.passbook.ui

import app.passbook.data.Account
import app.passbook.data.Manual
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
 * account page. One rule for all three: the account's own date ([CardView.owedAsOf]), which the ledger sets to the newest payment
 * the balance counts (CardFigureLedgerDateTest runs that build). None of them works a day out from the rows it is shown: a row
 * the balance does not hold would move the day and leave the amount, a figure dated to a day it was never true on. The cards, the
 * bank and the shops are invented; times are Indian, and today is 10 December 2026.
 */
class CardFigureDateTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 10)
    private var next = 0L
    private fun at(day: String, time: String = "12:00") = LocalDateTime.parse("${day}T$time").atZone(zone).toInstant().toEpochMilli()
    private fun row(day: String, rupees: Long, payee: String, category: String, kind: String, account: Account, time: String = "12:00") =
        TxnRow(++next, at(day, time), rupees * 100, payee, null, category, kind, account.name, account.masked, false, day.take(7), payee, null, "CARD")

    private val bank = Account(1, "Kaveri Bank Savings", "bank", "4821", 80_000_00, at("2026-12-05", "08:40"), "alerts", null)
    // The statement to 30 November said ₹23,110 was owed. Since then the balance has counted ₹531 spent on the card on 1 December and
    // ₹10,000 of the bill paid from the bank on the 5th, and the ledger dated it to that bill, the newest thing in it.
    private val malabar = Account(3, "Malabar Card", "card", "7716", -13_641_00, at("2026-12-05", "08:40"), "statement plus 1 alert since, less payments from your bank", null)
    private val larch = Account(4, "Larch Card", "card", "8043", 1_500_00, at("2026-12-09", "09:00"), "statement", null)
    private val unread = Account(5, "Tamarind Card", "card", "6120", null, null, null, null)

    private val spent = row("2026-12-01", -531, "Corner Depot", "Shopping", "expense", malabar, "14:05")
    private val billPaid = row("2026-12-05", -10_000, "Malabar Card ··7716", "Card payment", "transfer", bank, "08:40")
    // A ₹2,000 purchase the owner typed in on the 8th. It stands on the card, and no balance holds it.
    private val typedIn = row("2026-12-08", -2_000, "Brindle Books", "Shopping", "expense", malabar).copy(id = Manual.BASE + 7)
    private val all = listOf(typedIn, spent, billPaid, row("2026-12-10", -240, "Brindle Books", "Shopping", "expense", larch))
    private val paid = listOf(PaidInto(billPaid.id, "${malabar.name}|${malabar.masked}"))
    private val accounts = listOf(bank, malabar, larch, unread)

    @Test fun theThreePlacesSayOneDayAndItIsTheAccountsOwn() {
        val pages = cardViews(accounts, all, emptyList(), paid, today, zone).associateBy { it.account.id }
        // ₹13,641 is what was owed on 5 December. The purchase typed in on the 8th is on the page, and the day does not follow it.
        assertEquals(malabar.balanceAsOf, pages.getValue(malabar.id).owedAsOf)
        assertEquals("Outstanding · as of 5 Dec", pages.getValue(malabar.id).heroLabel)
        assertEquals("5 Dec", cardWidgetCaption(malabar))
        assertEquals(malabar.balanceAsOf, accountFigureAt(null, malabar.balanceAsOf, typedIn.postedAt))
        // A card in credit: a payment on it the day after its balance was stated does not move the day either.
        assertEquals(larch.balanceAsOf, pages.getValue(larch.id).owedAsOf)
        assertEquals("Held for you · as of 9 Dec", pages.getValue(larch.id).heroLabel)
        assertEquals("in credit · 9 Dec", cardWidgetCaption(larch))
        // With no figure there is no day to give it.
        assertNull(pages.getValue(unread.id).owedAsOf); assertEquals("Outstanding", pages.getValue(unread.id).heroLabel)
        assertEquals("needs a statement", cardWidgetCaption(unread))
        assertEquals("needs a statement", cardWidgetCaption(unread.copy(balanceAsOf = at("2026-12-01"))))
    }

    @Test fun theAccountPageSaysThePointHeldElseTheBalancesOwnDay() {
        // A point held on the chart is the day asked about. Else the balance's own day, for a card as for a bank account. With no
        // balance known, the figure is the net change to the last point of the series, and is dated to it.
        assertEquals(at("2026-12-02"), accountFigureAt(at("2026-12-02"), malabar.balanceAsOf, typedIn.postedAt))
        assertEquals(bank.balanceAsOf, accountFigureAt(null, bank.balanceAsOf, at("2026-12-09")))
        assertEquals(at("2026-12-01"), accountFigureAt(null, null, at("2026-12-01")))
        assertNull(accountFigureAt(null, null, null))
    }

    /** No place works the day out for itself any more, from rows or from bills paid: each reads the account's own date. */
    @Test fun noPlaceDatesACardsFigureByTheRowsItHolds() {
        fun src(file: String) = File("src/main/java/app/passbook/$file").readText()
        listOf("ui/CardScreens.kt", "ui/HomeScreen.kt", "ui/HomeWidgets.kt", "ui/AccountScreens.kt", "ui/AskScreen.kt", "ask/Executor.kt", "ask/Answer.kt").forEach { f ->
            listOf("CardAsOf", "cardsAsOf", "countedOn").forEach { gone -> assertFalse("$gone in $f", src(f).contains(gone)) }
        }
        assertTrue(src("ui/CardScreens.kt").contains("val owedAsOf: Long? = account.balanceAsOf.takeIf { account.balanceMinor != null }"))
        assertTrue(src("ui/HomeWidgets.kt").contains("T(cardWidgetCaption(a), "))
        assertTrue(src("ui/AccountScreens.kt").contains("accountFigureAt(held?.at, a.balanceAsOf, series.lastOrNull()?.at)"))
        assertTrue(src("ask/Executor.kt").contains("fun asOf(a: app.passbook.data.Account) = a.balanceAsOf?.let { \", as of \${Dates.shortDateTime(it)}\" } ?: \"\""))
        // Home and Ask no longer read the bills paid from a bank at all: only the Cards page does, for what a statement still asks for.
        assertFalse(src("ui/HomeScreen.kt").contains("paidInto")); assertFalse(src("ui/AskScreen.kt").contains("paidInto")); assertFalse(src("ask/Answer.kt").contains("paidInto"))
    }
}
