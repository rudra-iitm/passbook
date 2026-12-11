package app.passbook.ui

import app.passbook.data.FundBuy
import app.passbook.data.PaidFor
import app.passbook.data.TxnRow
import app.passbook.data.Xirr
import app.passbook.prices.FundPrice
import app.passbook.prices.Valuation
import app.passbook.statements.Holding
import app.passbook.statements.StatementDoc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.ZoneId

/**
 * What the holding page shows, and that it is what the fund's row on the Investments tab shows. Every fund, bank, broker, ISIN,
 * date and amount here is invented.
 */
class HoldingDetailTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 10)
    private fun at(day: LocalDate, hour: Int = 12) = day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private fun d(month: Int, day: Int, year: Int = 2026) = LocalDate.of(year, month, day)

    private val juniper = "Juniper Flexi Cap Fund Direct Growth"
    private val larch = "Larch Index Fund Direct Growth"
    private val sorrel = "Sorrel Small Cap Fund Direct Growth"
    private val isin = "INF000J01011"

    private fun buy(order: String, scheme: String, day: LocalDate, rupees: Long, units: String, nav: String) = FundBuy(order, scheme, rupees * 100, units, nav, at(day), "")
    private fun price(scheme: String, nav: String?, date: String?, status: String = FundPrice.OK, error: String? = null) =
        FundPrice(scheme, "100001", "$scheme, as AMFI lists it", nav, date, if (nav != null) at(today, 6) else null, status, at(today, 6), error)
    private fun paid(id: Long, day: LocalDate, rupees: Long, category: String = "Investment", excluded: Boolean = false) =
        TxnRow(id, at(day, 10), -rupees * 100, "Meadow Invest", 15, category, "transfer", "Tamarind Bank Savings", "3021", true, day.toString().take(7), "MEADOW INVEST", "rule", excluded = excluded)
    private fun statement(asOn: LocalDate?, balanced: Boolean? = true) = StatementDoc("m1:0", "m1", "statements@meadow.example", "Holdings statement", "holdings.pdf", at(today, 8), null, StatementDoc.READ,
        institution = "Meadow", accountKind = "holdings", periodTo = asOn?.toString(), closingMinor = 1_098_000, rows = 1, balanced = balanced)
    private fun line(name: String = "JUNIPER FLEXI CAP FUND - DIRECT PLAN - GROWTH", nav: String? = null, navDate: String? = null, id: String = isin, quantity: String = "180.000", rate: String = "61.0000", valueMinor: Long = 1_098_000) =
        Holding("m1:0", 0, id, name, quantity, rate, valueMinor, nav, navDate)

    // Three monthly purchases of ₹5,000: 100 + 80 + 80 = 260 units for ₹15,000. At a NAV of 64.25 that is ₹16,705.
    private val j1 = buy("J1", juniper, d(9, 7), 5_000, "100.000", "50.0000")
    private val j2 = buy("J2", juniper, d(10, 7), 5_000, "80.000", "62.5000")
    private val j3 = buy("J3", juniper, d(11, 7), 5_000, "80.000", "62.5000")
    private val l3 = buy("L3", larch, d(11, 7), 3_000, "20.000", "150.0000")
    private val s1 = buy("S1", sorrel, d(11, 20), 2_000, "10.000", "200.0000")
    private val buys = listOf(j1, j2, j3, l3, s1)
    private val current = price(juniper, "64.2500", "2026-12-09")

    private fun fund(scheme: String, prices: List<FundPrice>, buys: List<FundBuy> = this.buys, doc: StatementDoc? = null, held: List<Holding> = emptyList(), ledger: List<TxnRow> = emptyList(), paid: List<PaidFor> = emptyList()) =
        HoldingDetail.of(HoldingKey.fund(scheme), buys, prices, held, doc, ledger, today, zone = zone, paid = paid)!!
    private fun held(l: Holding, doc: StatementDoc? = statement(d(10, 31)), buys: List<FundBuy> = this.buys, entered: HeldValues.Entered? = null, names: Map<String, String> = emptyMap()) =
        HoldingDetail.of(HoldingKey.held(l.isin), buys, emptyList(), listOf(l), doc, emptyList(), today, entered?.let { mapOf(l.isin to it) } ?: emptyMap(), names, zone)!!

    @Test fun aFundValuedTodayShowsItsValueThePriceWithItsDateAndTheGain() {
        val p = fund(juniper, listOf(current))
        assertEquals("Fund", p.title); assertEquals(juniper, p.name)
        assertEquals("Value", p.valueLabel); assertEquals(1_670_500L, p.valueMinor)
        assertEquals("NAV ₹64.2500 · 9 Dec", p.priceLine); assertFalse(p.priceCaution); assertNull(p.notice)
        assertEquals("260 units", p.units)
        assertEquals(1_500_000L, p.costMinor); assertEquals("What the 3 purchases read from email paid, added up.", p.costNote)
        // ₹16,705 − ₹15,000 = ₹1,705, which is 11.3667% of what went in.
        assertEquals(170_500L, p.gain!!.minor); assertEquals(BigDecimal("11.37"), p.gain!!.pct)
        assertEquals("▲ +₹1,705 (11.37%)", p.gain!!.text); assertEquals("on what went in", p.gain!!.rest); assertEquals(true, p.gain!!.up)
        assertEquals("Gain of 1,705 rupees", p.gain!!.spoken); assertNull(p.gainNote)
        assertEquals(listOf("Units and cost" to "3 purchase emails", "Price" to "AMFI NAV of 9 Dec", "Prices last checked" to "10 Dec, 6:00 am", "Holdings statement" to "None read yet"), p.facts.map { it.label to it.value })
        assertTrue(p.facts.none { it.caution })
        assertTrue(p.notes.any { it == "The price is AMFI's daily NAV, in rupees a unit, for \"$juniper, as AMFI lists it\" (scheme code 100001)." })
    }

    @Test fun aLossIsWrittenAsALoss() {
        val p = fund(juniper, listOf(price(juniper, "55.0000", "2026-12-09")))   // 260 × 55 = ₹14,300, which is ₹700 under what went in
        assertEquals("▼ −₹700 (4.67%)", p.gain!!.text); assertEquals(false, p.gain!!.up); assertEquals("Loss of 700 rupees", p.gain!!.spoken)
    }

    @Test fun aFundAtAnOlderPriceIsStillValuedAtItAndSaysSoWithTheDate() {
        val p = fund(juniper, listOf(price(juniper, "64.2500", "2026-12-02")))   // eight days old: past the four the list allows
        assertEquals(1_670_500L, p.valueMinor)   // counted at that price, as on the list, not dropped
        assertEquals("NAV ₹64.2500 as of 2 Dec, 8 days old", p.priceLine); assertTrue(p.priceCaution)
        assertEquals("Valued at an older price.", p.notice!!.strong)
        assertEquals("The last price AMFI gave for this fund is dated 2 Dec, 8 days ago, older than 4 days. It is counted at that price all the same, here and in net worth.", p.notice!!.rest)
        assertEquals("▲ +₹1,705 (11.37%)", p.gain!!.text)
        assertEquals("AMFI NAV of 2 Dec", p.facts.single { it.label == "Price" }.value); assertTrue(p.facts.single { it.label == "Price" }.caution)
    }

    @Test fun aFundWithNoPriceIsNotValuedAndShowsNoFigureAndNoGain() {
        val p = fund(juniper, listOf(price(juniper, null, null, FundPrice.UNMATCHED)))
        assertEquals("Not valued", p.valueLabel); assertNull(p.valueMinor)
        assertEquals("No price source matched this fund name in the AMFI list", p.priceLine); assertTrue(p.priceCaution)
        assertEquals("Not valued.", p.notice!!.strong)
        assertEquals("No price source matched this fund name in the AMFI list. It is left out of the value of your funds until it has a dated price; ₹15,000 was invested here.", p.notice!!.rest)
        assertNull(p.gain); assertEquals("No gain or loss is shown until this fund can be valued.", p.gainNote)
        // What went in is still known, and still shown.
        assertEquals(1_500_000L, p.costMinor); assertEquals("260 units", p.units)
        assertEquals("None yet", p.facts.single { it.label == "Price" }.value)
    }

    @Test fun aPriceWithNoDateIsNotAValueEvenThoughUnitsTimesPriceCouldBeWorkedOut() {
        val prices = listOf(price(juniper, "64.2500", null))
        // The arithmetic exists in the valuation; the list does not draw it, and neither does the page.
        assertEquals(1_670_500L, Valuation.portfolio(buys, prices, today).holdings.single { it.scheme == juniper }.valueMinor)
        val p = fund(juniper, prices)
        assertNull(p.valueMinor); assertEquals("Not valued", p.valueLabel); assertNull(p.gain)
        assertEquals("Prices have not been checked yet", p.priceLine)
        assertEquals(emptyList<TrendPoint>(), p.pricePoints.filter { it.value == 642_500L })   // nor is it a point on the price line
    }

    @Test fun aFundWhoseUnitsCouldNotBeReadIsNotValuedEvenWithAPriceAndSaysItIsTheUnits() {
        val unread = buy("JX", juniper, d(11, 21), 1_000, "about eleven", "0")
        val p = fund(juniper, listOf(current), buys = buys + unread)
        assertNull(p.valueMinor); assertEquals("Not valued", p.valueLabel); assertNull(p.gain)
        assertEquals("Units not read", p.units); assertEquals(1_600_000L, p.costMinor)
        assertEquals("Units could not be read from a purchase email", p.priceLine)
        assertEquals("Units could not be read from a purchase email. It is left out of the value of your funds until the units of every purchase are read; ₹16,000 was invested here.", p.notice!!.rest)
        // The price is there all the same, and the page does not say there is none.
        assertEquals("AMFI NAV of 9 Dec", p.facts.single { it.label == "Price" }.value); assertFalse(p.facts.single { it.label == "Price" }.caution)
    }

    @Test fun thePageShowsTheSameValueAsEveryRowOfTheInvestmentsList() {
        // One fund at yesterday's price, one at a price eight days old, one whose price has no date.
        val prices = listOf(current, price(larch, "151.1050", "2026-12-02"), price(sorrel, "210.0000", null))
        val portfolio = Valuation.portfolio(buys, prices, today)
        val rows = PortfolioFigures.rows(portfolio)
        val pages = portfolio.holdings.map { fund(it.scheme, prices) }
        assertEquals(3, pages.size)
        portfolio.holdings.forEachIndexed { i, h ->
            assertEquals("value of ${h.scheme}", rows[i], pages[i].valueMinor)
            assertEquals("gain of ${h.scheme}", h.gainPct.takeIf { rows[i] != null }, pages[i].gain?.pct)
            assertEquals("cost of ${h.scheme}", h.investedMinor, pages[i].costMinor)
        }
        assertEquals(listOf(1_670_500L, 302_210L, null), pages.map { it.valueMinor })
        // So the pages add up to the list's headline, to the rupee.
        assertEquals(PortfolioFigures.headlineMinor(portfolio), Rounded.total(pages.mapNotNull { it.valueMinor }))
        // And the words under each figure are the row's own words after the fund's name.
        assertEquals(listOf("260 units · NAV ₹64.2500 · 9 Dec", "20 units · NAV ₹151.1050 as of 2 Dec, 8 days old", "10 units · Prices have not been checked yet"),
            portfolio.holdings.map { "${HoldingDetail.unitsLine(it)} · ${HoldingDetail.priceLine(it, today)}" })
        assertEquals(pages.map { it.units + " · " + it.priceLine }, portfolio.holdings.map { "${HoldingDetail.unitsLine(it)} · ${HoldingDetail.priceLine(it, today)}" })
    }

    @Test fun aStatementLineShowsTheValueItsRowShows() {
        val asOn = d(10, 31)
        val live = line(nav = "64.2500", navDate = "2026-12-09")
        assertEquals(HoldingValue(live, asOn, null).valueMinor, held(live).valueMinor)
        assertEquals(1_156_500L, held(live).valueMinor)   // 180 units at today's 64.25, not the statement's ₹10,980
        assertEquals("NAV ₹64.2500 · 9 Dec", held(live).priceLine); assertFalse(held(live).priceCaution); assertNull(held(live).notice)

        val typed = HeldValues.Entered(1_200_000, d(11, 20))
        assertEquals(HoldingValue(line(), asOn, typed).valueMinor, held(line(), entered = typed).valueMinor)
        assertEquals("Value you entered · 20 Nov", held(line(), entered = typed).priceLine); assertNull(held(line(), entered = typed).notice)
    }

    @Test fun aStatementLineWithNoNewerPriceStaysAtTheStatementsRateAndSaysSo() {
        val p = held(line())
        assertEquals(1_098_000L, p.valueMinor)
        assertEquals("₹61.0000 on statement", p.priceLine); assertTrue(p.priceCaution)
        assertEquals("At the statement's price.", p.notice!!.strong)
        assertEquals("No newer price has been fetched for this holding, so it stays at the statement's own rate of ₹61.0000, as on 31 Oct 2026.", p.notice!!.rest)
        assertEquals(listOf("Units from" to "Meadow statement, 31 Oct 2026", "Statement check" to "Adds up", "Value on the statement" to "₹10,980", "Valued now at" to "The statement's rate"), p.facts.map { it.label to it.value })
        assertEquals(listOf("Valued now at"), p.facts.filter { it.caution }.map { it.label })
    }

    @Test fun whatWasPaidForAStatementLineIsNotKnownSoThereIsNoCostGainOrYearlyReturn() {
        val p = held(line(nav = "64.2500", navDate = "2026-12-09"))
        assertEquals("180.000 units", p.units)
        assertNull(p.costMinor); assertEquals("The statement gives units and a value, not what was paid for them.", p.costNote)
        assertNull(p.gain); assertEquals("No gain or loss is shown, because what was paid is not known.", p.gainNote)
        assertEquals("Not shown", p.yearly)
        assertEquals("A yearly return needs every purchase and its date. The statement gives neither, and the purchases read from email may not be all of them.", p.yearlyNote)
        // Even though three purchases of this very fund were read: they need not be all of them.
        assertEquals(3, p.purchases.size)
    }

    @Test fun aStatementThatDoesNotAddUpIsSaidNotTo() {
        val p = held(line(), doc = statement(d(10, 31), balanced = false))
        assertEquals("Does not add up", p.facts.single { it.label == "Statement check" }.value); assertTrue(p.facts.single { it.label == "Statement check" }.caution)
        assertEquals("No total to check", held(line(), doc = statement(d(10, 31), balanced = null)).facts.single { it.label == "Statement check" }.value)
    }

    @Test fun aShareOnTheStatementIsAHoldingCountedInShares() {
        val p = held(line(name = "HARBOUR EXCHANGE LTD", id = "INE000H01017", quantity = "8", rate = "1750.00", valueMinor = 1_400_000))
        assertEquals("Holding", p.title); assertEquals("Harbour Exchange LTD", p.name); assertEquals("8 shares", p.units)
        assertEquals(emptyList<HoldingDetail.Purchase>(), p.purchases)
    }

    @Test fun purchasesBeforeTheStatementAreNotAddedOnTopAndLaterOnesAre() {
        val asOn = d(10, 31)
        val onTheDay = buy("J9", juniper, asOn, 1_000, "16.000", "62.5000")
        val all = buys + onTheDay
        val p = fund(juniper, listOf(current), buys = all, doc = statement(asOn), held = listOf(line()))
        assertEquals(listOf("J3", "J9", "J2", "J1"), p.purchases.map { it.orderId })
        assertEquals(listOf(HoldingDetail.Standing.OnTop, HoldingDetail.Standing.Inside, HoldingDetail.Standing.Inside, HoldingDetail.Standing.Inside), p.purchases.map { it.standing })
        assertEquals("Counted on top of the statement of 31 Oct", p.purchases[0].standingLine)
        assertEquals("On or before the statement of 31 Oct, so not added on top of it", p.purchases[1].standingLine)   // dated the statement's own day
        assertEquals("4 purchases read from email. 1 of 4 counted on top of the statement of 31 Oct: a purchase is added only when dated after the statement, and earlier ones are taken to be inside it already. " +
            "That rule is for the Holdings figure; the value on this page counts every purchase listed here.", p.purchasesNote)
        // The same purchases the Investments tab lists under "Bought since the statement".
        assertEquals(BoughtSince.of(all, asOn, listOf(current), today, listOf(line()), zone).buys.filter { it.scheme == juniper }.map { it.orderId }.toSet(),
            p.purchases.filter { it.standing == HoldingDetail.Standing.OnTop }.map { it.orderId }.toSet())
        // The fund's own figure still counts every purchase read, as its row does: 276 units at 64.25.
        assertEquals(1_773_300L, p.valueMinor)
        assertEquals("31 Oct 2026", p.facts.single { it.label == "Holdings statement" }.value)
        assertTrue(p.notes.any { it == "The Meadow holdings statement of 31 Oct 2026 lists this fund with 180.000 units; its lines add up to its printed total. " +
            "That is the broker's own count on that day; the units on this page are only those bought in the emails read." })
    }

    @Test fun onAStatementLinesPageThePurchasesSinceAreSaidNotToBeInItsValue() {
        val p = held(line(nav = "64.2500", navDate = "2026-12-09"))
        assertEquals(listOf("J3" to HoldingDetail.Standing.OnTop, "J2" to HoldingDetail.Standing.Inside, "J1" to HoldingDetail.Standing.Inside), p.purchases.map { it.orderId to it.standing })
        assertTrue(p.purchasesNote.startsWith("3 purchases read from email. 1 of 3 counted on top of the statement of 31 Oct:"))
        assertTrue(p.purchasesNote.endsWith("Those are listed under \"Bought since the statement\" and are not in the value on this page."))
    }

    @Test fun withNoStatementNoPurchaseIsSaidToBeOnTopOfOne() {
        val p = fund(juniper, listOf(current))
        assertTrue(p.purchases.all { it.standing == HoldingDetail.Standing.NoStatement && it.standingLine == null })
        assertEquals("3 purchases read from email. No holdings statement has been read, so none is counted on top of one.", p.purchasesNote)
    }

    @Test fun aStatementWhoseDateCouldNotBeConfirmedHasNothingCountedOnTopOfIt() {
        val p = fund(juniper, listOf(current), doc = statement(null), held = listOf(line()))
        assertTrue(p.purchases.all { it.standing == HoldingDetail.Standing.NoStatement })
        assertEquals("3 purchases read from email. The holdings statement's date could not be confirmed, so none is counted on top of it.", p.purchasesNote)
        assertEquals("Date not confirmed", p.facts.single { it.label == "Holdings statement" }.value)
    }

    @Test fun purchasesAreListedNewestFirstWithTheirDayAmountAndUnits() {
        val lastYear = buy("J0", juniper, d(11, 7, 2025), 2_500, "55.555", "45.0000")
        val unread = buy("JX", juniper, d(11, 21), 1_000, "0", "0")   // a reading that gave no units leaves "0"
        val p = fund(juniper, listOf(current), buys = buys + lastYear + unread)
        assertEquals(listOf("21 Nov", "7 Nov", "7 Oct", "7 Sep", "7 Nov 2025"), p.purchases.map { it.day })
        assertEquals(listOf(100_000L, 500_000L, 500_000L, 500_000L, 250_000L), p.purchases.map { it.amountMinor })
        assertEquals(listOf("Units not read", "80 units at NAV ₹62.5000", "80 units at NAV ₹62.5000", "100 units at NAV ₹50.0000", "55.555 units at NAV ₹45.0000"), p.purchases.map { it.units })
    }

    @Test fun aFundBoughtOnceListsThatOnePurchase() {
        val p = fund(larch, listOf(price(larch, "151.1050", "2026-12-09")))
        assertEquals(listOf("L3"), p.purchases.map { it.orderId })
        assertEquals("What the 1 purchase read from email paid, added up.", p.costNote)
        assertEquals("1 purchase email", p.facts.first().value)
        assertEquals("1 purchase read from email. No holdings statement has been read, so none is counted on top of one.", p.purchasesNote)
        // One purchase and today's price are two points: a straight line, which says nothing, so no price history is drawn.
        assertEquals(emptyList<TrendPoint>(), p.pricePoints); assertNull(p.priceCaption)
    }

    @Test fun aStatementLineWithNoPurchaseReadSaysSo() {
        val p = held(line(nav = "64.2500", navDate = "2026-12-09"), buys = listOf(l3, s1))
        assertEquals(emptyList<HoldingDetail.Purchase>(), p.purchases)
        assertEquals("No purchase of this fund has been read from email.", p.purchasesNote)
        assertEquals(emptyList<TrendPoint>(), p.pricePoints)
    }

    @Test fun aCrampedStatementNameMeetsItsPurchasesThroughTheProperNameKeptForItsIsin() {
        val cramped = line(name = "JUNIPER FLEXI DP GR")
        assertEquals(0, held(cramped).purchases.size)
        val named = held(cramped, names = mapOf(isin to "Juniper Flexi Cap Fund - Direct Plan - Growth"))
        assertEquals("Juniper Flexi Cap Fund - Direct Plan - Growth", named.name); assertEquals(3, named.purchases.size)
    }

    @Test fun aPurchaseOpensTheBankPaymentTheLedgerPairedItWith() {
        val ledger = listOf(
            paid(-901, d(11, 7), 8_000),                       // one payment for the Juniper and the Larch purchase made that morning
            paid(-902, d(10, 6), 5_000, category = "Rent"),    // paired by the ledger, then filed by the owner as something else
            paid(-903, d(9, 5), 5_002),                        // two days before the units were allotted, with ₹2 of stamp duty
            paid(-904, d(10, 6), 5_000, excluded = true),      // an alert the ledger does not count
        )
        val pairs = listOf(PaidFor(-901, "J3"), PaidFor(-901, "L3"), PaidFor(-902, "J2"), PaidFor(-903, "J1"))
        val p = fund(juniper, listOf(current), ledger = ledger, paid = pairs)
        assertEquals(listOf(-901L, null, -903L), p.purchases.map { it.payment?.txnId })
        assertEquals("Paid from Tamarind Bank Savings ··3021 on 7 Nov, in one payment of ₹8,000 for 2 purchases", p.purchases[0].payment!!.line)
        assertEquals("Paid from Tamarind Bank Savings ··3021 on 5 Sep", p.purchases[2].payment!!.line)
        // The other fund's page opens the same payment for its half of it.
        assertEquals(listOf(-901L), fund(larch, listOf(current), ledger = ledger, paid = pairs).purchases.map { it.payment?.txnId })
        assertEquals(mapOf("J1" to -903L, "J3" to -901L, "L3" to -901L), HoldingDetail.payments(pairs, ledger).mapValues { it.value.first.id })
    }

    /**
     * Regression: the page paired purchases with payments itself, by the ledger's rule run over the stored rows. Those came newest
     * first and dated another way, so of two purchases of one amount on one day each could open the other's payment, whose own note
     * names the other fund. The page now shows the ledger's pairing as it is, whatever order the rows arrive in.
     */
    @Test fun thePageFollowsTheLedgersPairingAndPairsNothingItself() {
        val early = paid(-911, d(11, 7), 5_000); val late = paid(-912, d(11, 7), 5_000)
        // The ledger gave the Juniper purchase the later payment and the Larch one the earlier: not what amounts and days alone would say.
        val pairs = listOf(PaidFor(-912, "J3"), PaidFor(-911, "L3"))
        for (ledger in listOf(listOf(early, late), listOf(late, early))) {
            assertEquals(-912L, fund(juniper, listOf(current), ledger = ledger, paid = pairs).purchases.first { it.orderId == "J3" }.payment!!.txnId)
            assertEquals(-911L, fund(larch, listOf(current), ledger = ledger, paid = pairs).purchases.single().payment!!.txnId)
        }
        // With no pairing kept (a ledger built before pairings were kept, until its next sync), nothing is guessed.
        assertTrue(fund(juniper, listOf(current), ledger = listOf(early, late)).purchases.all { it.payment == null })
    }

    @Test fun withNothingInTheLedgerNoPurchaseHasAPayment() {
        assertTrue(fund(juniper, listOf(current)).purchases.all { it.payment == null })
    }

    @Test fun aYearlyReturnWaitsUntilTheFirstPurchaseIsAYearOld() {
        val p = fund(juniper, listOf(current))   // first bought on 7 Sep 2026, three months before today
        assertEquals("Too early for a yearly return", p.yearly); assertFalse(p.yearlyIsRate)
        assertEquals("Shown once the first purchase is a year old, on 7 Sep 2027. Before then a yearly rate turns a few months' change into a figure that misleads.", p.yearlyNote)
    }

    @Test fun afterAYearTheYearlyReturnIsTheOneTheSharedFunctionGives() {
        val old = listOf(buy("J0", juniper, d(11, 7, 2025), 5_000, "100.000", "50.0000"), buy("J5", juniper, d(5, 7), 5_000, "80.000", "62.5000"))
        val p = fund(juniper, listOf(current), buys = old)   // 180 units at 64.25 = ₹11,565 for ₹10,000 put in
        val rate = Xirr.rate(listOf(d(11, 7, 2025) to 500_000L, d(5, 7) to 500_000L), 1_156_500L, today)
        assertNotNull(rate)
        assertEquals(BigDecimal(rate!! * 100).setScale(1, RoundingMode.HALF_UP).toPlainString() + "%", p.yearly); assertTrue(p.yearlyIsRate)
        assertEquals("The yearly rate at which your purchases of this fund, on their own dates, would have grown to today's value.", p.yearlyNote)
        // At an older price the rate is to that price's day, and says so.
        assertEquals("The yearly rate at which your purchases of this fund, on their own dates, would have grown to its value at the price of 2 Dec.",
            fund(juniper, listOf(price(juniper, "64.2500", "2026-12-02")), buys = old).yearlyNote)
        // With no price there is nothing for the purchases to have grown to.
        val unpriced = fund(juniper, emptyList(), buys = old)
        assertEquals("Not enough yet", unpriced.yearly); assertEquals("Worked out once this fund can be valued.", unpriced.yearlyNote)
    }

    @Test fun thePriceHistoryIsOnlyThePricesTheAppHasSeenOnTheirOwnDays() {
        val p = fund(juniper, listOf(current))
        assertEquals(listOf(at(d(9, 7)) to 500_000L, at(d(10, 7)) to 625_000L, at(d(11, 7)) to 625_000L, at(d(12, 9)) to 642_500L), p.pricePoints.map { it.at to it.value })
        assertEquals("From ₹50.0000 on 7 Sep to ₹64.2500 on 9 Dec: the price on each day you bought and the latest from AMFI. Nothing is filled in between.", p.priceCaption)
        assertEquals("64.2500", HoldingDetail.navText(642_500L))
        // A statement line adds the statement's own rate on the statement's day.
        val live = held(line(nav = "64.2500", navDate = "2026-12-09"))
        assertEquals(listOf(500_000L, 625_000L, 610_000L, 625_000L, 642_500L), live.pricePoints.map { it.value })
        assertEquals("From ₹50.0000 on 7 Sep to ₹64.2500 on 9 Dec: the price on each day you bought, on the statement's day and the latest from AMFI. Nothing is filled in between.", live.priceCaption)
        // With no newer price the line stops at the last one really seen, and does not claim a latest.
        assertEquals("From ₹50.0000 on 7 Sep to ₹62.5000 on 7 Nov: the price on each day you bought and on the statement's day. Nothing is filled in between.", held(line()).priceCaption)
        // A fund with no price yet has only the prices it was bought at.
        assertEquals("From ₹50.0000 on 7 Sep to ₹62.5000 on 7 Nov: the price on each day you bought. Nothing is filled in between.", fund(juniper, emptyList()).priceCaption)
    }

    @Test fun theWholePortfoliosYearlyReturnIsWorkedOutAndWordedByTheSameFunction() {
        // The Investments page hands every purchase of every fund to the function one fund's page uses; only whose purchases they are differs.
        val old = listOf(buy("J0", juniper, d(11, 7, 2025), 5_000, "100.000", "50.0000"), buy("L5", larch, d(5, 7), 5_000, "30.000", "150.0000"))
        val rate = Xirr.rate(listOf(d(11, 7, 2025) to 500_000L, d(5, 7) to 500_000L), 1_156_500L, today)!!
        val (yearly, note) = HoldingDetail.yearlyReturn(old, 1_156_500L, today, zone, wholePortfolio = true)
        assertEquals(BigDecimal(rate * 100).setScale(1, RoundingMode.HALF_UP).toPlainString() + "%", yearly)
        assertEquals("The yearly rate at which your purchases, on their own dates, would have grown to today's value.", note)
        // One fund with no price leaves the portfolio with no value to have grown to.
        assertEquals("Not enough yet" to "Worked out once every fund has a price.", HoldingDetail.yearlyReturn(old, null, today, zone, wholePortfolio = true))
        // Too early is too early for one fund or for all of them, in the same words.
        assertEquals(HoldingDetail.yearlyReturn(buys, 1_670_500L, today, zone), HoldingDetail.yearlyReturn(buys, 1_670_500L, today, zone, wholePortfolio = true))
        assertEquals("Too early for a yearly return", HoldingDetail.yearlyReturn(buys, 1_670_500L, today, zone, wholePortfolio = true).first)
    }

    @Test fun aGainIsSaidWholeWithItsPercentageInWordsAndWhatItIsMeasuredOn() {
        assertEquals("Gain of 1,705 rupees, 11.37 percent, on what went in", HoldingDetail.gainOf(170_500, BigDecimal("11.37")).sentence)
        assertEquals("Loss of 700 rupees, 4.67 percent, on what went in", HoldingDetail.gainOf(-70_000, BigDecimal("-4.67")).sentence)
        assertEquals("Gain of 1,705 rupees, on what went in", HoldingDetail.gainOf(170_500, null).sentence)
        assertEquals("No gain or loss", HoldingDetail.gainOf(0, BigDecimal.ZERO).sentence)
    }

    @Test fun aHoldingThatIsGoneIsCalledAFundOnlyWhenItsKeyNamesOne() {
        assertEquals("fund", HoldingKey.goneWord(HoldingKey.fund(juniper)))
        // A statement line may be a share. With the line gone there is no telling, so it is not called a fund.
        assertEquals("holding", HoldingKey.goneWord(HoldingKey.held(isin)))
        assertEquals("holding", HoldingKey.goneWord("something else"))
    }

    @Test fun onlyAPaymentStillCountedAsMoneyInvestedIsShown() {
        val ledger = listOf(paid(41, d(11, 7), 5_000), paid(42, d(11, 7), 3_000), paid(43, d(11, 8), 900, category = "Groceries"), paid(44, d(10, 7), 5_000, excluded = true))
        assertEquals(listOf(41L, 42L), HoldingDetail.investmentDebits(ledger).map { it.id })
        val pairs = listOf(PaidFor(41, "J3"), PaidFor(42, "L3"), PaidFor(43, "J2"), PaidFor(44, "J1"))
        assertEquals(mapOf("J3" to (41L to 1), "L3" to (42L to 1)), HoldingDetail.payments(pairs, ledger).mapValues { it.value.first.id to it.value.second })
    }

    @Test fun aKeyThatNamesNothingHeldFindsNoPage() {
        fun find(key: String, doc: StatementDoc? = statement(d(10, 31))) = HoldingDetail.of(key, buys, listOf(current), listOf(line()), doc, emptyList(), today, zone = zone)
        assertNull(find(HoldingKey.fund("Quince Liquid Fund Direct Growth")))
        assertNull(find(HoldingKey.held("INF000Q09999")))
        assertNull(find("neither kind of key"))
        assertNotNull(find(HoldingKey.fund(juniper))); assertNotNull(find(HoldingKey.held(isin)))
        // As on the list: with no statement there are no statement lines.
        assertNull(find(HoldingKey.held(isin), doc = null))
    }

    @Test fun aKeySaysWhichKindOfRowItNames() {
        assertEquals(juniper, HoldingKey.scheme(HoldingKey.fund(juniper))); assertNull(HoldingKey.isin(HoldingKey.fund(juniper)))
        assertEquals(isin, HoldingKey.isin(HoldingKey.held(isin))); assertNull(HoldingKey.scheme(HoldingKey.held(isin)))
        // A scheme name may hold a colon of its own.
        assertEquals("Quince: Liquid Fund", HoldingKey.scheme(HoldingKey.fund("Quince: Liquid Fund")))
    }
}
