package app.passbook.statements

import app.passbook.gmail.Extract
import app.passbook.gmail.Gmail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** Canara Bank's "E- Pass Sheet" emails: statements with a password-protected PDF. Every name, number and amount here is invented. */
class CanaraPassSheetTest {
    private val subject = "E- Pass Sheet For Your Account Number: XXXXXXXX9372"
    private val body = "Dear Customer, Thank you for banking with us. Your account Pass sheet is now available through E Mail in password protected PDF format. The password for opening the PDF is your Customer ID . Your account details are attached."

    @Test fun aPassSheetWithItsPdfIsAStatementOfThatAccount() {
        val r = Extract.read(subject, body, hasAttachment = true)
        assertEquals("statement", r.kind); assertEquals("9372", r.last4)
        assertEquals("bank" to "9372", Statements.subjectAccount(subject))
        assertNull(Statements.subjectAccount("Customer Satisfaction Survey"))
    }

    @Test fun gmailIsAskedForPassSheetsToo() {
        val q = Gmail.statementQuery(400)
        assertTrue(q, q.contains("subject:(statement OR \"pass sheet\")"))
        assertTrue(q, q.contains("has:attachment filename:pdf"))
    }

    @Test fun theOwnerIsToldThePasswordIsTheCustomerId() {
        val hint = Statements.passwordHint(body)!!
        assertTrue(hint, hint.contains("Customer ID"))
        // Where the email itself says nothing about the password, Canara's own rule is said.
        assertEquals("Canara Bank's statements open with your Customer ID.", Statements.hintFor("canarabank@canarabank.com", "Dear Customer, please find attached."))
        assertNull(Statements.hintFor("alerts@kotak.com", "Dear Customer, please find attached."))
    }

    // ---- Reading the PDF's text on the phone ----

    private fun parse(text: String) = CanaraPassSheet.parse(text)!!

    @Test fun theCurrentLayoutIsReadAndAddsUp() {
        val p = parse(PassSheets.C)
        assertEquals(LocalDate.of(2026, 6, 30), p.from); assertEquals(LocalDate.of(2026, 7, 15), p.to)
        assertEquals("110100009372", p.account); assertEquals("9372", p.last4)
        assertEquals(731_562L, p.openingMinor); assertEquals(2_293_017L, p.closingMinor)
        assertEquals(3, p.drCount); assertEquals(5, p.crCount)
        assertEquals(10_569_300L, p.drMinor); assertEquals(12_130_755L, p.crMinor)
        assertEquals(8, p.rows.size)
        assertTrue(p.why, p.balanced); assertNull(p.why)
        assertEquals((1..8).toList(), p.rows.map { it.number })
        assertEquals(listOf(1_850_000L, -2_146_000L, 320_000L, 9_700L, 75_000L, 9_876_055L, -8_421_500L, -1_800L), p.rows.map { it.amountMinor })
        assertEquals(listOf(2_581_562L, 435_562L, 755_562L, 765_262L, 840_262L, 10_716_317L, 2_294_817L, 2_293_017L), p.rows.map { it.balanceMinor })
        assertTrue(p.rows.all { it.chained })
    }

    @Test fun aUpiRowNamesItsPayeeAcrossTheLineBreakAndItsReference() {
        val r = parse(PassSheets.C).rows[0]
        assertEquals(LocalDate.of(2026, 6, 30), r.day)
        assertEquals("NIKHIL SA", r.payee); assertEquals("507218364920", r.reference); assertEquals("UPI", r.mode)
        assertTrue(r.description, r.description.startsWith("UPI/CR/507218364920/NIKHIL SA/ICIC/"))
        assertTrue(r.description, r.description.endsWith("Cheque No.:507218364920"))
        assertEquals("KOMAL TR", parse(PassSheets.C).rows[1].payee)
    }

    @Test fun theTimeOfThePaymentIsFoundThoughTheLineBreakCutsItsDate() {
        val rows = parse(PassSheets.C).rows
        // Posted on the 30th, made on the evening of the 29th.
        assertEquals(LocalDateTime.of(2026, 6, 29, 21, 7, 44), rows[0].at)
        assertEquals(LocalDateTime.of(2026, 6, 29, 21, 9, 2), rows[1].at)
        assertEquals(LocalDateTime.of(2026, 7, 1, 22, 41, 5), rows[2].at)
        assertEquals(LocalDate.of(2026, 7, 2), rows[2].day)
        assertNull(rows[3].at)
        // The same time is found again from the stored description alone, as the ledger needs it.
        assertEquals(rows[0].at, CanaraPassSheet.stamp(rows[0].description))
    }

    @Test fun interestIsTheBanksAndHasNoChequeNumber() {
        val r = parse(PassSheets.C).rows[3]
        assertEquals("SBINT FOR THE PERIOD FROM28-MAR-26 TO 27- JUN-26", r.description)
        assertEquals("Canara Bank", r.payee); assertEquals("Other income", r.category); assertEquals("OTHER", r.mode); assertNull(r.reference)
        // Nothing in its words says which way it went: the running balance alone proves it is money in.
        assertEquals(9_700L, r.amountMinor); assertTrue(r.chained)
    }

    @Test fun impsAndNeftRowsNameTheOtherPartyAndTheirReference() {
        val rows = parse(PassSheets.C).rows
        assertEquals("ORBIT FINS", rows[4].payee); assertEquals("IMPS", rows[4].mode); assertEquals("309871456120", rows[4].reference)
        assertEquals("ZENITH--LMX SYSTEMS CONSULTANCY", rows[5].payee); assertEquals("NEFT", rows[5].mode); assertEquals("SBINH02218473390", rows[5].reference)
        assertEquals("SOME TRADERS AC", rows[6].payee); assertEquals("NEFT", rows[6].mode); assertEquals("CNRBH00391827465", rows[6].reference)
        assertEquals("NEFT DR-CNRBH00391827465-KKBK0006612- SOME TRADERS AC-", rows[6].description)
    }

    @Test fun aRowPrintedOnOneLineIsABankCharge() {
        val r = parse(PassSheets.C).rows[7]
        assertEquals(LocalDate.of(2026, 7, 6), r.day)
        assertEquals("NEFT SC Cheque No.:0", r.description)
        assertEquals(-1_800L, r.amountMinor); assertEquals("Canara Bank", r.payee); assertEquals("Fees and charges", r.category); assertEquals("OTHER", r.mode)
        assertNull(r.reference)
    }

    @Test fun theOlderLayoutWithTwoDigitYearsAndColumnTagsIsRead() {
        val p = parse(PassSheets.A)
        assertEquals(LocalDate.of(2025, 12, 17), p.from); assertEquals(LocalDate.of(2025, 12, 31), p.to); assertEquals("9372", p.last4)
        assertEquals(221_037L, p.openingMinor); assertEquals(227_937L, p.closingMinor)
        assertTrue(p.why, p.balanced)
        assertEquals(listOf(-6_500L, 12_000L, 1_400L), p.rows.map { it.amountMinor })
        assertEquals(listOf(LocalDate.of(2025, 12, 21), LocalDate.of(2025, 12, 24), LocalDate.of(2025, 12, 28)), p.rows.map { it.day })
        val shop = p.rows[0]
        assertEquals("STOREKEEP R", shop.payee); assertEquals("461829037755", shop.reference); assertEquals(LocalDateTime.of(2025, 12, 21, 18, 12, 40), shop.at)
        // The page break put a form feed in front of this row's first line; "Cheque" and "No:" were split over two lines.
        val credit = p.rows[1]
        assertEquals("SOMEBODY", credit.payee); assertEquals("220746193884", credit.reference); assertEquals(LocalDateTime.of(2025, 12, 24, 3, 15, 27), credit.at)
        assertTrue(credit.description, credit.description.startsWith("UPI/CR/220746193884/SOMEBODY/CNRB/"))
        assertTrue(credit.description, credit.description.endsWith("Cheque No:220746193884"))
        assertFalse(credit.description.contains('\u000C'))
        assertEquals("SBINT FOR THE PERIOD FROM28-SEP-25 TO 27- DEC-25 Cheque No:", p.rows[2].description)
        assertNull(p.rows[2].reference)
    }

    @Test fun theMidYearLayoutWithTagsAndAPaiseTotalIsRead() {
        val p = parse(PassSheets.B)
        assertTrue(p.why, p.balanced)
        assertEquals(184_956L, p.drMinor); assertEquals(30_000L, p.crMinor)
        assertEquals(listOf(-123_456L, 30_000L, -61_500L), p.rows.map { it.amountMinor })
        assertEquals("CORNER DEPOT", p.rows[0].payee); assertEquals("LATA VERM", p.rows[1].payee)
        // An unknown narration keeps its words and names nobody; its cheque number, split over two lines, is its reference.
        val cheque = p.rows[2]
        assertEquals("TO CLG/ARJUN NAIR Cheque No:123", cheque.description)
        assertNull(cheque.payee); assertEquals("123", cheque.reference); assertEquals("OTHER", cheque.mode)
    }

    @Test fun aFooterTotalPrintedWithoutPaiseIsAWholeRupeeAmount() {
        // "Dr Amount:105693" is 1,05,693.00 exactly; a total with paise is printed with them ("121307.55").
        assertTrue(parse(PassSheets.C).balanced)
        // A whole-rupee credit total where the rows hold paise does not add up, whether it was cut (truncation) or rounded.
        val cut = parse(PassSheets.C.replace("Cr Amount:121307.55", "Cr Amount:121307"))
        assertFalse(cut.balanced); assertTrue(cut.why, cut.why!!.contains("credit", ignoreCase = true))
        assertFalse(parse(PassSheets.C.replace("Cr Amount:121307.55", "Cr Amount:121308")).balanced)
    }

    @Test fun aBrokenChainIsNotBalancedAndNoDirectionIsGuessed() {
        // The interest row's balance misprinted: neither it nor the row after it leads on from the balance before.
        val p = parse(PassSheets.C.replace("03-Jul-2026 97.00 7652.62", "03-Jul-2026 97.00 7662.62"))
        assertFalse(p.balanced)
        assertTrue(p.why, p.why!!.contains("row 4"))
        val interest = p.rows[3]
        assertNull(interest.amountMinor); assertFalse(interest.chained); assertEquals(9_700L, interest.printedMinor)
        // The IMPS row after it is not proved by the balance either; its own words say it is a credit.
        assertEquals(75_000L, p.rows[4].amountMinor); assertFalse(p.rows[4].chained)
        // Rows before and after the break are still proved by their own balances.
        assertTrue(p.rows[2].chained); assertTrue(p.rows[5].chained)
    }

    @Test fun wordsThatContradictTheBalanceMakeTheRowUnknown() {
        val p = parse(PassSheets.C.replace("UPI/DR/774310258861/KOMAL", "UPI/CR/774310258861/KOMAL"))
        assertFalse(p.balanced); assertTrue(p.why, p.why!!.contains("row 2"))
        assertNull(p.rows[1].amountMinor)
    }

    @Test fun aColumnTagIsNotEvidenceWhenTheBalanceAndTheWordsSayOtherwise() {
        // One generation of the sheet labels every amount "[deposit]", payments out included. The running balance, the row's own
        // DR/CR word and the printed totals decide; the label does not.
        val p = parse(PassSheets.A.replace("21-Dec-25 65.00[withdrawal]", "21-Dec-25 65.00[deposit]"))
        assertTrue(p.why, p.balanced); assertEquals(-6_500L, p.rows[0].amountMinor)
    }

    @Test fun aSheetWhoseEveryAmountIsLabelledDepositAndWhoseHeaderRepeatsIsRead() {
        val all = PassSheets.A.replace("[withdrawal] ", "[deposit] ").replace("Txn Date Txn Description Debit Credit Balance", "Date Particulars Debit Amount Credit Amount Balance")
        // The column header is printed again at the top of the next page, in the middle of the rows.
        val text = all.replaceFirst("\nUPI/".toRegex(), "\nUPI/").let { t -> val i = t.indexOf("\nUPI/", t.indexOf("[balance]\n") + 1); if (i < 0) t else t.substring(0, i) + "\nDate Particulars Debit Amount Credit Amount Balance" + t.substring(i) }
        val p = parse(text)
        assertTrue(p.why, p.balanced)
        assertEquals(parse(PassSheets.A).rows.map { it.amountMinor }, p.rows.map { it.amountMinor })
        assertTrue(p.rows.none { it.description.contains("Particulars") })
    }

    private fun reversalSheet(footer: String) = """
e-Pass Sheet
(Report is generated for the period from 17-Jan-2026 to 31-Jan-2026)
Customer Name : ASHA VERMA
Account Number : 110100009372
Report Generated on : 01-Feb-2026 Branch : SOMETOWN
Txn Date Txn Description Debit Credit Balance
OPENING_BALANCE 1000.00[balance]
UPI/DR/461829037001/STORE
K/FDRL/**31904@FBPE/PAY TO
20-Jan-26 400.00[withdrawal] 600.00[balance]
B//PTM0011/20/01/2026 10:15:00 Cheque No:461829037001
RETURNED 461829037001
31-Jan-26 -400.00 1000.00[balance]
Cheque No:
Total:
$footer
COMPUTER OUTPUT DOES NOT REQUIRE SIGNATURE
""".trimIndent()

    @Test fun anAmountPrintedWithAMinusIsMoneyTheOtherWayAndTheFooterSaysHowItWasCounted() {
        // A payment taken back is printed as a minus amount with no column label. The balance shows it came in; the footer shows
        // whether the bank counted it as a credit or as a negative debit, and either way of counting that fits all four figures is accepted.
        val asNegativeDebit = parse(reversalSheet("Opening Balance : 1000.00[withdrawal] Dr Count : 2 Dr amount : 0\nClosing Balance : 1000.00[withdrawal] Cr Count : 0 Cr amount : 0"))
        assertTrue(asNegativeDebit.why, asNegativeDebit.balanced)
        assertEquals(listOf(-40_000L, 40_000L), asNegativeDebit.rows.map { it.amountMinor })
        val asCredit = parse(reversalSheet("Opening Balance : 1000.00[withdrawal] Dr Count : 1 Dr amount : 400\nClosing Balance : 1000.00[withdrawal] Cr Count : 1 Cr amount : 400"))
        assertTrue(asCredit.why, asCredit.balanced)
        // A footer neither way of counting explains is not accepted.
        assertFalse(parse(reversalSheet("Opening Balance : 1000.00[withdrawal] Dr Count : 2 Dr amount : 800\nClosing Balance : 1000.00[withdrawal] Cr Count : 0 Cr amount : 0")).balanced)
    }

    @Test fun aRowPostedTheDayAfterThePeriodEndsStillBelongsToTheSheet() {
        // The sheet is generated the morning after its period and can carry a row posted that day; the balance chain still proves it.
        assertTrue(parse(PassSheets.C.replace("06-Jul-2026 NEFT SC", "16-Jul-2026 NEFT SC")).balanced)
        assertTrue(parse(PassSheets.C.replace("06-Jul-2026 NEFT SC", "29-Jun-2026 NEFT SC")).balanced)
    }

    @Test fun countsAndClosingAreChecked() {
        assertFalse(parse(PassSheets.C.replace("Dr Count:3", "Dr Count:4")).balanced)
        assertFalse(parse(PassSheets.C.replace("Closing Balance:22930.17", "Closing Balance:22930.18")).balanced)
        // A row lost from the text breaks the chain and the count.
        assertFalse(parse(PassSheets.C.replace("04-Jul-2026 750.00 8402.62\n", "")).balanced)
    }

    @Test fun aRowDatedOutsideThePeriodIsNotBalanced() {
        assertFalse(parse(PassSheets.C.replace("06-Jul-2026 NEFT SC", "17-Jul-2026 NEFT SC")).balanced)
    }

    @Test fun textThatIsNotAPassSheetIsNotRead() {
        assertNull(CanaraPassSheet.parse(""))
        assertNull(CanaraPassSheet.parse("Statement of account 01-10-2026 to 31-10-2026 Opening Balance 10,000.00\n03-10-2026 UPI/P2M/627712345678/CAFE 250.00 9,750.00"))
        // A pass sheet's words without its period or account number are not enough.
        assertNull(CanaraPassSheet.parse("e-Pass Sheet\nOpening Balance 100.00\n01-Aug-2026 10.00 90.00"))
    }

    @Test fun anEmptyPeriodAddsUpWhenOpeningEqualsClosing() {
        val p = parse("""
            e-Pass Sheet
            (Report is generated for the period from 01-Sep-2026 to 15-Sep-2026)
            Customer Name:ASHA VERMA Branch Name:SOMETOWN
            Account Number:110100009372 Account Type:CANARA BASIC SAVINGS BANK DEPOSIT ACCOUN
            Opening Balance 500.00
            Opening Balance:500.00 Dr Count:0 Dr Amount:0
            Closing Balance:500.00 Cr Count:0 Cr Amount:0
            ---------------End of Statement---------------
        """.trimIndent())
        assertTrue(p.why, p.balanced); assertTrue(p.rows.isEmpty())
    }
}

/** Pass sheets as pdfbox extracts them, in Canara's three layouts. The shapes are the bank's; every value is invented. */
object PassSheets {
    val C = """
e-Pass Sheet
(Report is generated for the period from 30-Jun-2026 to 15-Jul-2026)
Customer Name:ASHA VERMA Branch Name:SOMETOWN
Account Number:110100009372 Account Type:CANARA BASIC SAVINGS BANK DEPOSIT ACCOUN
Report Generated On:15-Jul-2026 Currency:INDIAN RUPEES
Address:D/O SOMEONE VERMA,
SOME STREET, SOME BAZAR, SOME TO,
sometown,
SOMETOWN
Opening Balance 7315.62
UPI/CR/507218364920/NIKHIL
SA/ICIC/**K7781@AXL/PAYMENT
30-Jun-2026 18500.00 25815.62
//AXL5B7D2E90C41F4A88B3E6D07C29A1F530/29/0
6/2026 21:07:44 Cheque No.:507218364920
UPI/DR/774310258861/KOMAL
TR/UTIB/**60412@AXL/PAYMENT
30-Jun-2026 21460.00 4355.62
//AXL9E04C1B7D25A43F6B0C8E1D3F2A7B640/29/06
/2026 21:09:02 Cheque No.:774310258861
UPI/CR/839102746553/PRIYA
DESH/PUNB/**B9031@OKAXIS/UPI//AXI4D81E7A0C2
02-Jul-2026 3200.00 7555.62
9F37B5D16E04A8C2B/01/07/2026 22:41:05
Cheque No.:839102746553
SBINT FOR THE PERIOD FROM28-MAR-26 TO 27-
03-Jul-2026 97.00 7652.62
JUN-26
INET-IMPS-CR/ORBIT FINS/YBP
04-Jul-2026 750.00 8402.62
/309871456120 Cheque No.:0
NEFT CR-SBINH02218473390-SBIN0004521-
ZENITH--LMX SYSTEMS
05-Jul-2026 98760.55 107163.17
CONSULTANCY/IMPLEMENTA FUNDS NOT BE CR
TO AML KYC NON-COMPLIAN Cheque No.:0
NEFT DR-CNRBH00391827465-KKBK0006612-
06-Jul-2026 84215.00 22948.17
SOME TRADERS AC-
06-Jul-2026 NEFT SC Cheque No.:0 18.00 22930.17

Opening Balance:7315.62 Dr Count:3 Dr Amount:105693
Closing Balance:22930.17 Cr Count:5 Cr Amount:121307.55
UNLESS THE CONSTITUENT BRINGS TO THE NOTICE OF THE BANK ANY DISCREPANCY /ERRORS/OMISSION/UNAUTHORISED DEBITS
IMMEDIATELY, THE ENTRIES IN SUCH PASS SHEET SHALL BE DEEMED AS CORRECT AND SHALL BIND THE CONSTITUENT FOR ALL
PURPOSES AND INTENTS.

COMPUTER OUTPUT DOES NOT REQUIRE SIGNATURE

---------------End of Statement---------------
""".trimStart()

    val A = """
e-Pass Sheet
(Report is generated for the period from 17-Dec-2025 to 31-Dec-2025)
Customer Name : ASHA VERMA
Account Number : 110100009372
Report Generated on : 01-Jan-2026 Branch : SOMETOWN
ADDRESS : D/O SOMEONE VERMA Account Type : CANARA BASIC SAVINGS BANK DEPOSIT ACCOUN
: SOME STREET, SOME BAZAR, SOME TO Currency : INDIAN RUPEES
: SOMETOWN
: SOMETOWN, SOME STATE - 211000
Txn Date Txn Description Debit Credit Balance
OPENING_BALANCE 2210.37[balance]
UPI/DR/461829037755/STOREKEEP
R/FDRL/**31904@FBPE/PAY TO
21-Dec-25 65.00[withdrawal] 2145.37[balance]
B//PTM2C81F04A9D3E47B6A12F5E08C7D93B61/2
1/12/2025 18:12:40 Cheque No:461829037755
${'\u000C'}UPI/CR/220746193884/SOMEBODY/CNRB/**.3318
@WAICICI/NA//ICIWB71C0E2D49A6F81B3C09E5D2
24-Dec-25 120.00[deposit] 2265.37[balance]
A7E03C41/24/12/2025 03:15:27 Cheque
No:220746193884
SBINT FOR THE PERIOD FROM28-SEP-25 TO 27-
28-Dec-25 14.00[deposit] 2279.37[balance]
DEC-25 Cheque No:
Total:
Opening Balance : 2210.37[withdrawal] Dr Count : 1 Dr amount : 65
Closing Balance : 2279.37[withdrawal] Cr Count : 2 Cr amount : 134
UNLESS THE CONSTITUENT BRINGS TO THE NOTICE OF THE BANK ANY DISCREPANCY / ERRORS / OMISSION / UNAUTHORISED DEBITS
IMMEDIATELY, THE ENTRIES IN SUCH PASS SHEET SHALL BE DEEMED AS CORRECT.
--------------------------------------------------------------------------End of Statement-------------------------------------------------------------------------------
""".trimStart()

    val B = """
e-Pass Sheet
(Report is generated for the period from 01-Jul-2026 to 16-Jul-2026)
Customer Name:ASHA VERMA Branch Name:SOMETOWN
Account Number:110100009372 Account Type:CANARA BASIC SAVINGS BANK DEPOSIT ACCOUN
Report Generated On:16-Jul-2026 Currency:INDIAN RUPEES
Address:D/O SOMEONE VERMA,
SOMETOWN
Txn Date Txn Description Withdrawals Deposits Balance
Opening Balance 86420.18[balance]
UPI/DR/612093847516/CORNER
DEPOT/SBIN/**CORNER9@OKSBI/PAYMENT
03-Jul-2026 1234.56[withdrawal] 85185.62[balance]
//OKS0001A2B3C4D5E6F/03/07/2026 11:05:09
Cheque No:612093847516
UPI/CR/612093847517/LATA
VERM/BARB/**C5520@OKAXIS/UPI
10-Jul-2026 300.00[deposit] 85485.62[balance]
//AXI0001/09/07/2026 22:10:05
Cheque No:612093847517
TO CLG/ARJUN NAIR Cheque
16-Jul-2026 615.00[withdrawal] 84870.62[balance]
No:123

Opening Balance:86420.18 Dr Count:2 Dr Amount:1849.56
Closing Balance:84870.62 Cr Count:1 Cr Amount:300
COMPUTER OUTPUT DOES NOT REQUIRE SIGNATURE
---------------End of Statement---------------
""".trimStart()
}
