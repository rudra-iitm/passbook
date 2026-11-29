package app.passbook.statements

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class HoldingsCheckTest {
    private val text = """
        HOLDINGS BALANCE
        As on 31-10-2026
        INF123A01AB1 SAMPLE ARBF D-GROW 4162.28 4162.28 0.00 0.00 0.00 0.00 0.00 0.00 43.71 181933.26
        INF456B01CD GOLD ETF 2.00 2.00 0.00 0.00 0.00 0.00 0.00 0.00 101.50 203.00
        2
        Total 182136.26
    """.trimIndent()

    @Test fun keepsALineWhoseNumbersArePrintedAndMultiplyOut() {
        val h = HoldingsCheck.check(ParsedHolding("INF123A01AB1", "SAMPLE ARBF D-GROW", "4162.28", "43.71", "181933.26"), text)
        assertNotNull(h); assertEquals(18193326L, h!!.valueMinor)
    }

    @Test fun acceptsAnIsinThatWrappedOntoTheNextLine() {
        assertNotNull(HoldingsCheck.check(ParsedHolding("INF456B01CD2", "GOLD ETF", "2.00", "101.50", "203.00"), text))
    }

    @Test fun dropsMisreadNumbers() {
        assertNull(HoldingsCheck.check(ParsedHolding("INF123A01AB1", "SAMPLE", "4162.28", "43.71", "181933.27"), text))   // value not printed
        assertNull(HoldingsCheck.check(ParsedHolding("INF123A01AB1", "SAMPLE", "4162.28", "101.50", "181933.26"), text))  // printed, but does not multiply out
        assertNull(HoldingsCheck.check(ParsedHolding("INF999Z01ZZ9", "SAMPLE", "4162.28", "43.71", "181933.26"), text))   // ISIN not in the statement
    }

    @Test fun totalIsChecked() {
        val rows = listOf(ParsedHolding("INF123A01AB1", "A", "4162.28", "43.71", "181933.26"), ParsedHolding("INF456B01CD2", "B", "2.00", "101.50", "203.00")).map { HoldingsCheck.check(it, text)!! }
        assertEquals(true, HoldingsCheck.addsUp(rows, "182136.26", text))
        assertEquals(false, HoldingsCheck.addsUp(rows.take(1), "182136.26", text))
        assertNull(HoldingsCheck.addsUp(rows, "", text))
    }
}

class HoldingNamesTest {
    @Test fun tidiesAPrintedName() = assertEquals("Kotak Arbfd DP Grow", HoldingNames.tidy("KOTAK ARBFD DP GROW"))

    @Test fun acceptsOnlyExpansionsThatStartTheSameWay() {
        org.junit.Assert.assertTrue(HoldingNames.plausible("NATIONAL STOCK EX-EQ", "National Stock Exchange of India"))
        org.junit.Assert.assertTrue(HoldingNames.plausible("ICICIPRU GOLD ETF", "ICICI Prudential Gold ETF"))
        org.junit.Assert.assertFalse(HoldingNames.plausible("NATIONAL STOCK EX-EQ", "Reliance Industries"))
        org.junit.Assert.assertFalse(HoldingNames.plausible("NATIONAL STOCK EX-EQ", ""))
    }
}

class HoldingKindTest {
    private fun h(isin: String, name: String) = Holding("d", 0, isin, name, "1", "1", 100)
    @Test fun fundsSharesAndEtfsAreToldApart() {
        assertEquals(app.passbook.ui.HoldingKind.Fund, app.passbook.ui.HoldingKind.of(h("INF174K01LC6", "KOTAK ARBFD DP GROW")))
        assertEquals(app.passbook.ui.HoldingKind.Listed, app.passbook.ui.HoldingKind.of(h("INE721I01024", "NATIONAL STOCK EX-EQ")))
        assertEquals(app.passbook.ui.HoldingKind.Listed, app.passbook.ui.HoldingKind.of(h("INF109KC1NT3", "ICICIPRU GOLD ETF")))
        assertEquals(app.passbook.ui.HoldingKind.Listed, app.passbook.ui.HoldingKind.of(h("INF109KC1NT3", "ICICIPRU GOLD"), mapOf("INF109KC1NT3" to "ICICI Prudential Gold ETF")))
    }
}
