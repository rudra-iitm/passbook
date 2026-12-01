package app.passbook.gmail

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.data.Email
import app.passbook.data.PassbookDb
import app.passbook.statements.StatementDb
import app.passbook.statements.StatementDoc
import app.passbook.statements.Statements
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/** Canara alerts and Canara pass sheets read on the phone, through the whole ledger build. Every name, number and amount is invented. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CanaraPassSheetLedgerTest {
    private lateinit var db: PassbookDb
    private lateinit var sdb: StatementDb
    private val zone = ZoneId.of("Asia/Kolkata")
    private val sender = "canarabank@canarabank.com"
    private val hello = "Dear Customer, Thanking you for banking with Canara Bank. "
    private var n = 0

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PassbookDb::class.java).allowMainThreadQueries().build()
        sdb = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StatementDb::class.java).allowMainThreadQueries().build()
    }
    @After fun close() { db.close(); sdb.close() }

    private fun at(y: Int, m: Int, d: Int, h: Int, mi: Int = 0) = LocalDate.of(y, m, d).atTime(h, mi).atZone(zone).toInstant().toEpochMilli()

    private suspend fun alert(received: Long, body: String) {
        val e = Email(id = "k${++n}", sender = sender, senderName = "Canara Bank", subject = "UPI Transaction Alert", receivedAt = received, body = hello + body, hasAttachment = false, kind = "candidate", amountMinor = null, accountLast4 = null)
        db.dao().insertEmails(listOf(e))
        db.dao().insertReadings(listOf(app.passbook.ai.Verify.fromRules(e)!!))
    }

    private suspend fun sheet(id: String, received: Long, text: String) =
        sdb.dao().upsert(StatementDoc(id, id, sender, "E- Pass Sheet For Your Account Number: XXXXXXXX9372", "$id.pdf", received, null, StatementDoc.TEXT, pages = 1, text = text, accountKind = "bank", last4 = "9372"))

    private fun reference(id: Long): String? = db.query("SELECT reference FROM Txn WHERE id = ?", arrayOf<Any?>(id)).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null }

    private suspend fun build(): Ingest.Result {
        Statements.read(sdb.dao(), key = null, model = "gemini-x", sendToCloud = false)
        val statements = Statements.forLedger(sdb.dao())
        return Ingest.rebuild(db.dao(), statements)!!
    }

    private suspend fun theMonth() {
        alert(at(2026, 8, 31, 22, 15), "An amount of INR 12,000.00 has been CREDITED on 31/08/2026 to your account XXX372 from HARSH VA with UPI Ref No.:703418295561. Total Available Balance INR 42,412.80.If you are not expecting this credit")
        alert(at(2026, 8, 31, 23, 41), "An amount of INR 15,640.00 has been DEBITED on 31/08/2026 from your account XXX372 to GREEN LEAF with UPI Ref No.:703418295562. Total Available Balance INR 26,772.80.To report fraud")
        // No payee and no reference: only its amount and day can find its row.
        alert(at(2026, 9, 8, 14), "An amount of INR 9,800.00 has been DEBITED to your account XXX372 on 08/09/2026. Total Avail.bal INR 16,972.80.To report fraud")
        // After the second pass sheet closed.
        alert(at(2026, 10, 2, 9), "An amount of INR 100.00 has been DEBITED on 02/10/2026 from your account XXX372 to TEA STALL with UPI Ref No.:703418296002. Total Available Balance INR 17,604.80.To report fraud")
        sheet("first", at(2026, 9, 15, 20), FIRST)
        sheet("second", at(2026, 9, 30, 20), SECOND)
    }

    @Test fun alertsAreConfirmedAndOnlyTheRowsNoAlertAnnouncedAreAddedOnce() = runBlocking {
        theMonth()
        val r = build()
        val txns = db.dao().allTxns().first()
        assertEquals(7, txns.size)
        assertEquals(3, r.matched["first"]); assertEquals(2, r.added["first"])
        assertEquals(null, r.matched["second"]); assertEquals(1, r.added["second"])
        assertEquals(1, txns.count { it.amountMinor == -25_000L })                        // the boundary-day row printed on both sheets
        assertTrue(txns.single { it.amountMinor == 1_200_000L }.inStatement)
        assertTrue(txns.single { it.amountMinor == -1_564_000L }.inStatement)
        assertFalse(txns.single { it.amountMinor == -10_000L }.inStatement)
        assertEquals("Canara Bank", txns.single { it.amountMinor == -1_800L }.payee)
    }

    @Test fun oneAccountWhoseBalanceTheStatementConfirmsAndALaterAlertMoves() = runBlocking {
        theMonth()
        build()
        val a = db.dao().accounts().first().single()
        assertEquals("9372", a.masked)
        assertEquals(1_760_480L, a.balanceMinor)
        assertEquals(LocalDate.of(2026, 10, 1).atStartOfDay(zone).toInstant().toEpochMilli() - 1, a.reconciledTo)
    }

    @Test fun anAlertThatNamedNobodyGainsTheStatementsPayeeAndReference() = runBlocking {
        theMonth()
        build()
        val t = db.dao().allTxns().first().single { it.amountMinor == -980_000L }
        assertTrue(t.inStatement)
        assertEquals("Some Builders Ac", t.payee); assertEquals("CNRBH00512093384", reference(t.id))
        // An alert that named its payee keeps the alert's own name.
        assertEquals("Green Leaf", db.dao().allTxns().first().single { it.amountMinor == -1_564_000L }.payee)
    }

    @Test fun theIdOfAnAlertsTransactionDoesNotMoveWhenItsStatementArrives() = runBlocking {
        theMonth()
        Ingest.rebuild(db.dao())
        val before = db.dao().allTxns().first().single { it.amountMinor == -980_000L }.id
        build()
        assertEquals(before, db.dao().allTxns().first().single { it.amountMinor == -980_000L }.id)
    }

    private fun statement(vararg rows: Ingest.StatementLine) = Ingest.Statement("s", "Canara Bank", "bank", "9372", LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 15), null, null,
        "s.pdf", at(2026, 9, 15, 20), "Sep 2026 statement", rows.toList(), readBy = "rules")
    private fun line(day: Int, minor: Long, text: String, reference: String?, txnDay: Int? = null) =
        Ingest.StatementLine(LocalDate.of(2026, 9, day), minor, text, null, null, if (reference != null) "UPI" else "OTHER", reference, null, 1, txnDay?.let { LocalDate.of(2026, 9, it) })

    @Test fun aRowAndAnAlertWithTheSameReferenceAreOnePaymentWhateverTheDay() = runBlocking {
        alert(at(2026, 9, 1, 10), "An amount of INR 500.00 has been DEBITED on 01/09/2026 from your account XXX372 to BOOK NOOK with UPI Ref No.:703418297001. Total Available Balance INR 9,500.00.To report fraud")
        Ingest.rebuild(db.dao(), listOf(statement(line(6, -50_000L, "UPI/DR/703418297001/BOOK NOOK/SBIN/", "703418297001"))))
        assertTrue(db.dao().allTxns().first().single().inStatement)
    }

    @Test fun aRowWithAnotherReferenceIsAnotherPaymentEvenOnTheNextDay() = runBlocking {
        alert(at(2026, 9, 1, 10), "An amount of INR 500.00 has been DEBITED on 01/09/2026 from your account XXX372 to BOOK NOOK with UPI Ref No.:703418297001. Total Available Balance INR 9,500.00.To report fraud")
        Ingest.rebuild(db.dao(), listOf(statement(line(2, -50_000L, "UPI/DR/703418297002/BOOK NOOK/SBIN/", "703418297002"))))
        val txns = db.dao().allTxns().first()
        assertEquals(2, txns.size); assertEquals(1, txns.count { it.inStatement })
    }

    @Test fun anAlertWithNoReferenceMeetsItsRowByTheDayThePaymentWasMade() = runBlocking {
        alert(at(2026, 9, 1, 10), "An amount of INR 777.00 has been DEBITED to your account XXX372 on 01/09/2026. Total Avail.bal INR 9,223.00.To report fraud")
        // Posted four days later, but the narration prints the day it was made.
        Ingest.rebuild(db.dao(), listOf(statement(line(5, -77_700L, "UPI/DR/703418297003/CAFE/", "703418297003", txnDay = 1))))
        val t = db.dao().allTxns().first().single()
        assertTrue(t.inStatement); assertEquals("703418297003", reference(t.id))
    }

    companion object {
        val FIRST = """
e-Pass Sheet
(Report is generated for the period from 01-Sep-2026 to 15-Sep-2026)
Customer Name:ASHA VERMA Branch Name:SOMETOWN
Account Number:110100009372 Account Type:CANARA BASIC SAVINGS BANK DEPOSIT ACCOUN
Report Generated On:15-Sep-2026 Currency:INDIAN RUPEES
Opening Balance 30412.80
UPI/CR/703418295561/HARSH
VA/HDFC/**H4410@AXL/PAYMENT
01-Sep-2026 12000.00 42412.80
//AXL6D20F1C9B84E4A37A2E5D1C0B93F7E21/31/0
8/2026 22:14:09 Cheque No.:703418295561
UPI/DR/703418295562/GREEN
LEAF/UTIB/**77120@AXL/PAYMENT
01-Sep-2026 15640.00 26772.80
//AXL1F0E9D8C7B6A5F4E3D2C1B0A9F8E7D6C/31/08
/2026 23:40:51 Cheque No.:703418295562
NEFT DR-CNRBH00512093384-HDFC0007731-
08-Sep-2026 9800.00 16972.80
SOME BUILDERS AC-
08-Sep-2026 NEFT SC Cheque No.:0 18.00 16954.80
UPI/DR/703418295599/CORNER
DEPOT/SBIN/**CORNER9@OKSBI/PAYMENT
15-Sep-2026 250.00 16704.80
//OKS7A1B2C3D/15/09/2026 10:02:11
Cheque No.:703418295599

Opening Balance:30412.80 Dr Count:4 Dr Amount:25708
Closing Balance:16704.80 Cr Count:1 Cr Amount:12000
COMPUTER OUTPUT DOES NOT REQUIRE SIGNATURE
---------------End of Statement---------------
""".trimStart()

        val SECOND = """
e-Pass Sheet
(Report is generated for the period from 15-Sep-2026 to 30-Sep-2026)
Customer Name:ASHA VERMA Branch Name:SOMETOWN
Account Number:110100009372 Account Type:CANARA BASIC SAVINGS BANK DEPOSIT ACCOUN
Report Generated On:30-Sep-2026 Currency:INDIAN RUPEES
Opening Balance 16954.80
UPI/DR/703418295599/CORNER
DEPOT/SBIN/**CORNER9@OKSBI/PAYMENT
15-Sep-2026 250.00 16704.80
//OKS7A1B2C3D/15/09/2026 10:02:11
Cheque No.:703418295599
UPI/CR/703418295620/MEERA
JOSH/PUNB/**M1200@OKAXIS/UPI
20-Sep-2026 1000.00 17704.80
//AXI9C8B7A6/20/09/2026 09:30:00
Cheque No.:703418295620

Opening Balance:16954.80 Dr Count:1 Dr Amount:250
Closing Balance:17704.80 Cr Count:1 Cr Amount:1000
COMPUTER OUTPUT DOES NOT REQUIRE SIGNATURE
---------------End of Statement---------------
""".trimStart()
    }
}
