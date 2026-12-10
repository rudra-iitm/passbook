package app.passbook.statements

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The statement layout a tester shares so that a reader can be written for their bank: how the page is set out, and none of what it says.
 * Every name, number, amount, address and handle below is invented, and so is the layout.
 */
class LayoutExportTest {
    private val pageOne = """
HDFC BANK LIMITED
Statement of account
MS MEERA KAPUR Account No : 50100123456789
14 LAKE VIEW ROAD, SOMECITY 400099 A/C Open Date : 12/08/2019
Email : meera.kapur@example.com Cust ID : 81234567
RTGS/NEFT IFSC : HDFC0009911 MICR : 400240123
From : 01/11/2026 To : 30/11/2026
Date Narration Chq./Ref.No. Value Dt Withdrawal Amt. Deposit Amt. Closing Balance
01/11/26 UPI-ROHAN STORES-rohan.stores77@okaxis-UTIB0004410-630512345678-GROCERY 0000630512345678 01/11/26 1,250.00[withdrawal] 1,48,310.45[balance]
03/11/26 NEFT CR-ICIC0000123-ORBIT SYSTEMS PVT LTD-MEERA KAPUR-ICICN52026110312345 ICICN52026110312345 03/11/26 2,15,000.00[deposit] 3,63,310.45[balance]
05/11/26 ATW-512345XXXXXX9911-S1ANSC12-SOMECITY 0000000000004455 05/11/26 500.00[withdrawal] 3,62,810.45[balance]
07/11/26 EMI 48213377 Chq S4821337700121 1125 48213377 07/11/26 12,345.67[withdrawal] 3,50,464.78[balance]
Page No .: 1
""".trim()

    private val pageTwo = """
HDFC BANK LIMITED
Date Narration Chq./Ref.No. Value Dt Withdrawal Amt. Deposit Amt. Closing Balance
28-Nov-2026 IMPS-633212345678-JUNE THOMAS-KKBK-XXXXXXXX4411-RENT 0000633212345678 28-Nov-2026 18,000.00[withdrawal] 3,32,464.78[balance]
30/11/26 CREDIT INTEREST CAPITALISED 000000000000000 30/11/26 2,300.55[deposit] 3,34,765.33[balance]
STATEMENT SUMMARY :-
Opening Balance Dr Count Cr Count Debits Credits Closing Bal
1,49,560.45 4 2 32,095.67 2,17,300.55 3,34,765.33
Generated On: 01-Dec-2026 09:14:22 Requesting Branch Code: 9911
This is a computer generated statement and does not require signature.
Page No .: 2
""".trim()

    /** As the phone keeps it: the pages parted by a form feed. */
    private val statement = pageOne + "\u000C" + pageTwo
    private val out = LayoutExport.redact(statement, "HDFC Bank")
    private val lines = out.split('\n')

    @Test fun noDigitButZeroSurvives() {
        assertEquals("", out.filter { it.isDigit() && it != '0' })
        // The digits are still there to be counted, as zeros.
        assertTrue(out.count { it == '0' } > 300)
    }

    /** The words left readable in [text]: its runs of letters, apart from the masks and the three abbreviations written with a slash. */
    private fun readable(text: String): List<String> = Regex("[\\p{L}\\p{M}]+").findAll(text.replace(Regex("(?i)\\b(?:B/F|C/F|A/C)\\b"), " "))
        .map { it.value }.filterNot { w -> w.all { it == 'x' || it == 'X' } }.toList()

    @Test fun noWordOutsideTheAllowlistSurvives() {
        // "hdfc" is the statement's own bank, named in full at the head of each page; "bank" is on the list already.
        val allowed = LayoutExport.words + LayoutExport.months + "hdfc"
        assertEquals(emptyList<String>(), lines.filter { it != LayoutExport.PAGE }.flatMap(::readable).filterNot { it.lowercase() in allowed })
        // Said outright for what matters most: the people, the shop, the handle, the address, the email, the bank codes and what was paid for.
        for (secret in listOf("MEERA", "KAPUR", "ROHAN", "STORES", "okaxis", "LAKE", "VIEW", "SOMECITY", "example", "UTIB", "ICIC", "KKBK", "ORBIT", "SYSTEMS", "THOMAS", "JUNE", "GROCERY", "RENT", "INTEREST"))
            assertFalse(secret, out.contains(secret, ignoreCase = true))
        // The bank's code in an IFSC is not the bank's name.
        assertFalse(out.contains("HDFC0"))
        assertTrue(out, lines.contains("RTGS/NEFT IFSC : XXXX0000000 MICR : 000000000"))
        assertTrue(out, lines.contains("Xxxxx : xxxxx.xxxxx@xxxxxxx.xxx Xxxx XX : 00000000"))
    }

    @Test fun columnHeadingsBankingWordsAndTheBanksOwnNameSurvive() {
        assertEquals("HDFC BANK XXXXXXX", lines.first())
        assertTrue(out, lines.contains("Statement of account"))
        assertTrue(out, lines.contains("From : 00/00/0000 To : 00/00/0000"))
        assertEquals(2, lines.count { it == "Date Narration Chq./Ref.No. Value Xx Withdrawal Amt. Deposit Amt. Closing Balance" })
        assertTrue(out, lines.contains("STATEMENT SUMMARY :-"))
        assertTrue(out, lines.contains("Opening Balance Dr Count Cr Count Debits Credits Closing Xxx"))
        assertEquals("Page No .: 0", lines.last())
        // The column the PDF reader found for each amount is layout too.
        assertTrue(out, lines.contains("00/00/00 NEFT CR-XXXX0000000-XXXXX XXXXXXX XXX XXX-XXXXX XXXXX-XXXXX00000000000000 XXXXX00000000000000 00/00/00 0,000.00[deposit] 0,000.00[balance]"))
        assertTrue(out, lines.contains("00/00/00 EMI 00000000 Chq X0000000000000 0000 00000000 00/00/00 0,000.00[withdrawal] 0,000.00[balance]"))
    }

    @Test fun aMonthIsKeptOnlyWhereItIsPartOfADate() {
        assertTrue(out, lines.contains("00-Nov-0000 IMPS-000000000000-XXXX XXXXXX-XXXX-XXXXXXXX0000-XXXX 0000000000000000 00-Nov-0000 0,000.00[withdrawal] 0,000.00[balance]"))
        assertTrue(out, lines.contains("Generated Xx: 00-Dec-0000 00:00:00 Xxxxxxxxxx Branch Code: 0000"))
        assertEquals("00-Jun-0000 00 JUNE 0000 April 00, 0000 FROM00-MAR-00 to Sept 0000", LayoutExport.redact("30-Jun-2026 01 JUNE 2026 April 01, 2026 FROM28-MAR-26 to Sept 2026"))
        // A person or a shop named like a month is a name, also straight after a long reference.
        assertEquals("XXXX XXXXXX, XXX XXXXXXXX, xxx xxxxx", LayoutExport.redact("JUNE THOMAS, JAN MOHAMMAD, may store"))
        assertEquals("UPI/DR/000000000000/XXX XXXXXXXX", LayoutExport.redact("UPI/DR/774310258861/JAN AUSHADHI"))
    }

    @Test fun everyLineIsKeptWithItsSpacingAndPunctuation() {
        val printed = statement.split('\n', '\u000C')
        val kept = lines.filter { it != LayoutExport.PAGE }
        assertEquals(printed.size, kept.size)
        // The new page is marked where it was.
        assertEquals(listOf(pageOne.split('\n').size), lines.indices.filter { lines[it] == LayoutExport.PAGE })
        // Commas are left out of the comparison: an amount's own are part of the one shape every amount is given.
        fun marks(s: String) = s.filter { !it.isLetterOrDigit() && it != ',' }
        printed.zip(kept).forEach { (was, now) -> assertEquals(was, marks(was), marks(now)) }
        // Outside amounts a line is as long as it was, letter for letter and digit for digit.
        assertEquals("XX XXXXX XXXXX Account No : 00000000000000", lines[2])
        assertEquals("00 XXXX XXXX XXXX, XXXXXXXX 000000 A/C Xxxx Date : 00/00/0000", lines[3])
    }

    @Test fun amountsOfEverySizeComeOutTheSameShape() {
        assertEquals(List(8) { "0,000.00" }.joinToString(" "), LayoutExport.redact("5.00 250.00 1,250.00 12,345.67 1,23,456.78 12,34,56,789.10 123,456.78 0.00"))
        // A statement that prints no commas is shown without them.
        assertEquals("0.00 0.00 0.00 -0.00", LayoutExport.redact("7.62 7315.62 107163.17 -18.00"))
        // The summary's figures, whatever their size.
        assertTrue(out, lines.contains("0,000.00 0 0 0,000.00 0,000.00 0,000.00"))
    }

    @Test fun anAmountKeepsItsDecimalsItsSignAndWhatIsPrintedAgainstIt() {
        assertEquals("0.0 0.000 (0.00) 0.00Cr 0.00 Dr Rs.0.00 0.00[deposit]", LayoutExport.redact("12.5 104.337 (250.00) 99.10Cr 1.00 Dr Rs.500.00 4000.00[deposit]"))
    }

    @Test fun aWholeNumberWithCommasOrAfterAMoneyWordIsAnAmountToo() {
        assertEquals("Credit Xxxxx 0,000 Xxxxxxxxx 0,000", LayoutExport.redact("Credit Limit 1,50,000 Available 98,123"))
        // Some statements drop ".00" from whole rupees; a total of lakhs and one of tens must not differ. A count is hidden the same way.
        assertEquals("Dr Count:0 Dr Amount:0", LayoutExport.redact("Dr Count:3 Dr Amount:105693"))
        assertEquals("Dr Count:0 Dr Amount:0", LayoutExport.redact("Dr Count:12 Dr Amount:93"))
        assertEquals("Rs 0 Rs.0 Rs. 0/- INR 0 ₹0 Total: 0 Balance 0", LayoutExport.redact("Rs 500 Rs.75000 Rs. 1200/- INR 20 ₹999 Total: 4500 Balance 18"))
        // Where the statement groups its amounts, these take the same shape as the rest; a count never has commas.
        assertEquals("Total 0,000 Cr Count 0 Closing Balance 0,000.00", LayoutExport.redact("Total 500 Cr Count 14 Closing Balance 1,20,455.10"))
    }

    @Test fun datesTimesAndReferencesKeepTheirLength() {
        assertEquals("00/00/00 00-00-0000 00.00.0000 0000-00-00 00:00:00 000000000000 XXXXXXXX0000 XXXX0000000",
            LayoutExport.redact("01/11/26 30-11-2026 01.07.2026 2026-11-30 21:07:44 630512345678 XXXXXXXX9372 SBIN0004521"))
        // A date after a money word is still a date.
        assertEquals("Balance 00/00/0000 Total 00:00 Balance xx xx 0 Apr 0000", LayoutExport.redact("Balance 01/07/2026 Total 10:30 Balance as on 1 Apr 2026"))
    }

    @Test fun onlyTheStartAndTheEndAreKeptSoTheNumberOfRowsIsNotShown() {
        fun sheet(rows: Int) = (listOf("Date Narration Balance") + List(rows) { "01/11/26 UPI-ROHAN STORES-630512345678 250.00 1,000.00" } + "Closing Balance 9,999.00").joinToString("\n")
        val some = LayoutExport.redact(sheet(300)).split('\n')
        assertEquals(LayoutExport.HEAD + 1 + LayoutExport.TAIL, some.size)
        assertEquals(listOf(LayoutExport.HEAD), some.indices.filter { some[it] == LayoutExport.GAP })
        assertEquals("Date Narration Balance", some.first())
        assertEquals("00/00/00 UPI-XXXXX XXXXXX-000000000000 0,000.00 0,000.00", some[1])
        assertEquals("Closing Balance 0,000.00", some.last())
        // Three hundred rows and three thousand come out alike.
        assertEquals(some, LayoutExport.redact(sheet(3000)).split('\n'))
    }

    @Test fun aStatementShortEnoughIsKeptWhole() {
        val kept = LayoutExport.redact(List(LayoutExport.HEAD + LayoutExport.TAIL) { "Page $it" }.joinToString("\n")).split('\n')
        assertEquals(LayoutExport.HEAD + LayoutExport.TAIL, kept.size)
        assertFalse(kept.contains(LayoutExport.GAP))
        // Blank lines inside a page are lines; the line break that ends a page is not one more.
        assertEquals("Page 0\n\nTotal\n[new page]\nPage 0", LayoutExport.redact("Page 1\r\n\r\nTotal\n\u000CPage 2\n"))
    }

    @Test fun aLineTooLongToBeARowIsCut() {
        assertEquals("X".repeat(LayoutExport.MAX_LINE) + LayoutExport.GAP + "\nPage 0", LayoutExport.redact("A".repeat(5000) + "\nPage 1"))
    }

    @Test fun lettersAndDigitsOfEveryScriptAreMasked() {
        // Hindi words with their vowel signs, Hindi digits, a capital from outside the basic plane, and a character from a PDF font's private range.
        assertEquals("xxxx xxxxxx 000 X x", LayoutExport.redact("खाता संख्या १२३ \uD835\uDC00 \uE001"))
        // Accented letters, a superscript digit, and a control character, which becomes a space.
        assertEquals("Xxxx Xxxxxx 0 X X", LayoutExport.redact("Jos\u00E9 M\u00FCller \u00B2 A\u0007B"))
    }

    @Test fun onlyTheStatementsOwnBankIsNamed() {
        val text = "ICICI BANK LIMITED\nNEFT DR-HDFC BANK LTD-CARD BILL\nBIL/AMERICAN EXPRESS/9911"
        // Another bank in a narration is somebody the owner paid.
        assertEquals("ICICI BANK XXXXXXX\nNEFT DR-XXXX BANK XXX-CARD XXXX\nXXX/XXXXXXXX XXXXXXX/0000", LayoutExport.redact(text, "ICICI Bank"))
        // With no bank given, or one this build does not know by name, none is named.
        assertEquals("XXXXX BANK XXXXXXX", LayoutExport.redact("ICICI BANK LIMITED"))
        assertEquals("XXXXX BANK XXXXXXX", LayoutExport.redact("ICICI BANK LIMITED", "Meera's ICICI"))
        // The name in full, however it is spaced or cased: its words apart are words like any other.
        assertEquals("State  Bank of INDIA xxxxx of XXXXX XXXXXX", LayoutExport.redact("State  Bank of INDIA state of INDIA STATED", "State Bank of India"))
    }

    @Test fun aSmallStatementComesOutExactly() {
        val small = listOf(
            "KOTAK MAHINDRA BANK",
            "Account Statement 01 Nov 2026 to 30 Nov 2026",
            "Mr ARUN PILLAI Account No. 7411223344",
            "22/B PALM GROVE, NEAR OLD MARKET, SOMETOWN - 560099",
            "Date Narration Chq/Ref No Withdrawal (Dr)/ Deposit (Cr) Balance",
            "B/F 1,20,500.10(Cr)",
            "02-11-2026 UPI/ARUN TEA STALL/630612345678/tea 630612345678 45.00(Dr) 1,20,455.10(Cr)",
            "\u000CPage 2 of 2",
            "Closing Balance Rs. 1,20,455.10 Minimum Rs 500",
            "",
            "--- End of Statement ---",
        ).joinToString("\n")
        assertEquals(listOf(
            "Passbook statement layout",
            "Version 0.1 (1) · Kotak Mahindra Bank",
            "Layout only: every digit is 0 and every word is masked except column headings and bank words.",
            "",
            "KOTAK MAHINDRA BANK",
            "Account Statement 00 Nov 0000 to 00 Nov 0000",
            "Xx XXXX XXXXXX Account No. 0000000000",
            "00/X XXXX XXXXX, XXXX XXX XXXXXX, XXXXXXXX - 000000",
            "Date Narration Chq/Ref No Withdrawal (Dr)/ Deposit (Cr) Balance",
            "B/F 0,000.00(Cr)",
            "00-00-0000 UPI/XXXX XXX XXXXX/000000000000/xxx 000000000000 0,000.00(Dr) 0,000.00(Cr)",
            "[new page]",
            "Page 0 of 0",
            "Closing Balance Rs. 0,000.00 Xxxxxxx Rs 0,000",
            "",
            "--- End of Statement ---",
        ).joinToString("\n"), LayoutExport.text(small, "0.1 (1)", "Kotak Mahindra Bank"))
    }

    @Test fun theExportSaysWhatItIsAndCarriesNoFileNameOrDate() {
        val text = LayoutExport.text(statement, "0.1 (1)", "HDFC Bank").split('\n')
        assertEquals(listOf("Passbook statement layout", "Version 0.1 (1) · HDFC Bank",
            "Layout only: every digit is 0 and every word is masked except column headings and bank words.", ""), text.take(4))
        assertEquals(out, text.drop(4).joinToString("\n"))
        // A bank is said only when it is one this build knows by name, never an account's name the owner typed.
        assertEquals("Version 0.1 (1)", LayoutExport.text(statement, "0.1 (1)", "Meera's salary account").split('\n')[1])
        assertEquals("Version 0.1 (1)", LayoutExport.text(statement, "0.1 (1)").split('\n')[1])
    }

    // ---- Which statements it is offered for ----

    private var n = 0
    private fun doc(sender: String, text: String? = "Statement of account\n01/11/26 UPI-ROHAN STORES 250.00", at: Long = 0, kind: String? = null, institution: String? = null, subject: String = "Your statement") =
        StatementDoc(id = "d${n++}", emailId = "e$n", sender = sender, subject = subject, filename = "statement.pdf", receivedAt = at, passwordHint = null,
            status = if (text == null) StatementDoc.LOCKED else StatementDoc.TEXT, text = text, accountKind = kind, institution = institution)

    @Test fun theLayoutIsAskedForOnceForEachBankOnItsNewestStatement() {
        val older = doc("statements@hdfcbank.net", at = 1); val newest = doc("statements@hdfcbank.net", at = 5)
        // A card's statement is laid out differently from an account's.
        val card = doc("cards@hdfcbank.net", at = 3, subject = "Your credit card statement")
        val kotak = doc("statements@kotak.com", at = 2)
        val added = doc(Statements.ADDED, at = 4, institution = "HDFC Bank")
        assertEquals(setOf(newest.id, card.id, kotak.id), LayoutExport.offered(listOf(older, kotak, card, added, newest)))
    }

    @Test fun aStatementThePhoneReadsOrCannotOpenOrOfHoldingsIsNotAskedFor() {
        val canara = doc("canarabank@canarabank.com", text = PassSheets.C)
        val read = doc("canarabank@canarabank.com", text = PassSheets.A).copy(status = StatementDoc.READ, note = Statements.ON_PHONE)
        val locked = doc("statements@hdfcbank.net", text = null)
        val holdings = doc("noreply@groww.in", kind = Statements.HOLDINGS)
        assertEquals(emptySet<String>(), LayoutExport.offered(listOf(canara, read, locked, holdings)))
        // A Canara sheet in a layout the reader does not know is one worth having.
        val strange = doc("canarabank@canarabank.com", text = "Some other sheet\n01/11/26 UPI 250.00")
        assertEquals(setOf(strange.id), LayoutExport.offered(listOf(canara, strange)))
    }

    @Test fun aBankIsNamedFromItsOwnAddressOrAsTheKnownBankChosenForAnAddedStatement() {
        assertEquals("HDFC Bank", LayoutExport.bankOf(doc("statements@hdfcbank.net")))
        assertEquals("Canara Bank", LayoutExport.bankOf(doc(Statements.ADDED, institution = "Canara Bank")))
        assertNull(LayoutExport.bankOf(doc(Statements.ADDED, institution = "Meera's salary account")))
        // What a reader wrote as the institution of an emailed statement is not taken as its bank.
        assertNull(LayoutExport.bankOf(doc("someone@example.com", institution = "HDFC Bank")))
    }
}
