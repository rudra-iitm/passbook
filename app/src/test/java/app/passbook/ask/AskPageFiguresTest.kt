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

    @Test fun theBankTotalIsTheAccountsPagesTotal() {
        val banks = listOf(
            Account(1, "Tamarind Bank Savings", "bank", "4410", 40_000_50, at(today), "alert email", null),
            Account(2, "Kaveri Bank Salary", "bank", "4821", 25_300_50, at(today), "alert email", null),
            Account(3, "Meadow Bank Savings", "bank", "9027", 1_200_50, at(today), "statement", null))
        // The rows read ₹40,001, ₹25,301 and ₹1,201: "₹66,503 in all" on the Accounts page and "In bank" on Home.
        val shown = Rounded.total(banks.map { it.balanceMinor!! })
        assertEquals(66_503_00L, shown)
        val a = ask(AskQuery(Intent.Balance, balance = BalanceOf.All), Ledger(emptyList(), banks, today, zone))
        // The paise added up are ₹66,501.50, which is on no screen.
        assertEquals(shown, money(a))
        assertEquals("Your bank accounts hold ₹66,503.", a.sentence)
        // Each account under it is its own figure exactly, and the rows as drawn add up to the total.
        assertEquals(banks.map { it.balanceMinor }, a.items.map { it.minor })
        assertEquals(shown, Rounded.total(a.items.mapNotNull { it.minor }))
        // One with no balance is left out of the figure and said to be.
        val withUnknown = ask(AskQuery(Intent.Balance, balance = BalanceOf.All), Ledger(emptyList(), banks + Account(4, "Heron Bank Savings", "bank", "1618", null, null, null, null), today, zone))
        assertEquals(shown, money(withUnknown))
        assertEquals("Your bank accounts hold ₹66,503, leaving out 1 with no known balance.", withUnknown.sentence)
    }

    private fun buy(id: String, scheme: String, units: String, nav: String, paid: Long) = FundBuy(id, scheme, paid, units, nav, at(LocalDate.of(2026, 8, 5)), "")
    private fun price(scheme: String, nav: String, day: String) = FundPrice(scheme, "100" + scheme.length, scheme, nav, day, at(today), FundPrice.OK, at(today), null)
    private val banyan = "Banyan Flexi Cap Fund Direct Growth"; private val tern = "Tern Liquid Fund Direct Growth"; private val ibis = "Ibis Midcap Fund Direct Growth"

    @Test fun fundsBoughtByEmailAreTheInvestmentsPagesHeadline() {
        // One unit each, at ₹1,200.50, ₹800.50 and ₹450.50. Tern's last price is 1 October's: an older price, and still counted.
        val buys = listOf(buy("ORD-8001", banyan, "1", "1100.00", 1_100_00), buy("ORD-8002", tern, "1", "790.00", 790_00), buy("ORD-8003", ibis, "1", "400.00", 400_00))
        val prices = listOf(price(banyan, "1200.50", "2026-12-09"), price(tern, "800.50", "2026-10-01"), price(ibis, "450.50", "2026-12-09"))
        val p = Valuation.portfolio(buys, prices, today)
        val shown = PortfolioFigures.headlineMinor(p)
        // The rows read ₹1,201, ₹801 and ₹451.
        assertEquals(2_453_00L, shown)
        assertEquals(2_451_50L, p.valueMinor)
        val lines = askHoldings(emptyList(), null, buys, prices, emptyMap(), today, emptyMap())
        val l = Ledger(emptyList(), emptyList(), today, zone, holdings = lines)
        val a = ask(AskQuery(Intent.Holdings), l)
        assertEquals(shown, money(a))
        assertTrue(a.sentence, a.sentence.startsWith("Your investments are worth ₹2,453 across 3 holdings"))
        assertEquals(shown, Rounded.total(a.items.mapNotNull { it.minor }))
        // Full context is handed the same figure, in the tool's result and in the context pack.
        assertEquals(shown, figureOf(tool(l, "get_holdings")))
        assertEquals(shown, paiseOf(ContextPack.build(l).getJSONObject("holdings").get("value")))
        // The older price's day comes with the fund it belongs to, and with no other.
        assertEquals(listOf(tern to LocalDate.of(2026, 10, 1)), lines.filter { it.olderPriceAsOf != null }.map { it.name to it.olderPriceAsOf })
        assertEquals(listOf(tern), p.older.map { it.scheme })
        assertEquals("Includes 1 holding at its price as of 1 Oct", a.note)
        assertTrue(a.note!!.endsWith(PortfolioFigures.olderNote(p, today)!!.substringAfter("fund ")))
    }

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

    @Test fun holdingsFromAStatementAreTheInvestmentsPagesTotal() {
        // ₹14,000.50, ₹9,300.50 and ₹2,150.50: the rows read ₹14,001, ₹9,301 and ₹2,151.
        val shown = Rounded.total(held.map { HoldingValue(it, asOn, values[it.isin]).valueMinor })
        assertEquals(25_453_00L, shown)
        val lines = askHoldings(held, statement, emptyList(), emptyList(), values, today, names)
        assertEquals(listOf(14_000_50L, 9_300_50L, 2_150_50L), lines.map { it.valueMinor })
        val l = Ledger(emptyList(), emptyList(), today, zone, holdings = lines)
        val a = ask(AskQuery(Intent.Holdings), l)
        // The paise added up are ₹25,451.50, which is on no screen.
        assertEquals(shown, money(a))
        assertTrue(a.sentence, a.sentence.startsWith("Your investments are worth ₹25,453 across 3 holdings"))
        assertEquals(shown, figureOf(tool(l, "get_holdings")))
        assertEquals(shown, paiseOf(ContextPack.build(l).getJSONObject("holdings").get("value")))
    }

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

    @Test fun purchasesSinceTheStatementAreALineOfTheirOwnWithNoOlderDay() {
        // Bought on 4 December, after the statement: one unit, priced yesterday at ₹1,200.50.
        val buys = listOf(FundBuy("ORD-8101", banyan, 1_100_00, "1", "1100.00", at(LocalDate.of(2026, 12, 4)), ""))
        val lines = askHoldings(held, statement, buys, listOf(price(banyan, "1200.50", "2026-12-09")), values, today, names)
        val since = lines.single { it.name == Present.SINCE }
        assertEquals(1_200_50L, since.valueMinor); assertEquals(1_100_00L, since.investedMinor); assertNull(since.olderPriceAsOf)
        // Four rows now: ₹14,001, ₹9,301, ₹2,151 and ₹1,201, the total the Investments page draws over them.
        assertEquals(26_654_00L, money(ask(AskQuery(Intent.Holdings), Ledger(emptyList(), emptyList(), today, zone, holdings = lines))))
    }
}
