package app.passbook.ask

import app.passbook.data.Account
import app.passbook.data.FundBuy
import app.passbook.prices.FundPrice
import app.passbook.prices.Valuation
import app.passbook.ui.InvestedValue
import app.passbook.ui.NetWorth
import app.passbook.ui.PortfolioFigures
import app.passbook.ui.Rounded
import app.passbook.ui.askHoldings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * What investments are worth is one figure wherever it is said: the Investments page's headline and each fund's row, Home's
 * "Invested" tile, net worth, and Ask. The funds here were bought by email. One is at yesterday's price; one is at a price ten weeks
 * old, which every figure counts, at that price, and says it has; one has no price and one a price with no date, and those two are
 * left out of every figure and said to be. Invented funds, units and prices; today is 10 December 2026.
 *
 * The pages draw rupees and Ask says paise: the page's headline is its rows added up as they are drawn ([Rounded.total]), Ask's is
 * the same rows to the paisa. Each fund's figure is checked exactly, and the headline is checked to be Ask's funds as the rows show them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class FundScreenEqualityTest {
    private lateinit var b: ScreenBook
    private val today = LocalDate.of(2026, 12, 10)
    private val banyan = "Banyan Flexi Cap Fund Direct Growth"; private val tern = "Tern Liquid Fund Direct Growth"
    private val heron = "Heron Small Cap Fund Direct Growth"; private val ibis = "Ibis Midcap Fund Direct Growth"

    @Before fun open() { b = ScreenBook() }
    @After fun close() { b.close() }

    private fun day(m: Int, d: Int) = LocalDate.of(2026, m, d)

    private suspend fun seed() {
        b.open(Account(1, "Juniper Bank Savings", "bank", "5512", 84_300_00, b.at(day(12, 9)), "alert email", null),
            Account(2, "Larch Card", "card", "8043", -6_420_50, b.at(day(12, 9)), "alert email", null))
        b.dao.insertFundBuys(listOf(
            FundBuy("ORD-7001", banyan, 5_000_00, "48.123", "103.9004", b.at(day(8, 5)), ""), FundBuy("ORD-7002", banyan, 5_000_00, "46.877", "106.6621", b.at(day(9, 5)), ""),
            FundBuy("ORD-7003", tern, 20_000_00, "7.4321", "2691.0294", b.at(day(7, 14)), ""),
            FundBuy("ORD-7004", heron, 3_000_00, "20.5", "146.3415", b.at(day(10, 2)), ""),
            FundBuy("ORD-7005", ibis, 4_000_00, "10", "400.0000", b.at(day(10, 9)), "")))
        val checked = b.at(day(12, 10))
        b.db.priceDao().upsert(listOf(
            FundPrice(banyan, "100111", "Banyan Flexi Cap Fund - Direct Plan - Growth", "112.4567", "2026-12-09", checked, FundPrice.OK, checked, null),
            // The last price this fund has is 1 October's: older than four days, so it is an older price, and still counted.
            FundPrice(tern, "100222", "Tern Liquid Fund - Direct Plan - Growth", "2745.1234", "2026-10-01", b.at(day(10, 2)), FundPrice.OK, checked, null),
            FundPrice(heron, null, null, null, null, null, FundPrice.UNMATCHED, checked, null),
            // A price with no date cannot be said to be of any day: left out, like a fund with no price.
            FundPrice(ibis, "100444", "Ibis Midcap Fund - Direct Plan - Growth", "415.20", null, checked, FundPrice.OK, checked, null)))
    }

    private suspend fun portfolio() = Valuation.portfolio(b.dao.fundBuys().first(), b.db.priceDao().prices().first(), today)
    private suspend fun netWorth(p: Valuation.Portfolio) = NetWorth.of(b.accounts(), InvestedValue.of(p), "purchases read from email", emptyList())
    /** As the Ask screen builds it with no holdings statement read: net worth, and each fund as the Investments page values it. */
    private suspend fun ledger(n: NetWorth?) = Ledger(b.rows(), b.accounts(), today, netWorth = n,
        holdings = askHoldings(emptyList(), null, b.dao.fundBuys().first(), b.db.priceDao().prices().first(), emptyMap(), today, emptyMap()), titles = emptyMap())

    @Test fun whatInvestmentsAreWorthIsTheInvestmentsPagesAndHomesFigure() = runBlocking {
        seed()
        val p = portfolio(); val n = netWorth(p); val l = ledger(n)
        // The fund at an older price is counted at it; the two without a usable price are not.
        assertEquals(listOf(tern), p.older.map { it.scheme })
        assertEquals(setOf(heron, ibis), p.holdings.filter { !it.counted }.map { it.scheme }.toSet())
        // The screens agree with each other: the Investments headline and Home's "Invested" tile draw one figure, the rows added up.
        val shown = PortfolioFigures.headlineMinor(p)
        assertNotNull(shown)
        assertEquals(shown, n.tiles().single { it.first == app.passbook.ui.NetWorthShown.INVESTED }.second)
        assertEquals(shown, Rounded.total(PortfolioFigures.rows(p).filterNotNull()))

        val asked = Executor.ask(AskQuery(Intent.Holdings), l).answered
        val figure = (asked.figure as Figure.Money).minor
        // To the paisa it is the page's own value and net worth's Invested, the fund at the older price included.
        assertEquals(p.valueMinor, figure)
        assertEquals(n.investedMinor, figure)
        assertTrue(figure > p.holdings.single { it.scheme == banyan }.valueMinor!!)
        // Fund by fund it is the Investments page's rows (a fund left out has no figure on either), and those rows as drawn add up to the headline.
        assertEquals(p.holdings.map { it.scheme }.zip(PortfolioFigures.rows(p)).toSet(), asked.items.map { it.label to it.minor }.toSet())
        assertEquals(shown, Rounded.total(asked.items.mapNotNull { it.minor }))
        // Said with the figure, as the page says it: one fund is in it at an older price, and two are not in it at all.
        assertEquals("1 fund at its price as of 1 Oct", PortfolioFigures.olderNote(p, today))
        assertEquals("Includes ${p.older.size} holding at an older price; ${p.excluded} holdings not valued", asked.note)
        // Asked without net worth to hand (it is still being worked out), the figure is the same.
        assertEquals(figure, Executor.ask(AskQuery(Intent.Holdings), ledger(null)).paise)

        // Net worth: Home's hero as it is drawn, with Home's "Invested" tile inside it (the Investments page's headline).
        val worth = Executor.ask(AskQuery(Intent.Balance, balance = BalanceOf.NetWorth), l).answered
        assertEquals(n.totalShownMinor, (worth.figure as Figure.Money).minor)
        assertEquals(shown, worth.items.single { it.label == app.passbook.ui.NetWorthShown.INVESTED }.minor)
        assertTrue(worth.items.single { it.label == app.passbook.ui.NetWorthShown.INVESTED }.detail!!.contains("includes 1 holding at an older price"))

        // The gain: the page's own, on the funds that are counted, what was paid for them set against what they are worth.
        val gain = Executor.ask(AskQuery(Intent.Holdings, holdings = HoldingsShow.Gain), l).answered
        assertEquals(p.gainMinor, (gain.figure as Figure.Money).minor)
        assertEquals(listOf(p.investedCountedMinor, p.valueMinor), gain.stated.take(2).map { it.minor })

        // The day of the older price. The Investments page says "1 fund at its price as of 1 Oct". Handed each fund's older price's
        // day, as the page has it, Ask says the same day; the Ask screen does not hand it over yet, so above the note has no day.
        val dated = Ledger(b.rows(), b.accounts(), today, netWorth = n, titles = emptyMap(),
            holdings = p.holdings.map { h -> HoldingLine(h.scheme, h.valueMinor?.takeIf { h.counted }, h.investedMinor, h.navDate.takeIf { h in p.older }) })
        val withDay = Executor.ask(AskQuery(Intent.Holdings), dated).answered
        assertEquals(figure, (withDay.figure as Figure.Money).minor)
        assertEquals("Includes 1 holding at its price as of 1 Oct; ${p.excluded} holdings not valued", withDay.note)
        assertTrue(withDay.note!!.contains(PortfolioFigures.olderNote(p, today)!!.substringAfter("fund ")))
        assertTrue(withDay.items.single { it.label == tern }.detail!!.endsWith("at its price as of 1 Oct"))
        assertEquals(p.olderAsOf.toString(), ContextPack.build(dated).getJSONObject("holdings").getJSONObject("older_prices").getString("as_of"))

        // Full context: the tool and the context pack carry the same figures.
        assertEquals(p.valueMinor, figureOf(tool(l, "get_holdings")))
        assertEquals(p.gainMinor, figureOf(tool(l, "get_holdings", JSONObject().put("show", "gain"))))
        val pack = ContextPack.build(l)
        assertEquals(p.valueMinor, paiseOf(pack.getJSONObject("holdings").get("value")))
        assertEquals(p.excluded, pack.getJSONObject("holdings").getInt("not_valued"))
        assertEquals(shown, paiseOf(pack.getJSONObject("net_worth").get("invested")))

    }

    /** Funds are held and none has a price: the Investments page and Home show no figure for them, and Ask's net worth says so, never ₹0 invested. */
    @Test fun fundsHeldWithNoPriceAreNotValuedYetOnHomeAndInAsk() = runBlocking {
        b.open(Account(1, "Juniper Bank Savings", "bank", "5512", 84_300_00, b.at(day(12, 9)), "alert email", null))
        b.dao.insertFundBuys(listOf(FundBuy("ORD-7101", heron, 3_000_00, "20.5", "146.3415", b.at(day(10, 2)), "")))
        val checked = b.at(day(12, 10))
        b.db.priceDao().upsert(listOf(FundPrice(heron, null, null, null, null, null, FundPrice.UNMATCHED, checked, null)))
        val p = portfolio(); val n = netWorth(p)
        assertEquals(null, PortfolioFigures.headlineMinor(p))
        assertEquals(null, n.tiles().single { it.first == app.passbook.ui.NetWorthShown.INVESTED }.second)
        val worth = Executor.ask(AskQuery(Intent.Balance, balance = BalanceOf.NetWorth), ledger(n)).answered
        assertEquals(n.totalShownMinor, (worth.figure as Figure.Money).minor)
        assertEquals(null, worth.items.single { it.label == app.passbook.ui.NetWorthShown.INVESTED }.minor)
        assertEquals("Your net worth is ₹84,300: ₹84,300 in bank, less ₹0 on cards. Your investments are not valued yet, so they are not in it.", worth.sentence)
    }
}
