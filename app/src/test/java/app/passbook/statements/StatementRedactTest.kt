package app.passbook.statements

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What is taken out of a statement before its text goes to Gemini cloud, and what is put back into the answer on the phone.
 * Every number, name and reference here is invented.
 */
class StatementRedactTest {
    private val page = """
        KAVERI BANK                          Statement of Account
        Mr Arun Example      Customer ID : 4455667      PAN : ABCPE1234F
        Account No : 50100123456789     IFSC : KAVE0001234     Mobile: +91 98765 43210
        Period : 01-11-2026 to 30-11-2026          Opening Balance 12,345.67
        Date        Narration                                         Withdrawal      Deposit        Balance
        02-11-2026  UPI/DR/630712345678/CORNER DEPOT/okbank           250.00[withdrawal]             12,095.67[balance]
        05-11-2026  NEFT-KAVEN26309123456-ZENITH MILLS-0031209876543                  45,000.00[deposit] 57,095.67[balance]
        09-11-2026  CARD PAYMENT 4375 5100 1234 9876                  9,999.00[withdrawal]           47,096.67[balance]
        11-11-2026  ACH D- INDIAN CLEARING CORP-000123                 5,000.00[withdrawal]           42,096.67[balance]
        15-11-2026  BY TRANSFER 123456789.00 SWEEP                                    123456789.00[deposit]
        Closing Balance 42,096.67     Card ending XXXXXXXXXXXX9876
    """.trimIndent()

    private val sent = StatementRedact.redact(page)

    @Test fun noWholeAccountCardPanCustomerOrPhoneNumberLeavesThePhone() {
        listOf("50100123456789", "ABCPE1234F", "4455667", "98765 43210", "9876543210", "4375 5100 1234 9876", "630712345678", "0031209876543").forEach {
            assertFalse("$it was sent", sent.text.contains(it))
        }
    }

    @Test fun theLastFourDigitsStaySoAccountsCanStillBeToldApart() {
        assertTrue(sent.text, Regex("Account No : \\[N[0-9]+-6789]").containsMatchIn(sent.text))
        assertTrue(Regex("CARD PAYMENT \\[N[0-9]+-9876]").containsMatchIn(sent.text))
        assertTrue("a PAN keeps nothing", Regex("PAN : \\[PAN[0-9]+]").containsMatchIn(sent.text))
    }

    @Test fun datesAmountsNamesAndColumnTagsAreSentAsPrinted() {
        listOf("02-11-2026", "250.00[withdrawal]", "12,095.67[balance]", "45,000.00[deposit]", "CORNER DEPOT", "ZENITH MILLS", "Opening Balance 12,345.67", "Closing Balance 42,096.67",
            "01-11-2026 to 30-11-2026", "INDIAN CLEARING CORP-000123", "Mr Arun Example").forEach { assertTrue("$it was changed", sent.text.contains(it)) }
    }

    @Test fun anAmountPrintedWithoutCommasIsNotMistakenForANumberToHide() {
        assertTrue(sent.text.contains("BY TRANSFER 123456789.00 SWEEP")); assertTrue(sent.text.contains("123456789.00[deposit]"))
    }

    @Test fun aNumberTheBankAlreadyMaskedIsLeftAsItIs() { assertTrue(sent.text.contains("XXXXXXXXXXXX9876")) }

    @Test fun theSameNumberGetsTheSameStandInEverywhere() {
        val twice = StatementRedact.redact("A/c 50100123456789 debited. Transfer from 50100123456789 to 60200987654321.")
        val tokens = Regex("\\[N[0-9]+-[0-9]{4}]").findAll(twice.text).map { it.value }.toList()
        assertEquals(3, tokens.size); assertEquals(tokens[0], tokens[1]); assertFalse(tokens[0] == tokens[2])
        assertEquals(2, twice.removed)
    }

    /** Gemini's answer names rows by what it was sent. The reference and narration it copied are turned back into what the statement printed. */
    @Test fun theAnswerGetsItsNumbersBackOnThePhone() {
        val line = Regex("UPI/DR/(\\[N[0-9]+-5678])/CORNER DEPOT").find(sent.text)!!
        val answer = """{"last4": "6789", "rows": [{"date": "2026-11-02", "description": "UPI/DR/${line.groupValues[1]}/CORNER DEPOT/okbank", "amount": "250.00", "reference": "${line.groupValues[1]}"}]}"""
        val back = sent.restore(answer)
        assertTrue(back, back.contains("\"description\": \"UPI/DR/630712345678/CORNER DEPOT/okbank\"")); assertTrue(back.contains("\"reference\": \"630712345678\""))
        assertEquals("the whole page comes back exactly", page, sent.restore(sent.text))
    }

    @Test fun aStandInTheAnswerMadeUpIsLeftAlone() { assertEquals("ref [N99-0000]", sent.restore("ref [N99-0000]")) }

    @Test fun anIsinAndAFundsUnitsAreNotTouched() {
        val holdings = "INE117A01022 BANYAN FORGE-EQ 10.000 7384.70 73847.00\nINF846K01WO1 ZENITH FLEXI DP GR 123.456 94.8149 11705.42\nDP ID / Client ID : 1208160012345678  PAN ABCPE1234F"
        val s = StatementRedact.redact(holdings)
        listOf("INE117A01022", "INF846K01WO1", "123.456", "94.8149", "73847.00").forEach { assertTrue(it, s.text.contains(it)) }
        assertFalse(s.text.contains("1208160012345678")); assertFalse(s.text.contains("ABCPE1234F"))
    }

    @Test fun aShortNumberIsHiddenOnlyWhenItsLabelSaysWhatItIs() {
        val s = StatementRedact.redact("CIF No. 7788990  Cheque 445566 cleared  Customer ID: 12345678  Branch code 001234")
        assertFalse(s.text.contains("7788990")); assertFalse(s.text.contains("12345678"))
        assertTrue("a cheque number is needed to match the row", s.text.contains("Cheque 445566")); assertTrue(s.text.contains("Branch code 001234"))
    }

    @Test fun textWithNothingToHideIsSentAsItIs() {
        val plain = "01-11-2026 CORNER DEPOT 250.00[withdrawal] 12,095.67[balance]"
        val s = StatementRedact.redact(plain)
        assertEquals(plain, s.text); assertEquals(0, s.removed)
    }

    /**
     * Statement text reaches Gemini through one call, and that call sends only what has been through the redactor. Read from the
     * source, so a new way of sending a statement that goes round it fails here.
     */
    @Test fun statementsReachGeminiOnlyThroughTheRedactor() {
        val src = java.io.File("src/main/java/app/passbook/statements/Statements.kt").readText()
        // Gemini is named once, as what [Statements.cloud] is; and that is called once, with a redacted prompt's text.
        assertEquals(listOf("GeminiCloud.ask(key, model, prompt)"), Regex("GeminiCloud\\.ask\\([^)]*\\)").findAll(src).map { it.value }.toList())
        assertEquals(listOf("cloud(key, model, prompt.text)"), Regex("(?<![A-Za-z.])cloud\\([^)]*\\)").findAll(src).map { it.value }.toList())
        assertTrue(src.contains("private suspend fun ask(key: String, models: MutableList<String>, prompt: StatementRedact.Sendable"))
        val others = java.io.File("src/main/java/app/passbook/statements").listFiles().orEmpty().filter { it.name != "Statements.kt" }
        assertTrue("no other file here sends anything to Gemini", others.none { it.readText().contains("GeminiCloud.ask(") })
    }

    @Test fun aPromptBuiltAroundTheTextCarriesTheSameStandInsAndRestoresTheSame() {
        val prompt = sent.wrap { "Read this statement.\n$it" }
        assertTrue(prompt.text.startsWith("Read this statement.\n")); assertFalse(prompt.text.contains("50100123456789"))
        assertEquals("Read this statement.\n$page", prompt.restore(prompt.text))
    }
}
