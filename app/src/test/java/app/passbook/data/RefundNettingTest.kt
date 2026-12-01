package app.passbook.data

import app.passbook.ai.BriefFacts
import app.passbook.ai.Spend
import app.passbook.ui.Budgets
import app.passbook.ui.Tags
import app.passbook.ui.TxnExtras
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Every place that sums spending in memory nets a matched refund the same way the Home queries do. Invented names and amounts. */
class RefundNettingTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(day: String, hour: Int = 12) = LocalDate.parse(day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private fun pay(day: String, rupees: Long, category: String? = "Shopping", payee: String? = "Corner Depot") = Spend(at(day), rupees * 100, payee, category, day.take(7))
    /** A matched refund as spendRows gives it: negative, in the month of the payment it returns. */
    private fun back(day: String, rupees: Long, month: String, category: String? = "Shopping") = Spend(at(day), -rupees * 100, "Corner Depot", category, month)

    private var next = 0L
    private fun row(day: String, rupees: Long, category: String?, source: String? = "cloud", month: String = day.take(7), payee: String = "Corner Depot", kind: String? = "expense") =
        TxnRow(++next, at(day), rupees * 100, payee, 5, category, kind, "Kaveri Bank", "4821", false, month, payee, source)

    @Test fun spendingIsNettedPerCategoryAndMonthAndNeverBelowNothing() {
        val rows = listOf(pay("2026-03-03", 1000), pay("2026-03-04", 600), back("2026-03-09", 600, "2026-03"),
            pay("2026-03-05", 200, "Eating out"), back("2026-03-06", 900, "2026-03", "Eating out"))   // more back than paid: shown as nothing
        assertEquals(mapOf<String?, Long>("Shopping" to 1000_00L, "Eating out" to 0L), Spending.byCategory(rows))
        assertEquals(1000_00L, Spending.total(rows))
    }

    @Test fun theBudgetNetsRefundsAndLastMonthsLateRefundIsNotInItsByThisDayFigure() {
        val now = listOf(pay("2026-04-03", 400), back("2026-04-05", 400, "2026-04"), pay("2026-04-06", 300))
        val last = listOf(pay("2026-03-02", 900), back("2026-04-02", 900, "2026-03"), pay("2026-03-04", 100))
        val line = Budgets.lines(now, last, LocalDate.of(2026, 4, 10), emptyMap(), zone).single()
        assertEquals(300_00L, line.now)
        assertEquals(100_00L, line.lastWhole)
        assertEquals(1000_00L, line.byThisDayLast)   // by 10 March the refund of 2 April had not happened
        assertEquals(300_00L, Budgets.spent(now))
    }

    @Test fun theHomeSummaryNetsRefundsInTheMonthOfThePayment() {
        val rows = listOf(pay("2026-10-03", 2000), back("2026-11-02", 2000, "2026-10"), pay("2026-10-05", 500),
            pay("2026-11-04", 800), pay("2026-11-05", 300, "Eating out"), back("2026-11-06", 300, "2026-11", "Eating out"))
        val f = BriefFacts.of(rows, LocalDate.parse("2026-11-14"), zone, LocalDate.parse("2026-07-01"))
        assertEquals(800_00L, f.spentMinor)              // October's refund, received in November, is not November's
        assertEquals(2, f.count)                          // payments, not refunds
        assertEquals(2500_00L, f.beforeMinor)            // by 14 October the refund had not come
        assertEquals("Shopping", f.topCategory); assertEquals(800_00L, f.topCategoryMinor)
        assertEquals(800_00L, f.biggestMinor)
    }

    @Test fun aRefundIsNotMoneyInForCashFlow() {
        val f = CashFlow.of(listOf(FlowRow(at("2026-03-02"), -1500_00), FlowRow(at("2026-03-05"), 9000_00), FlowRow(at("2026-03-09"), 500_00, refund = true, month = "2026-03")), zone)
        assertEquals(9000_00L, f.inMinor); assertEquals(1, f.inCount)
        assertEquals(1000_00L, f.outMinor); assertEquals(1, f.outCount)
        assertEquals(8000_00L, f.netMinor); assertEquals(f.netMinor, f.days.last().runningMinor)
    }

    @Test fun aLateRefundIsDrawnInsideTheMonthItBelongsTo() {
        val f = CashFlow.of(listOf(FlowRow(at("2026-02-25"), -2000_00), FlowRow(at("2026-03-05"), 2000_00, refund = true, month = "2026-02")), zone)
        assertEquals(listOf(LocalDate.of(2026, 2, 25), LocalDate.of(2026, 2, 28)), f.days.map { it.day })
        assertEquals(0L, f.outMinor); assertEquals(0L, f.inMinor)
    }

    @Test fun aTagNetsARefundAgainstItsCategoryAndDoesNotCallItReceived() {
        val rows = listOf(row("2026-03-02", -1200, "Shopping"), row("2026-03-03", -500, "Travel"), row("2026-03-08", 1200, "Shopping", source = "refund"), row("2026-03-09", 300, null, source = "cloud", kind = null))
        val extras = rows.associate { it.id to TxnExtras.Extra(tags = listOf("Trip")) }
        val g = Tags.group("Trip", rows, extras)
        assertEquals(500_00L, g.spentMinor); assertEquals(300_00L, g.receivedMinor)
        assertEquals(listOf("Travel" to 500_00L, "Shopping" to 0L), g.byCategory)
    }

    @Test fun theTaxYearNetsARefundInTheYearOfThePaymentAndNeverCallsItIncome() {
        val rows = listOf(row("2026-03-20", -3000, "Health", payee = "City Clinic"), row("2026-04-02", 1000, "Health", source = "refund", month = "2026-03", payee = "City Clinic interest"),
            row("2026-04-05", -800, "Health", payee = "City Clinic"))
        val y25 = TaxYear.lines(rows, emptyList(), 2025, zone).associateBy { it.title }
        assertEquals(2000_00L, y25.getValue("Health costs").totalMinor); assertEquals(1, y25.getValue("Health costs").count)
        assertEquals(0L, y25.getValue("Interest received").totalMinor)
        assertEquals(800_00L, TaxYear.lines(rows, emptyList(), 2026, zone).associateBy { it.title }.getValue("Health costs").totalMinor)
    }

    @Test fun refundsAreNotARegularIncome() {
        val rows = (1..4).map { row("2026-0$it-10", 499, "Subscriptions", source = "refund", payee = "Stream Box") }
        assertEquals(emptyList<Recurring.Series>(), Recurring.find(rows, outgoing = false, today = LocalDate.of(2026, 5, 1), zone = zone))
    }

    /** A credit filed under Refund (an income category) with no payment matched to it. */
    private fun unmatched(day: String, rupees: Long, payee: String, source: String? = "cloud") =
        TxnRow(++next, at(day), rupees * 100, payee, Seed.REFUND, "Refund", "income", "Kaveri Bank", "4821", false, day.take(7), payee, source)

    @Test fun anUnmatchedRefundIsNotMoneyInForCashFlowButItsOwnLine() {
        val f = CashFlow.of(listOf(FlowRow(at("2026-03-02"), -1500_00), FlowRow(at("2026-03-05"), 9000_00), FlowRow(at("2026-03-09"), 300_00, unmatchedRefund = true)), zone)
        assertEquals(9000_00L, f.inMinor); assertEquals(1, f.inCount)
        assertEquals(300_00L, f.refundsMinor); assertEquals(1, f.refundCount)
        assertEquals(1500_00L, f.outMinor)
        assertEquals(7800_00L, f.netMinor); assertEquals(f.netMinor, f.days.last().runningMinor)
    }

    @Test fun unmatchedRefundsAreNotARegularIncome() {
        val rows = (1..4).map { unmatched("2026-0$it-10", 499, "Stream Box") }
        assertEquals(emptyList<Recurring.Series>(), Recurring.find(rows, outgoing = false, today = LocalDate.of(2026, 5, 1), zone = zone))
    }

    @Test fun anUnmatchedRefundIsNotIncomeInTheTaxYear() {
        val rows = listOf(unmatched("2026-05-02", 1000, "Kaveri Bank interest reversal"), unmatched("2026-05-03", 200, "Fund dividend reversal"),
            row("2026-05-04", 50, "Other income", payee = "Savings interest", kind = "income"))
        val y = TaxYear.lines(rows, emptyList(), 2026, zone).associateBy { it.title }
        assertEquals(50_00L, y.getValue("Interest received").totalMinor); assertEquals(1, y.getValue("Interest received").count)
        assertEquals(0L, y.getValue("Dividends received").totalMinor)
    }

    @Test fun anUnmatchedRefundLowersNoCategorysSpending() {
        val rows = listOf(row("2026-03-02", -1200, "Shopping"), unmatched("2026-03-08", 1200, "Corner Depot"), unmatched("2026-03-09", 400, "Corner Depot", source = "refund"))
        assertEquals(1200_00L, Spending.ofRows(rows))
    }

    @Test fun theMonthsSpendingFromLedgerRowsNetsRefunds() {
        val rows = listOf(row("2026-03-02", -1200, "Shopping"), row("2026-03-08", 1200, "Shopping", source = "refund"), row("2026-03-03", -500, "Travel"),
            row("2026-03-04", -9000, "Own transfer", source = "transfer", kind = "transfer"), row("2026-03-05", 400, "Refund", source = "cloud", kind = "income"))
        assertEquals(500_00L, Spending.ofRows(rows))
    }
}
