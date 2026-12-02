package app.passbook.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which mark each row of an answer carries: logos for payees, fund houses and banks; glyphs for categories and tags; never blank. */
class RowMarksTest {
    private val f = AskFixture
    private val l = f.ledger()

    private fun blocks(q: AskQuery, ledger: Ledger = l) = Present.blocks(f.answer(q, ledger), ledger)

    private fun marks(q: AskQuery, ledger: Ledger = l): List<RowMark> {
        val b = blocks(q, ledger)
        return b.filterIsInstance<Block.Table>().flatMap { t -> t.rows.map { it.mark } } +
            b.filterIsInstance<Block.Chart>().mapNotNull { it.chart as? AskChart.Ranked }.flatMap { r -> r.bars.map { it.mark } }
    }

    @Test fun topPayeesCarryTheirLogoOrMonogram() {
        val m = marks(AskQuery(Intent.Top, Measure.Spending, Period.Named(NamedPeriod.ThisMonth), by = GroupBy.Payee, n = 5))
        assertTrue(m.isNotEmpty()); assertTrue(m.all { it is RowMark.Payee })
    }

    @Test fun categoriesCarryEachTheirOwnGlyphNotOneForAll() {
        val m = marks(AskQuery(Intent.Top, Measure.Spending, Period.Named(NamedPeriod.ThisMonth), by = GroupBy.Category))
        assertTrue(m.isNotEmpty()); assertTrue(m.all { it is RowMark.Category })
        assertEquals(m.size, m.distinct().size)
        assertTrue(m.contains(RowMark.Category("Rent")))
    }

    @Test fun holdingsCarryTheFundHouseAndTheBoughtSinceRowANeutralMark() {
        val ledger = Ledger(f.rows, f.accounts, f.today, f.zone, holdings = listOf(HoldingLine("Parag Parikh Flexi Cap Fund Direct Growth", 10_000_00, null), HoldingLine(Present.SINCE, 2_000_00, 1_900_00)),
            titles = emptyMap(), categories = app.passbook.data.CategoryBook())
        val m = marks(AskQuery(Intent.Holdings, holdings = HoldingsShow.Value), ledger)
        assertEquals(listOf(RowMark.Fund("Parag Parikh Flexi Cap Fund Direct Growth"), RowMark.Neutral("since")), m)
    }

    @Test fun accountsAndStatementsCarryTheirBank() {
        val m = marks(AskQuery(Intent.Balance, balance = BalanceOf.CardOwed))
        assertTrue(m.isNotEmpty()); assertTrue(m.toString(), m.all { it is RowMark.Bank })
        val chips = blocks(AskQuery(Intent.Total, Measure.Spending, Period.Named(NamedPeriod.ThisMonth))).filterIsInstance<Block.Sources>().single().chips
        assertTrue(chips.filter { it.kind == SourceKind.Account || it.kind == SourceKind.Statement }.all { it.bank != null })
        assertTrue(chips.filter { it.kind == SourceKind.Rows }.all { it.bank == null })
    }
}
