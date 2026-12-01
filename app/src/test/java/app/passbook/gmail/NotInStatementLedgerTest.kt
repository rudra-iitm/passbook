package app.passbook.gmail

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.data.CashFlow
import app.passbook.data.Email
import app.passbook.data.EmailReading
import app.passbook.data.PassbookDb
import app.passbook.data.Spending
import app.passbook.data.TxnRow
import app.passbook.data.countAnyway
import app.passbook.data.dontCount
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/**
 * An alert that no row of a statement which adds up confirms, where statements that add up cover its day and the three days after
 * it, never happened as announced: it is kept and shown, and counted nowhere. Every name, number and amount here is invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class NotInStatementLedgerTest {
    private lateinit var db: PassbookDb
    private val zone = ZoneId.of("Asia/Kolkata")
    private var n = 0

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PassbookDb::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }

    private fun on(d: LocalDate, hour: Int = 10, minute: Int = 0) = d.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
    private fun mar(day: Int) = LocalDate.of(2026, 3, day)

    /** One alert email and what a reader made of it. A negative [rupees] is money out. */
    private suspend fun alert(day: LocalDate, rupees: Long, payee: String?, category: String? = null, reference: String? = null, hour: Int = 10, minute: Int = 0,
                              last4: String = "4821", kind: String = "bank") {
        val id = "m${++n}"
        val words = "Dear Customer, INR ${kotlin.math.abs(rupees)} was ${if (rupees < 0) "debited from" else "credited to"} your account" + (reference?.let { ". Ref $it" } ?: "") + "."
        db.dao().insertEmails(listOf(Email(id = id, sender = "alerts@axisbank.com", senderName = "Axis Bank", subject = "Alert", receivedAt = on(day, hour, minute), body = words, hasAttachment = false, kind = "candidate", amountMinor = null, accountLast4 = null)))
        db.dao().insertReadings(listOf(EmailReading(id, "cloud", "txn", "Axis Bank", kind, last4, rupees * 100, day.toString(), on(day, hour, minute), payee, payee, "UPI", reference, category, source = words)))
    }

    private fun row(day: LocalDate, rupees: Long, text: String, reference: String? = null, number: Int = 1) =
        Ingest.StatementLine(day, rupees * 100, text, null, null, "UPI", reference, null, number)

    private fun statement(id: String, from: LocalDate, to: LocalDate, rows: List<Ingest.StatementLine> = emptyList(), balanced: Boolean? = true, closingRupees: Long? = 50_000, last4: String = "4821") =
        Ingest.Statement(id, "Axis Bank", "bank", last4, from, to, closingRupees?.let { it * 100 }, balanced, "statements@axisbank.com", on(to.plusDays(2)), "${from.month.name.lowercase().replaceFirstChar { it.uppercase() }} statement", rows)

    private val march = statement("mar", mar(1), mar(31))
    private val april = statement("apr", LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 30))

    private suspend fun rebuild(vararg s: Ingest.Statement) = Ingest.rebuild(db.dao(), s.toList())!!
    private suspend fun counted(): List<TxnRow> = db.dao().allTxns().first()
    private suspend fun every(): List<TxnRow> = db.dao().everyTxn().first()
    private suspend fun note(id: Long) = db.dao().txnNote(id).first()

    @Test fun aPaymentThatFailedAndWasReversedIsCountedOnceForEachRealDebit() = runBlocking {
        // The bank's statement: the first attempt, its reversal, the second attempt. Four alerts: one per attempt naming its reference,
        // and two more that name none.
        val stmt = statement("mar", mar(1), mar(31), listOf(
            row(mar(10), -1_250, "UPI/DR/612000000001/QUICK MART", "612000000001", 1),
            row(mar(10), 1_250, "UPI REVERSAL/612000000001", null, 2),
            row(mar(10), -1_250, "UPI/DR/612000000002/QUICK MART", "612000000002", 3)))
        alert(mar(10), -1_250, "Quick Mart", "Shopping", reference = "612000000001", hour = 11)
        alert(mar(10), -1_250, "Quick Mart", "Shopping", reference = "612000000002", hour = 11, minute = 20)
        alert(mar(10), -1_250, null, null, hour = 11, minute = 5)
        alert(mar(10), -1_250, null, null, hour = 11, minute = 25)
        rebuild(stmt)
        val out = every().filter { it.amountMinor == -125_000L }
        assertEquals(4, out.size)                                       // nothing is dropped: all four are kept and shown
        val not = db.dao().notCounted().first()
        assertEquals(2, not.size)
        assertTrue(not.all { it.excluded && !it.inStatement })
        for (t in not) assertTrue(note(t.id)!!.endsWith(Ingest.NOT_IN_STATEMENT))
        assertEquals(2, counted().count { it.amountMinor == -125_000L })  // X twice, not four times
        assertTrue(counted().filter { it.amountMinor == -125_000L }.all { it.inStatement })
        val withExtras = db.homeDao().spend(listOf("2026-03")).first()
        // Two real debits are counted (X twice, not four times) and the reversal nets one of them off: X spent in the end, as the bank's balance moved.
        assertEquals(125_000L, withExtras)

        // The same month with only the two alerts the statement confirms: every figure is the same.
        db.clearAllTables(); n = 0
        alert(mar(10), -1_250, "Quick Mart", "Shopping", reference = "612000000001", hour = 11)
        alert(mar(10), -1_250, "Quick Mart", "Shopping", reference = "612000000002", hour = 11, minute = 20)
        rebuild(stmt)
        assertEquals(db.homeDao().spend(listOf("2026-03")).first(), withExtras)
    }

    @Test fun anAlertOnTheLastDayIsJudgedByTheNextStatement() = runBlocking {
        alert(mar(31), -700, "Corner Depot", "Groceries")
        rebuild(march, april)
        val t = every().single()
        assertTrue(t.excluded); assertTrue(counted().isEmpty())
        assertTrue(note(t.id)!!.contains("Not in your bank's statement"))
    }

    @Test fun anAlertOnTheLastDayWithNoNextStatementIsStillCounted() = runBlocking {
        alert(mar(31), -700, "Corner Depot", "Groceries")
        rebuild(march)                                                  // April's statement has not come: a gap proves nothing
        val t = counted().single()
        assertFalse(t.excluded)
        assertFalse(note(t.id).orEmpty().contains("not counted"))
    }

    @Test fun aGapBetweenStatementsProvesNothing() = runBlocking {
        alert(mar(29), -700, "Corner Depot", "Groceries")
        rebuild(march, statement("apr", LocalDate.of(2026, 4, 2), LocalDate.of(2026, 4, 30)))   // 1 April is in no statement
        assertFalse(counted().single().excluded)
    }

    @Test fun anAlertInsideAStatementThatDoesNotAddUpIsCounted() = runBlocking {
        alert(mar(12), -700, "Corner Depot", "Groceries")
        rebuild(statement("mar", mar(1), mar(31), balanced = false), statement("apr", LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 30), balanced = null))
        val t = counted().single()
        assertFalse(t.excluded); assertNull(note(t.id))
    }

    @Test fun anAlertAfterTheNewestStatementIsUntouched() = runBlocking {
        alert(LocalDate.of(2026, 4, 5), -700, "Corner Depot", "Groceries")
        rebuild(march)
        val t = counted().single()
        assertFalse(t.excluded); assertNull(note(t.id))
    }

    @Test fun aCardAlertIsNotJudgedByAnotherAccountsStatement() = runBlocking {
        alert(mar(12), -700, "Cafe Aroma", "Eating out", last4 = "7788", kind = "card")
        alert(mar(2), -100, "Green Leaf", "Eating out")                 // the bank account, so its statement has an account to belong to
        rebuild(march, april)
        val card = every().single { it.masked == "7788" }
        assertFalse(card.excluded); assertNull(note(card.id))
        assertTrue(every().single { it.masked == "4821" }.excluded)     // the bank's own unconfirmed alert is judged
    }

    // ---- Counted nowhere ----

    /** Two payments to a gym in January and February, and in March two alerts the March statement does not have. */
    private suspend fun gymLedger(phantoms: Boolean) {
        alert(LocalDate.of(2026, 1, 10), -999, "Iron Gym", "Health")
        alert(LocalDate.of(2026, 2, 10), -999, "Iron Gym", "Health")
        alert(mar(4), 40_000, "Kaveri Works", "Salary")
        alert(mar(6), -300, "Green Leaf", "Eating out")
        if (phantoms) {
            alert(mar(10), -999, "Iron Gym", "Health")                  // the third month would make it regular money
            alert(mar(14), -450, null, null)                            // names nobody: it would wait in Review
        }
        gymBuild()
    }
    private suspend fun gymBuild() =
        rebuild(statement("mar", mar(1), mar(31), listOf(row(mar(4), 40_000, "NEFT KAVERI WORKS", number = 1), row(mar(6), -300, "UPI GREEN LEAF", number = 2))), april)

    /** Every figure the app shows that is made by adding transactions up, for March 2026. */
    private suspend fun figures(): Map<String, Any?> {
        val months = listOf("2026-03")
        val rows = counted()
        val account = db.dao().accounts().first().single { it.masked == "4821" }
        val mine = db.dao().accountTxns(account.id).first().filter { it.cashflowMonth == "2026-03" }
        val flow = CashFlow.of(db.homeDao().flowRows(months).first())
        // Everything tagged, as the owner might tag a trip.
        val extras = every().associate { it.id to app.passbook.ui.TxnExtras.Extra(tags = listOf("Trip")) }
        val today = LocalDate.of(2026, 3, 31)
        return linkedMapOf(
            "home spent" to db.homeDao().spend(months).first(),
            "spent from rows" to Spending.ofRows(rows.filter { it.cashflowMonth == "2026-03" }),
            "cash in" to flow.inMinor, "cash out" to flow.outMinor, "cash counts" to (flow.inCount to flow.outCount),
            "categories" to db.homeDao().breakdown(months).first().map { it.name to it.totalMinor },
            "budget used" to Spending.total(db.homeDao().spendRows(months).first()),
            "category rows" to db.homeDao().spendTxns(months, null).first().size,
            "largest moves" to db.homeDao().flowTxns(months).first().size,
            "account in" to mine.filter { it.amountMinor > 0 }.sumOf { it.amountMinor }, "account out" to mine.filter { it.amountMinor < 0 }.sumOf { it.amountMinor },
            "tag" to app.passbook.ui.Tags.groups(rows, extras).single().rows.sumOf { it.amountMinor },
            "regular out" to app.passbook.data.Recurring.find(rows, outgoing = true, today = today).map { it.name },
            "payees" to app.passbook.ui.Payees.groups(rows).map { it.name to it.totalMinor },
            "tax year" to app.passbook.data.TaxYear.lines(rows, emptyList(), 2025).map { it.title to it.totalMinor },
            "search payees" to app.passbook.ui.Finder.search("gym", every(), extras, emptyList(), emptyList()).payees.map { it.name to it.totalMinor },
            "attention" to db.dao().attentionCount().first(),
            "review" to app.passbook.ui.ReviewQueue.waiting(rows, emptySet()).size,
            "balance" to (account.balanceMinor to account.balanceSource),
        )
    }

    @Test fun anAlertThatIsNotCountedIsInNoTotalAndLeavesTheBalanceAlone() = runBlocking {
        gymLedger(phantoms = false)
        val without = figures()
        val ids = every().map { it.id }.toSet()
        db.clearAllTables(); n = 0
        gymLedger(phantoms = true)
        assertEquals(2, db.dao().notCounted().first().size)
        val with = figures()
        for (k in without.keys) assertEquals(k, without[k], with[k])
        // The other transactions keep the ids they have without the two.
        assertEquals(ids, every().filter { !it.excluded }.map { it.id }.toSet())
        // Search still finds them.
        val found = app.passbook.ui.Finder.search("gym", every(), emptyMap(), emptyList(), emptyList()).txns
        assertTrue(found.any { it.excluded })
    }

    @Test fun theOwnerCanCountItAnywayAndTheChoiceSurvivesARebuild() = runBlocking {
        gymLedger(phantoms = true)
        val gym = every().single { it.excluded && it.payee == "Iron Gym" }
        val spentBefore = db.homeDao().spend(listOf("2026-03")).first()
        db.dao().countAnyway(gym.id)
        fun check(counted: Boolean) = runBlocking {
            val t = every().single { it.id == gym.id }
            assertEquals(!counted, t.excluded); assertEquals(counted, t.countedByYou)
            assertEquals(spentBefore + if (counted) 99_900L else 0L, db.homeDao().spend(listOf("2026-03")).first())
            assertEquals(counted, counted().any { it.id == gym.id })
        }
        check(true)
        gymBuild(); check(true)                                         // kept across a rebuild, on the same id
        db.dao().dontCount(gym.id); check(false)
        gymBuild(); check(false)
        assertEquals(gym.id, every().single { it.excluded && it.payee == "Iron Gym" }.id)
    }
}
