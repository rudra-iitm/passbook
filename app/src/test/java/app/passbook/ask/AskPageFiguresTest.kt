package app.passbook.ask

import app.passbook.data.Account
import app.passbook.data.FundBuy
import app.passbook.prices.FundPrice
import app.passbook.prices.Valuation
import app.passbook.statements.Holding
import app.passbook.statements.StatementDoc
import app.passbook.ui.HeldValues
import app.passbook.ui.HoldingValue
import app.passbook.ui.PortfolioFigures
import app.passbook.ui.Rounded
import app.passbook.ui.askHoldings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * A total Ask says is the total its page draws: the page's rows as they read, each to the rupee, added up ([Rounded.total]). Rows
 * that each end in half a rupee are where that and the paise added up part ways, so every case here has three of them. Also what
 * the Ask screen hands over about each holding's price. Invented banks, funds and amounts; today is 10 December 2026.
 */
class AskPageFiguresTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 10)
    private fun at(day: LocalDate) = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    private fun ask(q: AskQuery, l: Ledger) = (Executor.ask(q, l) as Outcome.Answered).answer
    private fun money(a: Answer) = (a.figure as Figure.Money).minor

    private fun buy(id: String, scheme: String, units: String, nav: String, paid: Long) = FundBuy(id, scheme, paid, units, nav, at(LocalDate.of(2026, 8, 5)), "")
    private fun price(scheme: String, nav: String, day: String) = FundPrice(scheme, "100" + scheme.length, scheme, nav, day, at(today), FundPrice.OK, at(today), null)
    private val banyan = "Banyan Flexi Cap Fund Direct Growth"; private val tern = "Tern Liquid Fund Direct Growth"; private val ibis = "Ibis Midcap Fund Direct Growth"

    private val statement = StatementDoc("d1", "e1", "statements@meadow.example", "Holdings", "holdings.pdf", 0L, null, StatementDoc.READ, periodTo = "2026-11-30")
    private val asOn = LocalDate.of(2026, 11, 30)
    // Valued at the statement's own rate: no price newer than the statement, and nothing entered.
    private val atStatement = Holding("d1", 0, "INE000A00011", "HARBOUR EXCHANGE", "8.00", "1750.0625", 14_000_50)
    // AMFI lists this one, with a price newer than the statement: 10 units at ₹930.05.
    private val live = Holding("d1", 1, "INF000B00022", "MEADOW INDEX FD DP GROW", "10", "915.00", 9_150_00, "930.05", "2026-12-09")
    // No price can be fetched; the owner entered what it is worth on 5 December, after the statement.
    private val entered = Holding("d1", 2, "INE000C00033", "CEDAR MILLS", "5.00", "400.00", 2_000_00)
    private val held = listOf(atStatement, live, entered)
    private val values = mapOf(entered.isin to HeldValues.Entered(2_150_50, LocalDate.of(2026, 12, 5)))
    private val names = mapOf(atStatement.isin to "Harbour Exchange", live.isin to "Meadow Index Fund", entered.isin to "Cedar Mills")

    @Test fun aLineAtTheStatementsOwnRateIsHandedOverWithTheStatementsDay() {
        val lines = askHoldings(held, statement, emptyList(), emptyList(), values, today, names).associateBy { it.name }
        // Its figure is the statement's, true on the statement's day: 30 November, ten days ago.
        assertEquals(asOn, lines.getValue("Harbour Exchange").olderPriceAsOf)
        // A live price is today's, and a figure the owner entered is theirs: neither is an older price.
        assertNull(lines.getValue("Meadow Index Fund").olderPriceAsOf)
        assertNull(lines.getValue("Cedar Mills").olderPriceAsOf)
        val a = ask(AskQuery(Intent.Holdings), Ledger(emptyList(), emptyList(), today, zone, holdings = lines.values.toList()))
        assertEquals("Includes 1 holding at its price as of 30 Nov", a.note)
        assertTrue(a.items.single { it.label == "Harbour Exchange" }.detail!!.endsWith("at its price as of 30 Nov"))
        assertEquals("2026-11-30", ContextPack.build(Ledger(emptyList(), emptyList(), today, zone, holdings = lines.values.toList())).getJSONObject("holdings").getJSONObject("older_prices").getString("as_of"))
        // A statement with no date printed gives no day to say, and its lines are then valued at their newest price whatever its day.
        assertTrue(askHoldings(held, statement.copy(periodTo = null), emptyList(), emptyList(), values, today, names).all { it.olderPriceAsOf == null })
    }

}
