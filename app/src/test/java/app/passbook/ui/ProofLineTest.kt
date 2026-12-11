package app.passbook.ui

import app.passbook.data.Account
import app.passbook.data.TxnRow
import app.passbook.statements.StatementDoc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Home's line under net worth and the account page's "Confirmed to" say how far the statements that add up reach, from the same
 * coverage the Sources page draws, and never "to <date>" as if cover were unbroken when it has gaps. Invented banks and digits.
 */
class ProofLineTest {
    private val teal = Account(1, "Teal Bank Savings", "bank", "3141", 1_000_00, 0, "statement", null)
    private val orbit = Account(2, "Orbit Card", "card", "2718", -500_00, 0, "statement", null)
    private val heron = Account(3, "Heron Bank Salary", "bank", "1618", 2_000_00, 0, null, null)
    private var n = 0

    private fun doc(a: Account, from: String, to: String, balanced: Boolean? = true) = StatementDoc("d${++n}", "e$n", "statements@bank.example", "Statement", "s$n.pdf", 0L, null, StatementDoc.READ,
        institution = a.name.substringBefore(" "), accountKind = a.kind, last4 = a.masked, periodFrom = "2026-$from", periodTo = "2026-$to", balanced = balanced)

    /** One row on the ledger's first and last day, so the span drawn is January to the end of November. */
    private val txns = listOf(row("2026-01-01"), row("2026-11-30"))
    private fun row(day: String) = TxnRow((++n).toLong(), LocalDate.parse(day).atTime(12, 0).atZone(app.passbook.data.MoneyTime.zone).toInstant().toEpochMilli(), -100_00, "Shop", null, null, null,
        teal.name, teal.masked, true, day.take(7), "Shop", null)

    private fun line(accounts: List<Account>, docs: List<StatementDoc>) = Proof.line(accounts, docs, emptyMap(), Coverage.perAccount(accounts, txns, docs))
    private fun words(accounts: List<Account>, docs: List<StatementDoc>) = Proof.words(line(accounts, docs) as Proof.Line.AddsUp)
    private fun months(a: Account, vararg m: Int, balanced: Boolean? = true) = m.map { k -> doc(a, "%02d-01".format(k), "%02d-%02d".format(k, java.time.YearMonth.of(2026, k).lengthOfMonth()), balanced) }

    @Test fun continuousCoverSaysHowFarItReachesAndNoGaps() {
        val l = line(listOf(teal), months(teal, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11))
        assertEquals(Proof.Line.AddsUp(1, 1, LocalDate.of(2026, 11, 30), 0), l)
        assertEquals("Adds up to your bank statements · to 30 Nov", Proof.words(l as Proof.Line.AddsUp))
    }

    @Test fun oneGapIsSaidAndTheDateIsStillTheNewestStatements() {
        assertEquals("Adds up to your bank statements · to 30 Nov · 1 gap", words(listOf(teal), months(teal, 1, 2, 3, 4, 6, 7, 8, 9, 10, 11)))
    }

    @Test fun earlierMonthsWithNoStatementAreGapsNotAShorterDate() {
        // January to August have no statement; September to November add up. The date is November's end, the stretch before is said.
        assertEquals("Adds up to your bank statements · to 30 Nov · 1 gap", words(listOf(teal), months(teal, 9, 10, 11)))
        assertEquals("Adds up to your bank statements · to 30 Nov · 5 gaps", words(listOf(teal), months(teal, 2, 4, 6, 8, 10, 11)))
    }

    @Test fun aStatementThatDoesNotAddUpWinsOverEverything() {
        val l = line(listOf(teal), months(teal, 9, 10) + months(teal, 11, balanced = false))
        assertTrue(l is Proof.Line.Off)
    }

    @Test fun noStatementsIsNotChecked() {
        assertEquals(Proof.Line.NotChecked, line(listOf(teal, orbit), emptyList()))
        // A statement with no totals to check is not proof either.
        assertEquals(Proof.Line.NotChecked, line(listOf(teal), months(teal, 10, 11, balanced = null)))
    }

    @Test fun severalAccountsSayHowManyAddUpToTheEarliestOfTheirDates() {
        val docs = months(teal, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11) + months(orbit, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
        assertEquals("2 of 3 accounts add up · to 31 Oct", words(listOf(teal, orbit, heron), docs))
        // A gap in one account is counted in the line.
        val gappy = months(teal, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11) + months(orbit, 1, 2, 3, 5, 6, 7, 8, 9, 10, 11)
        assertEquals("Adds up to your bank statements · to 30 Nov · 1 gap", words(listOf(teal, orbit), gappy))
    }

    @Test fun theAccountPageSaysConfirmedToWithItsGaps() {
        val all = listOf(teal)
        val cover = Coverage.perAccount(all, txns, months(teal, 9, 10, 11))!!
        assertEquals("Confirmed to 30 Nov · 1 gap", Proof.confirmed(Coverage.reach(cover.getValue(teal))))
        val whole = Coverage.perAccount(all, txns, months(teal, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11))!!
        assertEquals("Confirmed to 30 Nov", Proof.confirmed(Coverage.reach(whole.getValue(teal))))
        assertNull(Proof.confirmed(null))
        assertNull(Coverage.reach(Coverage.perAccount(all, txns, emptyList())!!.getValue(teal)))
    }

    @Test fun aStatementsCountsAreSaidInSentencesNotInRowsAndAlerts() {
        assertEquals("76 transactions match an alert. 12 more came from the statement alone. No alert is missing from the statement.", ProofWords.counts(76, 12, 0))
        assertEquals("1 transaction matches an alert. 1 more came from the statement alone. 1 alert is not in the statement.", ProofWords.counts(1, 1, 1))
        assertEquals("0 transactions match an alert. None came from the statement alone. 3 alerts are not in the statement.", ProofWords.counts(0, 0, 3))
    }

    @Test fun anAccountSaysHowManyOfItsTransactionsAStatementHasConfirmed() {
        assertEquals("76 of 88 transactions are in a statement", ProofWords.inStatements(76, 88))
        assertEquals("All 88 transactions are in a statement", ProofWords.inStatements(88, 88))
        assertEquals("None of the 88 transactions is in a statement yet", ProofWords.inStatements(0, 88))
        assertEquals("Its 1 transaction is in a statement", ProofWords.inStatements(1, 1)); assertEquals("Its 1 transaction is not in a statement yet", ProofWords.inStatements(0, 1))
        assertNull(ProofWords.inStatements(0, 0))
    }
}
