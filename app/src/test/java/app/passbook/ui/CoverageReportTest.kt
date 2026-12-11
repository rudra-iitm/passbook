package app.passbook.ui

import app.passbook.data.SenderSummary
import app.passbook.statements.StatementDoc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * The coverage report a beta tester shares: counts per bank, and nothing that could identify their money.
 * All names, addresses and numbers below are invented for the test.
 */
class CoverageReportTest {
    private fun sender(address: String, total: Int, txns: Int = 0, balances: Int = 0, funds: Int = 0, unread: Int = 0, name: String = "Bank alerts", missed: Int = 0) =
        SenderSummary(address, name, total, txns, balances, funds, unread, latest = 0, missed = missed)

    private var n = 0
    private fun doc(sender: String, status: String = StatementDoc.READ, balanced: Boolean? = null, kind: String? = "bank", institution: String? = null) =
        StatementDoc(id = "d${n++}", emailId = "e$n", sender = sender, subject = "Statement", filename = "s.pdf", receivedAt = 0, passwordHint = null,
            status = status, accountKind = kind, balanced = balanced, institution = institution)

    /** Regression: "without sending your money" read as if money could be sent. It says what is left out, by name. */
    @Test fun theSheetSaysWhatIsLeftOutInPlainWords() {
        assertTrue(CoverageReport.ABOUT.contains("without any of your amounts, names or account numbers"))
        assertFalse(CoverageReport.ABOUT.contains("sending your money"))
    }

    @Test fun alertsAreCountedPerBankAcrossItsAddresses() {
        val banks = CoverageReport.banks(listOf(
            sender("alerts@hdfcbank.net", total = 10, txns = 6, balances = 2, unread = 1),
            sender("alerts@hdfcbank.com", total = 5, txns = 4, funds = 1),
            sender("alerts@axisbank.com", total = 3, txns = 3),
        ), emptyList())
        val hdfc = banks.single { it.name == "HDFC Bank" }
        assertEquals(15, hdfc.emails); assertEquals(13, hdfc.read); assertEquals(1, hdfc.other); assertEquals(0, hdfc.missed); assertEquals(1, hdfc.notYet)
        assertEquals(100, hdfc.readShare)
        assertEquals(listOf("HDFC Bank", "Axis Bank"), banks.map { it.name })
    }

    @Test fun statementsAreCountedByWhatTheCheckFound() {
        val c = "statements@canarabank.com"
        val canara = CoverageReport.banks(emptyList(), listOf(
            doc(c, balanced = true), doc(c, balanced = true), doc(c, balanced = false), doc(c, balanced = null),
            doc(c, status = StatementDoc.LOCKED), doc(c, status = StatementDoc.WRONG), doc(c, status = StatementDoc.FAILED), doc(c, status = StatementDoc.TEXT),
            doc(c, kind = "holdings"),
        )).single()
        assertEquals("Canara Bank", canara.name)
        assertEquals(9, canara.statements)
        assertEquals(2, canara.addUp); assertEquals(1, canara.off); assertEquals(1, canara.unchecked)
        assertEquals(2, canara.locked); assertEquals(2, canara.notRead); assertEquals(1, canara.holdings)
        assertNull(canara.readShare)
    }

    @Test fun aStatementAddedByHandCountsUnderTheKnownBankChosenForIt() {
        val added = app.passbook.statements.Statements.ADDED
        val banks = CoverageReport.banks(emptyList(), listOf(doc(added, balanced = true, institution = "Canara Bank"), doc(added, balanced = true, institution = "Asha's salary account")))
        assertEquals(listOf("Canara Bank", CoverageReport.OTHER), banks.map { it.name })
        // An emailed statement keeps its sender's bank, whatever a reader wrote as its institution.
        assertEquals(listOf(CoverageReport.OTHER), CoverageReport.banks(emptyList(), listOf(doc("someone@example.com", institution = "Canara Bank"))).map { it.name })
    }

    @Test fun sendersItDoesNotKnowAreCountedTogetherAndLast() {
        val banks = CoverageReport.banks(listOf(
            sender("someone@example.com", total = 40, unread = 40),
            sender("other@example.org", total = 2),
            sender("alerts@axisbank.com", total = 1, txns = 1),
        ), emptyList())
        assertEquals(listOf("Axis Bank", CoverageReport.OTHER), banks.map { it.name })
        assertEquals(42, banks.last().emails)
    }

    /** The one promise the report makes: counts only. Everything a reader, a model or a sender wrote stays out. */
    @Test fun nothingButCountsAndBankNamesIsInTheText() {
        val banks = CoverageReport.banks(
            listOf(sender("alerts@hdfcbank.net", total = 3, txns = 3, name = "Asha Verma via HDFC"), sender("asha.verma@example.com", total = 1, name = "Asha Verma")),
            listOf(doc("statements@canarabank.com", balanced = true, institution = "Asha Verma 1234567890 Rs 52,341.75")),
        )
        val text = CoverageReport.text(banks, "0.1 (1)", "16", LocalDate.of(2026, 12, 5), gemini = false)
        listOf("Asha", "Verma", "1234567890", "52,341", "@", "hdfcbank", "canarabank", "example", "₹").forEach {
            assertFalse("'$it' must not be in the report", text.contains(it, ignoreCase = true))
        }
        assertTrue(text.contains("HDFC Bank")); assertTrue(text.contains("Canara Bank")); assertTrue(text.contains(CoverageReport.OTHER))
    }

    @Test fun theTextSaysHowEachBankIsReadAndCheckedOnThisBuild() {
        val banks = CoverageReport.banks(listOf(
            sender("alerts@hdfcbank.net", total = 4, txns = 3),
            sender("alerts@icicibank.com", total = 2, txns = 1, unread = 1),
        ), listOf(doc("statements@canarabank.com", balanced = true)))
        val text = CoverageReport.text(banks, "0.1 (1)", "16", LocalDate.of(2026, 12, 5), gemini = true)
        assertTrue(text, text.startsWith("Passbook coverage report\nVersion 0.1 (1) · Android 16 · 5 Dec 2026\n"))
        assertTrue(text, text.contains("HDFC Bank · exact alert reader · statements checked only with a Gemini key\n  Emails: 4. Read as a payment, balance or fund order: 3. Looked like an alert but could not be read: 0. Other mail: 1. Not read yet: 0.\n  Alerts read: 100%.\n  Statements: 0."))
        assertTrue(text.contains("ICICI Bank · general alert reader · statements checked only with a Gemini key"))
        assertTrue(text, text.contains("Canara Bank · exact alert reader · statements checked on this phone\n  Emails: 0. Read as a payment, balance or fund order: 0. Looked like an alert but could not be read: 0. Other mail: 0. Not read yet: 0.\n  Statements: 1. Add up: 1. Do not add up: 0."))
        assertTrue(text.contains("Email reader: this phone's rules, and Gemini with the tester's own key"))
    }

    @Test fun anEmptyPhoneSaysSo() {
        val text = CoverageReport.text(emptyList(), "0.1 (1)", "16", LocalDate.of(2026, 12, 5), gemini = false)
        assertTrue(text.endsWith("No bank emails or statements yet."))
        assertTrue(text.contains("Email reader: this phone only"))
        assertFalse(text.contains("Sample data"))
        assertTrue(CoverageReport.text(emptyList(), "0.1 (1)", "16", LocalDate.of(2026, 12, 5), gemini = false, sample = true).contains("Sample data: these are counts of the app's sample ledger"))
    }

    /**
     * Regression: every email from a bank was called an alert, so a bank that sends offers, codes and statement emails beside its
     * alerts looked badly read ("300 alert emails, 120 read, 40%") when every alert had been read.
     */
    @Test fun theBanksOtherMailIsNotCountedAsAMissedAlert() {
        val bank = CoverageReport.banks(listOf(sender("alerts@hdfcbank.net", total = 300, txns = 110, balances = 10, missed = 3, unread = 2)), emptyList()).single()
        assertEquals(120, bank.read); assertEquals(3, bank.missed); assertEquals(175, bank.other); assertEquals(2, bank.notYet)
        assertEquals("120 read of 123 alerts", 98, bank.readShare)
        assertNull("no alert seen, so no share to give", CoverageReport.banks(listOf(sender("alerts@axisbank.com", total = 9)), emptyList()).single().readShare)
    }

    /** The text of mail from senders this build does not know is blanked when fetched, so nothing can be read from it. */
    @Test fun otherSendersAreOnlyCounted() {
        val text = CoverageReport.text(CoverageReport.banks(listOf(sender("someone@example.com", total = 42)), emptyList()), "0.1 (1)", "16", LocalDate.of(2026, 12, 5), gemini = false)
        assertTrue(text, text.contains("Other senders\n  Emails: 42. Their text is not kept, so none are read.\n  Statements: 0."))
    }

    /** Stronger than a list of words that must not appear: every line is one of the few fixed shapes, with only numbers and known bank names filled in. */
    @Test fun everyLineOfTheReportIsOneOfItsFixedShapes() {
        val banks = CoverageReport.banks(
            listOf(sender("alerts@hdfcbank.net", total = 30, txns = 20, missed = 2, unread = 1, name = "Asha Verma"), sender("asha.verma@example.com", total = 4, name = "Asha Verma"),
                sender("alerts@axisbank.com", total = 5, txns = 5)),
            listOf(doc("statements@canarabank.com", balanced = true, institution = "Asha Verma 1234567890"), doc("statements@canarabank.com", kind = "holdings"), doc("x@example.org", status = StatementDoc.LOCKED)),
        )
        val known = (app.passbook.gmail.Institutions.exactly + app.passbook.gmail.Institutions.generally).joinToString("|") { Regex.escape(it) }
        val shapes = listOf(
            "Passbook coverage report", "Version 0\\.1 \\(1\\) · Android 16 · 5 Dec 2026", "Counts only: no amounts, names, account numbers, addresses or email text\\.",
            "Email reader: (this phone only|this phone's rules, and Gemini with the tester's own key)", "Sample data: these are counts of the app's sample ledger, not of anyone's mail\\.", "",
            "($known) · (exact|general|no) alert reader · statements checked (on this phone|only with a Gemini key)", "Other senders",
            "  Emails: \\d+\\. Read as a payment, balance or fund order: \\d+\\. Looked like an alert but could not be read: \\d+\\. Other mail: \\d+\\. Not read yet: \\d+\\.",
            "  Emails: \\d+\\. Their text is not kept, so none are read\\.", "  Alerts read: \\d+%\\.",
            "  Statements: \\d+\\.( Add up: \\d+\\. Do not add up: \\d+\\. No totals to check: \\d+\\. Locked: \\d+\\. Not read: \\d+\\.( Fund holdings: \\d+\\.)?)?",
        ).map { Regex(it) }
        for (sample in listOf(false, true)) CoverageReport.text(banks, "0.1 (1)", "16", LocalDate.of(2026, 12, 5), gemini = sample, sample = sample).lines().forEach { line ->
            assertTrue("not one of the report's fixed lines: '$line'", shapes.any { it.matches(line) })
        }
    }
}
