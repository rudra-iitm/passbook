package app.passbook.statements

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** A Canara pass sheet is read on the phone, with no Gemini key and with sending statements switched off. Every value is invented. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CanaraPassSheetReadTest {
    private lateinit var db: StatementDb
    private val dao get() = db.dao()
    private val canara = "canarabank@canarabank.com"

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StatementDb::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }

    private fun opened(id: String, text: String, sender: String = canara, status: String = StatementDoc.TEXT) =
        StatementDoc(id, id, sender, "E- Pass Sheet For Your Account Number: XXXXXXXX9372", "statement.pdf", 1_000L, null, status, pages = 2, text = text, accountKind = "bank", last4 = "9372")

    @Test fun aPassSheetIsReadOnThePhoneWithNoKeyAndNothingSent() = runBlocking {
        dao.upsert(opened("c:0", PassSheets.C))
        val (read, why) = Statements.read(dao, key = null, model = "gemini-x", sendToCloud = false)
        assertEquals(1, read); assertNull(why)
        val d = dao.allDocs().single()
        assertEquals(StatementDoc.READ, d.status)
        assertEquals("Canara Bank", d.institution); assertEquals("bank", d.accountKind); assertEquals("9372", d.last4)
        assertEquals("2026-06-30", d.periodFrom); assertEquals("2026-07-15", d.periodTo)
        assertEquals(731_562L, d.openingMinor); assertEquals(2_293_017L, d.closingMinor)
        assertEquals(true, d.balanced); assertEquals(8, d.rows); assertEquals(0, d.dropped)
        assertTrue(Statements.readByRules(d)); assertTrue(d.note!!.contains("nothing was sent to Gemini"))
        val rows = dao.allRows()
        assertEquals((0..7).toList(), rows.map { it.idx })
        val first = rows[0]
        assertEquals("2026-06-30", first.day); assertEquals(1_850_000L, first.amountMinor); assertEquals(2_581_562L, first.balanceMinor)
        assertEquals("Nikhil Sa", first.payee); assertEquals("507218364920", first.reference); assertEquals("UPI", first.mode); assertTrue(first.chained)
        assertEquals("Other income", rows[3].category); assertEquals("Fees and charges", rows[7].category); assertEquals(-1_800L, rows[7].amountMinor)
    }

    @Test fun otherStatementsStillWaitAndSayWhy() = runBlocking {
        dao.upsert(opened("c:0", PassSheets.C)); dao.upsert(opened("x:0", "ACCOUNT 1234 statement rows", sender = "alerts@hdfcbank.bank.in"))
        val (read, why) = Statements.read(dao, key = null, model = "gemini-x", sendToCloud = false)
        assertEquals(1, read); assertEquals(Statements.notReadWhy(hasKey = false, sendStatements = false), why)
        assertEquals(StatementDoc.TEXT, dao.allDocs().single { it.id == "x:0" }.status)
    }

    @Test fun passSheetTextFromAnotherSenderIsNotReadByCanarasRules() = runBlocking {
        dao.upsert(opened("f:0", PassSheets.C, sender = "statements@bank.example"))
        Statements.read(dao, key = null, model = "gemini-x", sendToCloud = false)
        assertEquals(StatementDoc.TEXT, dao.allDocs().single().status)
        assertFalse(Statements.readsOnPhone(dao.allDocs().single()))
    }

    @Test fun aWaitingPassSheetIsNotSaidToNeedAKey() {
        val d = opened("c:0", PassSheets.C)
        assertTrue(Statements.readsOnPhone(d))
        assertNull(Statements.notReadWhy(hasKey = false, sendStatements = false, waiting = listOf(d)))
        val other = opened("x:0", "rows", sender = "alerts@hdfcbank.bank.in")
        assertEquals(Statements.notReadWhy(hasKey = false, sendStatements = false), Statements.notReadWhy(hasKey = false, sendStatements = false, waiting = listOf(d, other)))
    }

    @Test fun aPassSheetReadEarlierByGeminiIsReadAgainByTheRules() = runBlocking {
        dao.saveReading(opened("c:0", PassSheets.C, status = StatementDoc.READ).copy(institution = "Canara Bank", balanced = false, rows = 1),
            listOf(StatementRow(docId = "c:0", idx = 0, day = "2026-06-30", amountMinor = -1_850_000L, description = "misread", payee = null, category = null, mode = null, reference = null, balanceMinor = null, chained = false)))
        Statements.read(dao, key = null, model = "gemini-x", sendToCloud = false)
        val d = dao.allDocs().single()
        assertEquals(true, d.balanced); assertEquals(8, dao.allRows().size); assertEquals(1_850_000L, dao.allRows()[0].amountMinor)
        // Once read by the rules it is not read again at every sync.
        assertEquals(0, Statements.read(dao, key = null, model = "gemini-x", sendToCloud = false).first)
    }

    @Test fun aRowWhoseDirectionIsNotProvedIsLeftOutAndTheStatementSaysSo() = runBlocking {
        dao.upsert(opened("c:0", PassSheets.C.replace("03-Jul-2026 97.00 7652.62", "03-Jul-2026 97.00 7662.62")))
        Statements.read(dao, key = null, model = "gemini-x", sendToCloud = false)
        val d = dao.allDocs().single()
        assertEquals(false, d.balanced); assertEquals(7, d.rows); assertEquals(1, d.dropped)
        assertTrue(d.note!!, d.note!!.contains("row 4"))
        assertEquals(listOf(0, 1, 2, 4, 5, 6, 7), dao.allRows().map { it.idx })
    }

    @Test fun theLedgerSeesTheRulesAndTheDayEachPaymentWasMade() = runBlocking {
        dao.upsert(opened("c:0", PassSheets.C))
        Statements.read(dao, key = null, model = "gemini-x", sendToCloud = false)
        val s = Statements.forLedger(dao).single()
        assertEquals("rules", s.readBy); assertEquals("9372", s.last4); assertEquals(true, s.balanced)
        assertEquals(LocalDate.of(2026, 6, 29), s.rows[0].txnDay)
        assertEquals(LocalDate.of(2026, 6, 30), s.rows[0].day)
        assertNull(s.rows[3].txnDay)
        assertNotNull(s.rows[0].reference)
    }
}
