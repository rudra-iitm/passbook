package app.passbook.ui

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.ask.AskQuery
import app.passbook.ask.BalanceOf
import app.passbook.ask.Executor
import app.passbook.ask.Filters
import app.passbook.ask.Intent
import app.passbook.ask.Ledger
import app.passbook.ask.Outcome
import app.passbook.ask.Resolver
import app.passbook.data.Account
import app.passbook.data.Email
import app.passbook.data.EmailReading
import app.passbook.data.Manual
import app.passbook.data.ManualTxn
import app.passbook.data.PassbookDb
import app.passbook.gmail.Ingest
import app.passbook.gmail.Reconcile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/**
 * The day a card's figure is true on, from the ledger as it is really built ([Ingest.rebuild]) through to the three places that say
 * it: the card's page, Home's cards widget and Ask. The ledger dates a balance to the newest payment that balance counts; the pages
 * say that day and add nothing to it. Regression: they took the newest row on the card, or the newest bill paid into it from a
 * bank, whether or not the balance held it. A purchase the owner typed in (which changes no balance), or a bill paid after a
 * balance the owner entered (which that balance never takes off), moved the date and left the amount as it was: a figure dated to
 * a day it was never true on.
 * The bank is a real one because the ledger opens an account only for a sender it knows. The card, its numbers, the shops and
 * every amount are invented. Today is 10 December 2026.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CardFigureLedgerDateTest {
    private lateinit var db: PassbookDb
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 10)
    private val nov30 = LocalDate.of(2026, 11, 30)
    private var n = 0

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PassbookDb::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }

    private fun dec(day: Int) = LocalDate.of(2026, 12, day)
    private fun at(day: LocalDate, hour: Int = 10) = day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private fun endOf(day: LocalDate) = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1

    /** One alert email and what a reader made of it. A negative [rupees] is money out. */
    private suspend fun alert(day: LocalDate, rupees: Long, payee: String, category: String?, last4: String = "4821", kind: String = "bank", hour: Int = 10, mode: String = "UPI") {
        val id = "m${++n}"; val sum = kotlin.math.abs(rupees)
        db.dao().insertEmails(listOf(Email(id = id, sender = "alerts@axisbank.com", senderName = "Axis Bank", subject = "Alert", receivedAt = at(day, hour),
            body = "Dear Customer, INR $sum was ${if (rupees < 0) "debited from" else "credited to"} your account.", hasAttachment = false, kind = "candidate", amountMinor = null, accountLast4 = null)))
        db.dao().insertReadings(listOf(EmailReading(id, "cloud", "txn", "Axis Bank", kind, last4, rupees * 100, day.toString(), at(day, hour), payee, payee, mode, null, category, source = "INR $sum $payee")))
    }

    /** The card's statement for November: it closed on the 30th owing [owedRupees], and adds up. */
    private fun statement(owedRupees: Long) = Ingest.Statement("s-7788-$nov30", "Axis Bank", "card", "7788", nov30.minusMonths(1).plusDays(1), nov30, -owedRupees * 100, true,
        "cc.statements@axisbank.com", at(nov30.plusDays(2)), "November statement", emptyList())

    /** The card as the ledger left it, what each of the three places says about it, and how many rows of each kind stand beside it. */
    private class Seen(val card: Account, val page: String, val home: String, val ask: String, val billsFromBank: Int, val typedIn: Int)

    private suspend fun seen(): Seen {
        val accounts = db.dao().accounts().first(); val paid = db.dao().paidInto().first(); val counted = db.dao().allTxns().first(); val every = db.dao().everyTxn().first()
        val card = accounts.single { it.kind == "card" }
        val page = cardViews(accounts, counted, emptyList(), paid, today, zone).single().heroLabel
        val asked = Executor.ask(AskQuery(Intent.Balance, balance = BalanceOf.CardOwed, filters = Filters(account = "7788")), Ledger(every, accounts, today, zone))
        return Seen(card, page, cardWidgetCaption(card), (asked as Outcome.Answered).answer.sentence, paid.size, every.count { Manual.isManual(it.id) })
    }

    @Test fun aPurchaseTheOwnerTypedInDoesNotMoveTheDay() = runBlocking {
        // The statement to 30 November says ₹23,110 is owed. On 8 December the owner types in a ₹2,000 purchase on the card. A row
        // that was typed in changes no balance, so the figure is still the statement's: true at the end of the statement's last day.
        alert(LocalDate.of(2026, 11, 20), -250, "Cafe Aroma", "Eating out")
        db.manualDao().insert(ManualTxn(accountName = "Axis Bank Card", accountKind = "card", masked = "7788", postedAt = at(dec(8), 13), amountMinor = -2_000_00, payee = "Brindle Books",
            categoryId = null, note = null, createdAt = at(dec(8), 13)))
        Ingest.rebuild(db.dao(), statements = listOf(statement(23_110)), manual = db.manualDao())
        val s = seen()
        assertEquals("the purchase stands on the card, dated the 8th", 1, s.typedIn)
        assertEquals(-23_110_00L, s.card.balanceMinor); assertEquals(endOf(nov30), s.card.balanceAsOf)
        assertEquals("Outstanding · as of 30 Nov", s.page)
        assertEquals("30 Nov", s.home)
        assertTrue(s.ask, s.ask.startsWith("You owe ₹23,110 on ${Resolver.label(s.card)}, as of 30 Nov, "))
    }

    @Test fun aBillPaidAfterABalanceTheOwnerEnteredDoesNotMoveTheDay() = runBlocking {
        // On the morning of 5 December the owner reads ₹10,000 owed off the bank's own app and enters it. On the evening of the 9th
        // ₹4,000 goes to the card from the bank account. The ledger gives that bill to this card, and does not take it off a
        // balance the owner entered: the figure is still ₹10,000, so it is still the figure of the 5th.
        alert(dec(9), -4_000, "Axis Bank Credit Card", "Card payment", hour = 18, mode = "OTHER")
        Ingest.rebuild(db.dao(), statements = listOf(statement(23_110)), stated = mapOf("Axis Bank Card|7788" to Reconcile.Stated(at(dec(5), 9), 10_000_00)))
        val s = seen()
        assertEquals("the bill is given to this card", 1, s.billsFromBank)
        assertEquals(-10_000_00L, s.card.balanceMinor); assertEquals(at(dec(5), 9), s.card.balanceAsOf)
        assertEquals("Outstanding · as of 5 Dec", s.page)
        assertEquals("5 Dec", s.home)
        assertTrue(s.ask, s.ask.startsWith("You owe ₹10,000 on ${Resolver.label(s.card)}, as of 5 Dec, 9:00 am"))
    }

    @Test fun aBillTheBalanceTookOffIsTheDayOfTheFigureInAllThreePlaces() = runBlocking {
        // The same statement, and ₹10,000 of it paid from the bank account at 08:00 on 5 December. The ledger takes the bill off what
        // is owed and dates the balance to it. Nothing the pages used to add is needed for them to say that day.
        alert(dec(5), -10_000, "Axis Bank Credit Card", "Card payment", hour = 8, mode = "OTHER")
        Ingest.rebuild(db.dao(), statements = listOf(statement(23_110)))
        val paid = seen()
        assertEquals(-13_110_00L, paid.card.balanceMinor); assertEquals(at(dec(5), 8), paid.card.balanceAsOf)
        assertTrue(paid.card.balanceSource, paid.card.balanceSource!!.contains("less payments from your bank"))
        assertEquals("Outstanding · as of 5 Dec", paid.page)
        assertEquals("5 Dec", paid.home)
        assertTrue(paid.ask, paid.ask.startsWith("You owe ₹13,110 on ${Resolver.label(paid.card)}, as of 5 Dec, 8:00 am"))
        // ₹1,500 spent on the card on the 7th is newer than the bill, and the balance counts it: the figure is then the 7th's.
        alert(dec(7), -1_500, "Corner Depot", "Groceries", last4 = "7788", kind = "card", hour = 14)
        Ingest.rebuild(db.dao(), statements = listOf(statement(23_110)))
        val spent = seen()
        assertEquals(-14_610_00L, spent.card.balanceMinor); assertEquals(at(dec(7), 14), spent.card.balanceAsOf)
        assertEquals("Outstanding · as of 7 Dec", spent.page)
        assertEquals("7 Dec", spent.home)
        assertTrue(spent.ask, spent.ask.startsWith("You owe ₹14,610 on ${Resolver.label(spent.card)}, as of 7 Dec, 2:00 pm"))
    }
}
