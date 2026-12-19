package app.passbook.ui

import app.passbook.data.Account
import app.passbook.data.FundBuy
import app.passbook.data.NetWorthDay
import app.passbook.statements.Holding
import app.passbook.statements.StatementDoc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * The record of net worth kept one line a day, and what the net worth page reads off it: the change since the day before and
 * since the month began, the line it draws, and what it is made of by kind. Every account, holding and amount is invented.
 */
class NetWorthLogTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 11)
    private fun account(id: Long, kind: String, rupees: Long?) = Account(id, if (kind == "card") "Kaveri Card" else "Kaveri Bank", kind, "${4000 + id}", rupees?.let { it * 100 }, null, null, null)
    private fun day(d: LocalDate, bank: Long, funds: Long = 0, shares: Long = 0, owed: Long = 0, held: Long = 0) = NetWorthDay(d.toString(), bank * 100, funds * 100, shares * 100, held * 100, owed * 100, 0)
    private fun at(d: LocalDate, hour: Int = 18) = d.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private val doc = StatementDoc("m1:0", "m1", "s@broker.example", "Holdings", "h.pdf", 0, null, StatementDoc.READ, accountKind = "holdings", periodTo = "2026-11-30", rows = 3)
    private fun holding(i: Int, isin: String, name: String, qty: String, rate: String, value: Long, nav: String? = null, source: String? = null) =
        Holding("m1:0", i, isin, name, qty, rate, value * 100, nav, nav?.let { "2026-12-10" }, source)

    // ---- what it is made of

    @Test fun holdingsAreSplitIntoFundsAndSharesAndTheTwoAddUpToInvestments() {
        val held = listOf(
            holding(0, "INF000A01011", "ZENITH FLEXI DP GR", "100", "90", 9_000, "94.8149", "amfi"),      // a fund: 9,481.49
            holding(1, "INE000B01010", "BANYAN FORGE", "10", "700", 7_000, "738.45", "bse"),              // a share: 7,384.50
            holding(2, "INF000E01017", "ZENITH NIFTY ETF", "20", "250", 5_000, "252.35", "bse"),          // an ETF, listed with shares: 5,047.00
        )
        val n = NetWorth.assemble(listOf(account(1, "bank", 50_000)), emptyList(), held, doc, emptyList(), emptyList(), emptyMap(), today)
        assertEquals(9_481_00L, n.fundsShownMinor)
        assertEquals(7_385_00L + 5_047_00L, n.sharesShownMinor)
        assertEquals(n.investedShownMinor, n.fundsShownMinor + n.sharesShownMinor)
    }

    @Test fun fundsBoughtSinceTheStatementCountAsFunds() {
        val held = listOf(holding(1, "INE000B01010", "BANYAN FORGE", "10", "700", 7_000))
        val bought = FundBuy("G1", "Cedar Small Cap Fund Direct Growth", 5_000_00, "10", "500", at(LocalDate.of(2026, 12, 3)), "")
        val n = NetWorth.assemble(listOf(account(1, "bank", 50_000)), emptyList(), held, doc, listOf(bought), emptyList(), emptyMap(), today)
        assertEquals("no price yet, so at what was paid", 5_000_00L, n.fundsShownMinor)
        assertEquals(7_000_00L, n.sharesShownMinor)
    }

    @Test fun withNoStatementEverythingReadFromPurchaseEmailsIsAFund() {
        val n = NetWorth.of(listOf(account(1, "bank", 50_000)), InvestedValue(751_50, 0, 0, listOf(200_50, 400_50, 150_50)), "purchases read from email", emptyList())
        assertEquals(n.investedShownMinor, n.fundsShownMinor); assertEquals(0L, n.sharesShownMinor)
    }

    @Test fun assetsAreListedByKindWithEachOnesShareAndAddUpToWhatIsOwnedBeforeDebt() {
        val n = NetWorth.of(listOf(account(1, "bank", 60_000), account(2, "card", -10_000), account(3, "card", 500)),
            InvestedValue(40_000_00, 0, 0, listOf(30_000_00, 10_000_00), listedParts = listOf(10_000_00)), "Groww statement", emptyList())
        val classes = n.assetClasses()
        assertEquals(listOf("Bank accounts" to 60_000_00L, "Mutual funds" to 30_000_00L, "Stocks and ETFs" to 10_000_00L, "Held for you on cards" to 500_00L), classes.map { it.label to it.minor })
        assertEquals(listOf("59.7", "29.9", "10.0", "0.5"), classes.map { it.share })
        assertEquals(n.assetsShownMinor, classes.sumOf { it.minor })
        assertEquals(n.totalShownMinor, n.assetsShownMinor - n.owedShownMinor)
    }

    @Test fun aKindWithNothingInItIsNotListedButBankAlwaysIs() {
        val n = NetWorth.of(listOf(account(1, "bank", 0)), InvestedValue(0, 0, 0), "purchases read from email", emptyList())
        assertEquals(listOf("Bank accounts"), n.assetClasses().map { it.label })
    }

    @Test fun aProvidentFundBalanceIsAKindOfItsOwnAndIsInTheTotalAndTheDaysLine() {
        val epf = listOf(app.passbook.statements.EpfBalance("added-1:0", "M1", "ZENITH MILLS", "2026-11-30", 4_12_340_00, 1_26_250_00, 1_95_000_00))
        val n = NetWorth.assemble(listOf(account(1, "bank", 61_410)), emptyList(), emptyList(), null, emptyList(), emptyList(), emptyMap(), today, epf = epf)
        assertEquals(listOf("Bank accounts" to 61_410_00L, "Provident fund (EPF)" to 5_38_590_00L), n.assetClasses().map { it.label to it.minor })
        assertEquals(6_00_000_00L, n.totalShownMinor); assertEquals(n.totalShownMinor, n.shown.lines().sumOf { it.second })
        assertEquals(listOf("In bank", "Investments", "Provident fund", "On cards"), n.shown.lines().map { it.first })
        assertEquals("Includes ₹5,38,590 in provident fund", n.shown.heldNote())
        assertEquals(LocalDate.of(2026, 11, 30), n.providentAsOn)
        val line = NetWorthLog.dayOf(n, today, 0)!!
        assertEquals(5_38_590_00L, line.epfMinor); assertEquals(6_00_000_00L, line.netMinor)
    }

    @Test fun moneyHeldOnCardsAndAProvidentFundAreBothSaidUnderTheHeadline() {
        val s = NetWorthShown.of(listOf(1_000_00L), heldOnCardsMinor = 151_00L, providentParts = listOf(2_000_00L))
        assertEquals("Includes ₹151 held for you on cards and ₹2,000 in provident fund", s.heldNote())
        assertEquals(3_151_00L, s.totalMinor)
    }

    // ---- the day's line

    @Test fun aDaysLineHoldsTheFiguresAsThePageShowedThem() {
        val n = NetWorth.of(listOf(account(1, "bank", 60_000), account(2, "card", -10_000)), InvestedValue(40_000_50, 0, 0, listOf(30_000_50, 10_000_00), listedParts = listOf(10_000_00)), "Groww statement", emptyList())
        val line = NetWorthLog.dayOf(n, today, 99L)!!
        assertEquals(NetWorthDay("2026-12-11", 60_000_00, 30_001_00, 10_000_00, 0, 10_000_00, 99L), line)
        assertEquals(n.totalShownMinor, line.netMinor); assertEquals(n.assetsShownMinor, line.assetsMinor)
    }

    @Test fun noLineIsKeptWhenThereIsNoFigureToKeep() {
        assertNull("no balance known", NetWorthLog.dayOf(NetWorth.of(listOf(account(1, "bank", null)), InvestedValue(0, 0, 0), "x", emptyList()), today, 0))
        assertNull("nothing at all", NetWorthLog.dayOf(NetWorth.of(emptyList(), InvestedValue(0, 0, 0), "x", emptyList()), today, 0))
        assertNull("funds held and none valued yet", NetWorthLog.dayOf(NetWorth.of(listOf(account(1, "bank", 5)), InvestedValue(0, 0, 2, emptyList(), unchecked = 2), "x", emptyList()), today, 0))
        val notRead = NetWorth.of(listOf(account(1, "bank", 5)), InvestedValue(0, 0, 0), "x", emptyList()).also { it.ready = false }
        assertNull("investments not read yet", NetWorthLog.dayOf(notRead, today, 0))
    }

    // ---- change

    @Test fun theDailyChangeIsAgainstTheLastDayRecordedBeforeToday() {
        val days = listOf(day(today.minusDays(4), 100_000), day(today.minusDays(1), 104_000), day(today, 105_000))
        assertEquals(NetWorthLog.Change(today.minusDays(1), 1_500_00), NetWorthLog.sinceLast(days, today, 105_500_00))
    }

    @Test fun onTheFirstDayRecordedThereIsNoChangeToShow() {
        assertNull(NetWorthLog.sinceLast(listOf(day(today, 105_000)), today, 105_000_00))
        assertNull(NetWorthLog.sinceLast(emptyList(), today, 105_000_00))
        assertNull(NetWorthLog.thisMonth(listOf(day(today, 105_000)), today, 105_000_00))
    }

    @Test fun theMonthsChangeIsAgainstTheLastDayOfTheMonthBefore() {
        val days = listOf(day(LocalDate.of(2026, 11, 28), 90_000), day(LocalDate.of(2026, 11, 30), 92_000), day(LocalDate.of(2026, 12, 5), 99_000))
        assertEquals(NetWorthLog.Change(LocalDate.of(2026, 11, 30), 13_000_00), NetWorthLog.thisMonth(days, today, 105_000_00))
    }

    @Test fun withNothingRecordedLastMonthTheMonthsChangeStartsAtItsFirstRecordedDay() {
        val days = listOf(day(LocalDate.of(2026, 12, 3), 95_000), day(LocalDate.of(2026, 12, 5), 99_000))
        assertEquals(NetWorthLog.Change(LocalDate.of(2026, 12, 3), 10_000_00), NetWorthLog.thisMonth(days, today, 105_000_00))
    }

    // ---- the line drawn

    @Test fun eachRecordedDayIsOnePointOfNetWorthOfAssetsOrOfWhatIsOwed() {
        val days = listOf(day(today.minusDays(1), 100_000, funds = 20_000, shares = 5_000, owed = 10_000, held = 500), day(today, 101_000, funds = 21_000, shares = 5_000, owed = 9_000))
        assertEquals(listOf(115_500_00L, 118_000_00L), NetWorthLog.points(days, NetWorthLog.Line.Net, zone).map { it.value })
        assertEquals(listOf(125_500_00L, 127_000_00L), NetWorthLog.points(days, NetWorthLog.Line.Assets, zone).map { it.value })
        assertEquals(listOf(10_000_00L, 9_000_00L), NetWorthLog.points(days, NetWorthLog.Line.Owed, zone).map { it.value })
        assertEquals(listOf(today.minusDays(1), today), NetWorthLog.points(days, NetWorthLog.Line.Net, zone).map { java.time.Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() })
    }

    /** Before the first recorded day the page can still say what the bank held and what each holdings statement printed. */
    @Test fun daysBeforeTheRecordBeganAreFilledFromBankBalancesAndHoldingsStatements() {
        val first = LocalDate.of(2026, 12, 10)
        val bank = listOf(TrendPoint(at(LocalDate.of(2026, 10, 20)), 40_000_00), TrendPoint(at(LocalDate.of(2026, 11, 15)), 55_000_00), TrendPoint(at(LocalDate.of(2026, 12, 2)), 60_000_00), TrendPoint(at(first), 61_000_00))
        val statements = listOf(TrendPoint(at(LocalDate.of(2026, 10, 31)), 20_000_00), TrendPoint(at(LocalDate.of(2026, 11, 30)), 24_000_00))
        val earlier = NetWorthLog.earlier(first, bank, statements, zone)
        assertEquals("the bank alone until a statement exists, then with the newest statement's total; nothing from the first recorded day on",
            listOf(40_000_00L, 55_000_00L + 20_000_00L, 60_000_00L + 24_000_00L), earlier.map { it.value })
    }

    @Test fun withNoRecordYetEveryBankDayIsFilled() {
        assertEquals(2, NetWorthLog.earlier(null, listOf(TrendPoint(at(today.minusDays(2)), 1), TrendPoint(at(today.minusDays(1)), 2)), emptyList(), zone).size)
    }

    @Test fun theLineIsEarlierDaysFilledInThenEachRecordedDayThenNow() {
        val first = LocalDate.of(2026, 12, 9)
        val days = listOf(day(first, 60_000, funds = 24_000, owed = 5_000), day(today.minusDays(1), 61_000, funds = 24_500, owed = 5_000), day(today, 1, funds = 1))
        val bank = listOf(TrendPoint(at(LocalDate.of(2026, 12, 2)), 58_000_00), TrendPoint(at(first), 60_000_00))
        val s = NetWorthLog.series(days, NetWorthLog.Line.Net, today, nowMinor = 81_000_00, nowAt = at(today, 20), bankDaily = bank, statements = listOf(TrendPoint(at(LocalDate.of(2026, 11, 30)), 24_000_00)), zone = zone)
        assertEquals("today's stored line gives way to the figure on screen", listOf(82_000_00L, 79_000_00L, 80_500_00L, 81_000_00L), s.points.map { it.value })
        assertEquals("the page says from which day card debt is in the line", first, s.filledBefore)
    }

    // Regression: with nothing recorded before today the chart drew the filled-in days and called them "as this page showed it".
    @Test fun withNoRecordYetTheFilledInDaysAreSaidToRunUpToToday() {
        val s = NetWorthLog.series(emptyList(), NetWorthLog.Line.Net, today, nowMinor = 81_000_00, nowAt = at(today, 20), bankDaily = listOf(TrendPoint(at(today.minusDays(3)), 58_000_00)), statements = emptyList(), zone = zone)
        assertEquals(2, s.points.size); assertEquals(today, s.filledBefore)
        assertNull("nothing to fill: no note", NetWorthLog.series(emptyList(), NetWorthLog.Line.Net, today, 1, at(today, 20), emptyList(), emptyList(), zone).filledBefore)
    }

    @Test fun whatIsOwedHasNoEarlierDaysBecauseNoneAreKnown() {
        val days = listOf(day(today.minusDays(1), 61_000, owed = 5_000))
        val s = NetWorthLog.series(days, NetWorthLog.Line.Owed, today, nowMinor = 4_000_00, nowAt = at(today, 20), bankDaily = listOf(TrendPoint(at(LocalDate.of(2026, 12, 2)), 58_000_00)), statements = emptyList(), zone = zone)
        assertEquals(listOf(5_000_00L, 4_000_00L), s.points.map { it.value }); assertNull(s.filledBefore)
    }

    @Test fun whatEachCardOwesIsListedAndACardInCreditOwesNothing() {
        val owed = NetWorthLog.owed(listOf(account(1, "bank", 60_000), account(2, "card", -10_000), account(3, "card", 500), account(4, "card", null)))
        assertEquals(listOf(2L to 10_000_00L, 3L to 0L, 4L to null), owed.map { it.first.id to it.second })
    }

    @Test fun theWordsUnderTheFigureSayWhichDayTheChangeIsFrom() {
        assertEquals("▲ ₹1,500" to "since 10 Dec", NetWorthLog.words(NetWorthLog.Change(LocalDate.of(2026, 12, 10), 1_500_00)))
        assertEquals("▼ ₹2,000" to "since 30 Nov", NetWorthLog.words(NetWorthLog.Change(LocalDate.of(2026, 11, 30), -2_000_00)))
        assertEquals("No change" to "since 10 Dec", NetWorthLog.words(NetWorthLog.Change(LocalDate.of(2026, 12, 10), 20)))
    }
}
