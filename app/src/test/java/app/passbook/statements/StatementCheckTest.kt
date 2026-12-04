package app.passbook.statements

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class StatementCheckTest {
    private val text = """
        Statement of account 01-10-2026 to 31-10-2026   Opening Balance 10,000.00
        03-10-2026 UPI/P2M/627712345678/CAFE AROMA      250.00              9,750.00
        05-10-2026 NEFT/LAKESHORE SOFTWARE/SALARY                 50,000.00 59,750.00
        09-10-2026 ATM WDL MAIN ROAD                  2,000.00             57,750.00
        Closing Balance 57,750.00
    """.trimIndent()
    private val from = LocalDate.of(2026, 1, 1); private val to = LocalDate.of(2026, 11, 5)
    private fun row(d: String, a: String, dir: String, b: String, desc: String = "x") = ParsedRow(d, desc, a, dir, b)

    @Test fun keepsRowsPrintedInTheText() {
        assertNotNull(StatementCheck.check(row("2026-10-03", "250.00", "out", "9750.00"), text, from, to))
        assertNotNull(StatementCheck.check(row("2026-10-03", "250", "out", "9,750.00"), text, from, to))
    }

    @Test fun dropsAnAmountOrDateThatIsNotPrinted() {
        assertNull(StatementCheck.check(row("2026-10-03", "260.00", "out", ""), text, from, to))
        assertNull(StatementCheck.check(row("2026-10-04", "250.00", "out", ""), text, from, to))
        assertNull(StatementCheck.check(row("2026-10-03", "50.00", "out", ""), text, from, to))   // part of 250.00, not an amount of its own
        assertNull(StatementCheck.check(row("2027-10-03", "250.00", "out", ""), text, from, to))
    }

    @Test fun balanceDecidesDirectionEvenWhenTheReaderIsWrong() {
        val rows = listOf(row("2026-10-03", "250.00", "in", "9750.00"), row("2026-10-05", "50000.00", "out", "59750.00"), row("2026-10-09", "2000.00", "out", "57750.00"))
            .map { StatementCheck.check(it, text, from, to)!! }
        val a = StatementCheck.assemble(false, rows, 1000000, 5775000)
        assertEquals(listOf(-25000L, 5000000L, -200000L), a.rows.map { it.amountMinor })
        assertTrue(a.rows.all { it.chained })
        assertEquals(true, a.balanced)
    }

    @Test fun newestFirstStatementsAreTurnedRound() {
        val rows = listOf(row("2026-10-09", "2000.00", "out", "57750.00"), row("2026-10-05", "50000.00", "in", "59750.00"), row("2026-10-03", "250.00", "out", "9750.00"))
            .map { StatementCheck.check(it, text, from, to)!! }
        val a = StatementCheck.assemble(false, rows, null, null)
        assertEquals(LocalDate.of(2026, 10, 3), a.rows.first().row.day)
        assertEquals(1000000L, a.openingMinor)
        assertEquals(true, a.balanced)
    }

    @Test fun aMissingRowShowsAsNotBalanced() {
        val rows = listOf(row("2026-10-03", "250.00", "out", "9750.00"), row("2026-10-09", "2000.00", "out", "57750.00")).map { StatementCheck.check(it, text, from, to)!! }
        assertEquals(false, StatementCheck.assemble(false, rows, 1000000, 5775000).balanced)
    }

    /**
     * Regression: an opening that did not lead into the first row read was set aside and one made up from that row, so a statement
     * whose first rows were lost (a part the reader could not read) still "added up". Its alerts were then marked Not counted.
     */
    @Test fun aDroppedFirstRowShowsAsNotBalanced() {
        val rows = listOf(row("2026-10-05", "50000.00", "in", "59750.00"), row("2026-10-09", "2000.00", "out", "57750.00")).map { StatementCheck.check(it, text, from, to)!! }
        val a = StatementCheck.assemble(false, rows, 1000000, 5775000)
        assertEquals(false, a.balanced)
        assertEquals(1000000L, a.openingMinor)   // the printed opening is kept, so the gap shown is the ₹250 that is missing
    }

    @Test fun withNoPrintedOpeningTheRowsOwnBalancesStillProveTheStatement() {
        val rows = listOf(row("2026-10-05", "50000.00", "in", "59750.00"), row("2026-10-09", "2000.00", "out", "57750.00")).map { StatementCheck.check(it, text, from, to)!! }
        assertEquals(true, StatementCheck.assemble(false, rows, null, 5775000).balanced)
    }

    @Test fun cardOwedIsNegativeAndTotalsAreChecked() {
        val card = "Previous balance 8,811.34  12/10/2026 MYNTRA 1,499.00 Dr  14/10/2026 PAYMENT RECEIVED 8,811.34 Cr  Total amount due 1,499.00"
        val rows = listOf(ParsedRow("2026-10-12", "MYNTRA", "1499.00", "out"), ParsedRow("2026-10-14", "PAYMENT RECEIVED", "8811.34", "in")).map { StatementCheck.check(it, card, from, to)!! }
        val a = StatementCheck.assemble(true, rows, 881134, 149900)
        assertEquals(listOf(-149900L, 881134L), a.rows.map { it.amountMinor })
        assertEquals(-149900L, a.closingMinor)
        assertEquals(true, a.balanced)
    }

    @Test fun partsNeverSplitAPage() {
        val pages = listOf("a".repeat(4000), "b".repeat(4000), "c".repeat(1000))
        val parts = StatementCheck.parts(pages, 6000)
        assertEquals(2, parts.size)
        assertTrue(parts[1].startsWith("b") && parts[1].contains("c"))
    }
}

class ColumnTagTest {
    private val from = LocalDate.of(2026, 1, 1); private val to = LocalDate.of(2026, 11, 5)
    private val text = """
        Txn Date Transaction Withdrawals Deposits Balance
        Opening Balance 10,000.00
        03-10-2026 UPI/P2A/627712345678/RAVI 1,250.00[withdrawal]
        /UPI/SOME BANK
        04-10-2026 UPI/P2A/627712345999/RAVI 1,250.00[deposit]
        05-10-2026 ATM WDL 500.00[withdrawal] 9,500.00[balance]
        Closing Balance 9,500.00
    """.trimIndent()

    @Test fun theColumnDecidesTheDirection() {
        val out = StatementCheck.check(ParsedRow("2026-10-03", "UPI/P2A/627712345678/RAVI", "1250.00", "in"), text, from, to)!!
        val inn = StatementCheck.check(ParsedRow("2026-10-04", "UPI/P2A/627712345999/RAVI", "1250.00", "out"), text, from, to)!!
        assertTrue(out.out && out.byColumn); assertTrue(!inn.out && inn.byColumn)
        val atm = StatementCheck.check(ParsedRow("2026-10-05", "ATM WDL", "500.00", "in"), text, from, to)!!
        assertEquals(950000L, atm.balanceMinor)
        val a = StatementCheck.assemble(false, listOf(out, inn, atm), 1000000, 950000)
        assertEquals(listOf(-125000L, 125000L, -50000L), a.rows.map { it.amountMinor })
        assertEquals(true, a.balanced)
    }

    @Test fun amountsAreReadInTheWaysIndianStatementsPrintThem() {
        val table = listOf("Rs. 1,234.00" to 123_400L, "Rs.1,23,456.78" to 12_345_678L, "INR 1,234" to 123_400L, "₹1,234.5" to 123_450L, "INR1,234.00" to 123_400L,
            "1,234.00 Cr" to 123_400L, "1,234.00 Dr" to 123_400L, "1,234.00 CR" to 123_400L, "(1,234.00)" to -123_400L, "-1,234.00" to -123_400L, "1,234.00" to 123_400L)
        for ((printed, minor) in table) assertEquals(printed, minor, StatementCheck.money(printed))
        assertNull(StatementCheck.money("1,234.567")); assertNull(StatementCheck.money("Rs."))
    }
}
