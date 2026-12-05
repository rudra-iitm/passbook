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
    private fun sender(address: String, total: Int, txns: Int = 0, balances: Int = 0, funds: Int = 0, unread: Int = 0, name: String = "Bank alerts") =
        SenderSummary(address, name, total, txns, balances, funds, unread, latest = 0)

    private var n = 0
    private fun doc(sender: String, status: String = StatementDoc.READ, balanced: Boolean? = null, kind: String? = "bank", institution: String? = null) =
        StatementDoc(id = "d${n++}", emailId = "e$n", sender = sender, subject = "Statement", filename = "s.pdf", receivedAt = 0, passwordHint = null,
            status = status, accountKind = kind, balanced = balanced, institution = institution)

    @Test fun alertsAreCountedPerBankAcrossItsAddresses() {
        val banks = CoverageReport.banks(listOf(
            sender("alerts@hdfcbank.net", total = 10, txns = 6, balances = 2, unread = 1),
            sender("alerts@hdfcbank.com", total = 5, txns = 4, funds = 1),
            sender("alerts@axisbank.com", total = 3, txns = 3),
        ), emptyList())
        val hdfc = banks.single { it.name == "HDFC Bank" }
        assertEquals(15, hdfc.emails); assertEquals(13, hdfc.read); assertEquals(1, hdfc.nothing); assertEquals(1, hdfc.notYet)
        assertEquals(87, hdfc.readShare)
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
        assertTrue(text.contains("HDFC Bank · exact alert reader · statements checked only with a Gemini key\n  Alert emails: 4. Read: 3 (75%). Read as nothing: 1. Not read yet: 0.\n  Statements: 0."))
        assertTrue(text.contains("ICICI Bank · general alert reader · statements checked only with a Gemini key"))
        assertTrue(text.contains("Canara Bank · exact alert reader · statements checked on this phone\n  Alert emails: 0. Read: 0. Read as nothing: 0. Not read yet: 0.\n  Statements: 1. Add up: 1. Do not add up: 0."))
        assertTrue(text.contains("Email reader: rules, then Gemini with the tester's own key"))
    }

    @Test fun anEmptyPhoneSaysSo() {
        val text = CoverageReport.text(emptyList(), "0.1 (1)", "16", LocalDate.of(2026, 12, 5), gemini = false)
        assertTrue(text.endsWith("No bank emails or statements yet."))
        assertTrue(text.contains("Email reader: rules and this phone only"))
    }
}
