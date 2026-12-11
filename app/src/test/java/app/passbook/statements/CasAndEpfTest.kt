package app.passbook.statements

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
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

/**
 * Two more money PDFs read like a holdings statement: the consolidated account statement (CAS) a depository sends each month, which
 * lists every demat holding and fund folio whichever broker they are with, and an EPF passbook the owner downloads and adds.
 * Gemini is a stand-in here: nothing is sent anywhere. Every holder, ISIN, employer and amount is invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CasAndEpfTest {
    private lateinit var db: StatementDb
    private val sent = ArrayList<String>()
    @Before fun open() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StatementDb::class.java).allowMainThreadQueries().build(); sent.clear() }
    @After fun close() { db.close(); Statements.cloud = Statements.realCloud }

    private fun answering(vararg answers: String) { var i = 0; Statements.cloud = { _, _, prompt -> sent += prompt; answers[minOf(i++, answers.size - 1)] } }
    private fun doc(id: String, sender: String, kind: String, text: String, institution: String? = null, receivedAt: Long = 1) =
        StatementDoc(id, id.substringBefore(":"), sender, "Statement", "s.pdf", receivedAt, null, StatementDoc.TEXT, pages = 1, text = text, accountKind = kind, institution = institution)

    // ---- CAS

    private val cas = """
        NSDL Consolidated Account Statement for the month of November 2026      PAN: ABCPE1234F
        Demat Account with ZENITH BROKING   DP ID / Client ID : 1208160012345678
        ISIN          Security                 Quantity    Price      Value
        INE000B01010  BANYAN FORGE LIMITED     10          738.45     7,384.50
        INF000E01017  ZENITH NIFTY ETF         20          252.35     5,047.00
        Demat Account with CEDAR SECURITIES   DP ID / Client ID : 1301440098765432
        INE000B01010  BANYAN FORGE LIMITED     5           738.45     3,692.25
        Mutual Fund Folios
        INF000A01011  ZENITH FLEXI CAP FUND - DIRECT - GROWTH   Folio 9988776655  100.000  94.8149  9,481.49
        Grand Total  25,605.24     Holdings as on 30-11-2026
    """.trimIndent()
    private val casAnswer = """{"as_on": "2026-11-30", "total_value": "25,605.24", "holdings": [
        {"isin": "INE000B01010", "name": "BANYAN FORGE LIMITED", "quantity": "10", "rate": "738.45", "value": "7,384.50"},
        {"isin": "INF000E01017", "name": "ZENITH NIFTY ETF", "quantity": "20", "rate": "252.35", "value": "5,047.00"},
        {"isin": "INE000B01010", "name": "BANYAN FORGE LIMITED", "quantity": "5", "rate": "738.45", "value": "3,692.25"},
        {"isin": "INF000A01011", "name": "ZENITH FLEXI CAP FUND - DIRECT - GROWTH", "quantity": "100.000", "rate": "94.8149", "value": "9,481.49"}]}"""

    @Test fun aCasIsKnownByItsSendersOwnAddress() {
        assertEquals("NSDL CAS", Cas.institution("nsdl-cas@nsdl.co.in")); assertEquals("CDSL CAS", Cas.institution("ecas@cdslindia.co.in"))
        assertEquals("CAMS and KFintech CAS", Cas.institution("donotreply@camsonline.com"))
        assertNull("a lookalike is not a depository", Cas.institution("cas@nsdl.co.in.example.com")); assertNull(Cas.institution("alerts@kaveribank.example"))
        assertTrue(Cas.query(90).let { it.contains("has:attachment") && it.contains("nsdl") && it.contains("cdsl") && it.contains("newer_than:90d") })
    }

    @Test fun aCasIsReadIntoHoldingsWithASharesHeldInTwoDematsAddedTogether() = runBlocking {
        db.dao().upsert(doc("c1:0", "nsdl-cas@nsdl.co.in", Statements.HOLDINGS, cas))
        answering(casAnswer)
        assertNull(Statements.readHoldings(db.dao(), "key", "model", sendToCloud = true))
        val d = db.dao().latestHoldingsDoc().first()!!
        assertEquals(listOf("NSDL CAS", "2026-11-30", true), listOf(d.institution, d.periodTo, d.balanced))
        val held = db.dao().latestHoldingsNow().associateBy { it.isin }
        assertEquals(3, held.size)
        assertEquals("15" to 11_076_75L, held.getValue("INE000B01010").let { it.quantity to it.valueMinor })
        assertEquals("100.000" to 9_481_49L, held.getValue("INF000A01011").let { it.quantity to it.valueMinor })
        assertEquals(25_605_24L, d.closingMinor)
    }

    @Test fun theCasGoesToGeminiWithoutThePanOrTheDematAccountNumbers() = runBlocking {
        db.dao().upsert(doc("c1:0", "nsdl-cas@nsdl.co.in", Statements.HOLDINGS, cas))
        answering(casAnswer)
        Statements.readHoldings(db.dao(), "key", "model", sendToCloud = true)
        assertEquals(1, sent.size)
        listOf("ABCPE1234F", "1208160012345678", "1301440098765432", "9988776655").forEach { assertFalse("$it was sent", sent[0].contains(it)) }
        assertTrue("ISINs are what the reading is for", sent[0].contains("INE000B01010"))
    }

    @Test fun theSameLineReturnedTwiceIsCountedOnce() {
        fun h(q: String, v: Long) = CheckedHolding("INE000B01010", "BANYAN FORGE LIMITED", q.toBigDecimal(), "738.45".toBigDecimal(), v)
        assertEquals(listOf("10" to 7_384_50L), HoldingsCheck.merge(listOf(h("10", 7_384_50), h("10", 7_384_50))).map { it.quantity.toPlainString() to it.valueMinor })
        assertEquals(listOf("15" to 11_076_75L), HoldingsCheck.merge(listOf(h("10", 7_384_50), h("5", 3_692_25), h("10", 7_384_50))).map { it.quantity.toPlainString() to it.valueMinor })
    }

    /** A CAS covers every broker; one broker's own statement covers only that broker. Dated the same month, the CAS is the one shown. */
    @Test fun aCasIsPreferredToOneBrokersStatementOfAboutTheSameDate() = runBlocking {
        suspend fun read(id: String, institution: String, to: String, received: Long) = db.dao().saveHoldings(
            doc(id, "x@example", Statements.HOLDINGS, "t", institution, received).copy(status = StatementDoc.READ, periodTo = to, rows = 1),
            listOf(Holding(id, 0, "INE000B01010", institution, "1", "1", 100)))
        read("c1:0", "NSDL CAS", "2026-10-31", 1); read("g1:0", "Groww", "2026-10-31", 2)
        assertEquals("NSDL CAS", db.dao().latestHoldingsDoc().first()!!.institution)
        read("g2:0", "Groww", "2026-11-30", 3)
        assertEquals("the broker's next statement arrives days before the CAS and does not hide the other brokers", "NSDL CAS", db.dao().latestHoldingsDoc().first()!!.institution)
        assertEquals("NSDL CAS", db.dao().latestHoldingsNow().single().name)
        read("g3:0", "Groww", "2027-01-31", 4)
        assertEquals("a CAS months out of date gives way", "Groww", db.dao().latestHoldingsDoc().first()!!.institution)
    }

    @Test fun aGrowwStatementIsStillReadAsBefore() = runBlocking {
        db.dao().upsert(doc("g1:0", "noreply@groww.in", Statements.HOLDINGS, "Holdings Balance as on 30-11-2026\nINE000B01010 BANYAN FORGE-EQ 10 738.45 7,384.50\nTotal 7,384.50"))
        answering("""{"as_on": "2026-11-30", "total_value": "7,384.50", "holdings": [{"isin": "INE000B01010", "name": "BANYAN FORGE-EQ", "quantity": "10", "rate": "738.45", "value": "7,384.50"}]}""")
        Statements.readHoldings(db.dao(), "key", "model", sendToCloud = true)
        assertEquals("Groww", db.dao().latestHoldingsDoc().first()!!.institution)
    }

    // ---- EPF

    private val passbook = """
        EMPLOYEES' PROVIDENT FUND ORGANISATION            Member Passbook
        Establishment : ZENITH MILLS PRIVATE LIMITED      Member ID : DLCPM00123450000012345      UAN : 100200300400
        Wage Month   Particulars                    Employee Share   Employer Share   Pension Contribution
        Oct-2026     Cont. For Due-Month 112026      3,600            1,100            2,500
        Nov-2026     Cont. For Due-Month 122026      3,600            1,100            2,500
        Closing Balance as on 30/11/2026             4,12,340         1,26,250         1,95,000
    """.trimIndent()
    private val epfAnswer = """{"member_id": "DLCPM00123450000012345", "establishment": "ZENITH MILLS PRIVATE LIMITED", "as_on": "2026-11-30", "employee_balance": "4,12,340", "employer_balance": "1,26,250", "pension_balance": "1,95,000", "total": ""}"""

    @Test fun anEpfPassbookGivesTheEmployeesAndEmployersBalancesAndTheDayTheyAreFor() = runBlocking {
        db.dao().upsert(doc("added-1:0", Statements.ADDED, Statements.EPF, passbook, "EPFO"))
        answering(epfAnswer)
        assertNull(Statements.readEpf(db.dao(), "key", "model", sendToCloud = true))
        val e = db.dao().epfNow().single()
        assertEquals(listOf<Any?>("ZENITH MILLS PRIVATE LIMITED", "2026-11-30", 4_12_340_00L, 1_26_250_00L, 1_95_000_00L), listOf(e.establishment, e.asOn, e.employeeMinor, e.employerMinor, e.pensionMinor))
        assertEquals("the pension contribution is not a balance that can be withdrawn, so it is not in the figure", 5_38_590_00L, e.balanceMinor)
        val d = db.dao().allDocs().single()
        assertEquals(listOf<Any?>(StatementDoc.READ, "2026-11-30", 5_38_590_00L), listOf(d.status, d.periodTo, d.closingMinor))
        assertFalse("the member's number and UAN stay on the phone", sent[0].contains("00123450000012345") || sent[0].contains("100200300400"))
    }

    @Test fun aFigureThePassbookDoesNotPrintIsNotTaken() = runBlocking {
        db.dao().upsert(doc("added-1:0", Statements.ADDED, Statements.EPF, passbook, "EPFO"))
        answering(epfAnswer.replace("4,12,340", "9,12,340"))
        Statements.readEpf(db.dao(), "key", "model", sendToCloud = true)
        assertEquals(0, db.dao().epfNow().size)
        assertEquals(StatementDoc.FAILED, db.dao().allDocs().single().status)
    }

    @Test fun aPrintedTotalMustBeTheTwoSharesAddedUp() {
        fun parsed(total: String) = ParsedEpf("M1", "ZENITH MILLS", "2026-11-30", "4,12,340", "1,26,250", "", total)
        assertEquals(5_38_590_00L, EpfCheck.check(parsed("5,38,590"), passbook + "\nTotal 5,38,590")!!.balanceMinor)
        assertNull(EpfCheck.check(parsed("5,48,590"), passbook + "\nTotal 5,48,590"))
        assertEquals("a total that is not printed is ignored, not trusted", 5_38_590_00L, EpfCheck.check(parsed("7,00,000"), passbook)!!.balanceMinor)
    }

    @Test fun eachMembersNewestPassbookCountsAndTwoMembersAddUp() {
        fun e(doc: String, member: String, asOn: String, employee: Long) = EpfBalance(doc, member, "X", asOn, employee * 100, 0, null)
        val all = listOf(e("a", "M1", "2026-03-31", 100), e("b", "M1", "2026-11-30", 160), e("c", "M2", "2025-06-30", 40))
        assertEquals(listOf("b", "c"), Epf.current(all).map { it.docId })
        assertEquals(200_00L, Epf.totalMinor(all))
        assertEquals(LocalDate.of(2025, 6, 30), Epf.asOn(all))
    }

    @Test fun withoutAKeyOrWithSendingOffNothingIsSentAndThePassbookWaits() = runBlocking {
        db.dao().upsert(doc("added-1:0", Statements.ADDED, Statements.EPF, passbook, "EPFO"))
        answering(epfAnswer)
        assertNull(Statements.readEpf(db.dao(), null, "model", sendToCloud = true))
        assertEquals(Statements.notReadWhy(hasKey = true, sendStatements = false), Statements.readEpf(db.dao(), "key", "model", sendToCloud = false))
        assertEquals(0, sent.size); assertEquals(StatementDoc.TEXT, db.dao().allDocs().single().status)
    }
}
