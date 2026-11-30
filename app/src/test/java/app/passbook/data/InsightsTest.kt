package app.passbook.data

import app.passbook.gmail.Reconcile
import app.passbook.ui.GoalStore
import app.passbook.ui.LedgerHealth
import app.passbook.ui.TxnExtras
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class InsightsTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private var next = 0L
    private fun at(day: LocalDate, hour: Int = 12) = day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private fun row(day: LocalDate, rupees: Long, payee: String?, category: String? = null, kind: String? = "expense", inStatement: Boolean = false, hour: Int = 12) =
        TxnRow(++next, at(day, hour), rupees * 100, payee, 1, category, kind, "Kaveri Bank", "4821", inStatement, day.toString().take(7), payee, "cloud")

    @Test fun aMonthlyPaymentIsFoundWithItsYearlyCost() {
        val rows = (0..4).map { row(LocalDate.of(2026, 1, 5).plusMonths(it.toLong()), -499, "Streamly") } + row(LocalDate.of(2026, 2, 9), -230, "Cafe Aroma") + row(LocalDate.of(2026, 4, 1), -90, "Cafe Aroma")
        val s = Recurring.find(rows, outgoing = true, today = LocalDate.of(2026, 5, 20), zone = zone).single()
        assertEquals("Streamly", s.name); assertEquals(49_900L, s.typicalMinor); assertTrue(s.everyDays in 28..31)
        assertEquals("every month", Recurring.rhythm(s.everyDays)); assertTrue(s.yearlyMinor in 580_000L..660_000L); assertFalse(s.late)
    }

    @Test fun aSalaryThatHasNotArrivedIsLate() {
        val rows = (0..3).map { row(LocalDate.of(2026, 1, 1).plusMonths(it.toLong()), 80_000 + it * 500L, "Northwind Payroll", "Salary", "income") }
        val s = Recurring.find(rows, outgoing = false, today = LocalDate.of(2026, 5, 20), zone = zone, amountSlack = 0.25).single()
        assertTrue(s.late); assertEquals(4, s.count)
    }

    @Test fun unevenGapsOrAmountsAreNotRegular() {
        val gaps = listOf(1, 4, 30, 33).map { row(LocalDate.of(2026, 1, 1).plusDays(it.toLong()), -100, "Corner Depot") }
        val amounts = (0..3).map { row(LocalDate.of(2026, 1, 5).plusMonths(it.toLong()), -100L * (it + 1) * (it + 1), "Green Leaf") }
        assertTrue(Recurring.find(gaps + amounts, outgoing = true, today = LocalDate.of(2026, 6, 1), zone = zone).isEmpty())
    }

    @Test fun xirrOfMoneyThatDoubledInAYearIsAHundredPercent() {
        val r = Xirr.rate(listOf(LocalDate.of(2025, 3, 1) to 100_000L), 200_000, LocalDate.of(2026, 3, 1))!!
        assertEquals(1.0, r, 0.01)
    }

    @Test fun xirrWeighsLaterPurchasesForTheirShorterTime() {
        val r = Xirr.rate(listOf(LocalDate.of(2025, 3, 1) to 100_000L, LocalDate.of(2025, 9, 1) to 100_000L), 220_000, LocalDate.of(2026, 3, 1))!!
        assertTrue(r > 0.10 && r < 0.16)      // a 10% gain on money held nine months on average
    }

    @Test fun xirrIsNotGivenForAFirstPurchaseUnderAMonthOld() {
        assertNull(Xirr.rate(listOf(LocalDate.of(2026, 2, 20) to 100_000L), 101_000, LocalDate.of(2026, 3, 1)))
        assertNull(Xirr.rate(emptyList(), 0, LocalDate.of(2026, 3, 1)))
    }

    @Test fun fundsAreSortedByWhatTheirNamesSay() {
        assertEquals("Debt", FundKinds.of("Harbour Liquid Fund Direct Growth")); assertEquals("Gold and silver", FundKinds.of("Harbour Gold ETF FoF"))
        assertEquals("Hybrid", FundKinds.of("Harbour Balanced Advantage")); assertEquals("Equity", FundKinds.of("Harbour Flexi Cap Fund"))
        assertTrue(FundKinds.isTaxSaver("Harbour ELSS Tax Saver Fund")); assertFalse(FundKinds.isTaxSaver("Harbour Flexi Cap Fund"))
    }

    @Test fun aFundBoughtMonthlyForTheSameAmountIsAnInstalmentPlan() {
        fun buy(n: Int, scheme: String, month: Int, rupees: Long) = FundBuy("o$n", scheme, rupees * 100, "1", "1", at(LocalDate.of(2026, month, 7)), "")
        val buys = listOf(buy(1, "Harbour Flexi Cap", 1, 5000), buy(2, "Harbour Flexi Cap", 2, 5000), buy(3, "Harbour Flexi Cap", 3, 5000), buy(4, "Harbour Gold", 1, 9000), buy(5, "Harbour Gold", 3, 2000))
        assertEquals(mapOf("Harbour Flexi Cap" to 500_000L), FundKinds.sips(buys, zone))
    }

    @Test fun theFinancialYearRunsAprilToMarch() {
        assertEquals(2025, TaxYear.of(LocalDate.of(2026, 3, 31))); assertEquals(2026, TaxYear.of(LocalDate.of(2026, 4, 1)))
        val rows = listOf(row(LocalDate.of(2025, 6, 1), -12_000, "Harbour Life Insurance"), row(LocalDate.of(2026, 5, 1), -12_000, "Harbour Life Insurance"),
            row(LocalDate.of(2025, 9, 1), -18_000, "R Krishnan", "Rent"), row(LocalDate.of(2025, 12, 31), 640, "Savings interest credit", "Other income", "income"))
        val lines = TaxYear.lines(rows, emptyList(), 2025, zone).associateBy { it.title }
        assertEquals(1_200_000L, lines.getValue("Insurance premiums").totalMinor); assertEquals(1, lines.getValue("Insurance premiums").count)
        assertEquals(1_800_000L, lines.getValue("Rent paid").totalMinor); assertEquals(64_000L, lines.getValue("Interest received").totalMinor)
        assertEquals(0, lines.getValue("Tax-saving funds (ELSS)").count)
    }

    @Test fun balancesThatDoNotAddUpAreReportedWithTheGap() {
        val stated = listOf(Reconcile.Stated(1_000, 500_000), Reconcile.Stated(5_000, 420_000), Reconcile.Stated(9_000, 400_000))
        val moved = listOf(Reconcile.Moved(2_000, -50_000), Reconcile.Moved(7_000, -20_000))
        val d = Reconcile.drift(stated, moved).single()        // the first stretch fell by 80,000 with only 50,000 seen; the second agrees
        assertEquals(1_000L, d.fromAt); assertEquals(-30_000L, d.gapMinor)
        assertTrue(Reconcile.drift(listOf(stated[1], stated[2]), moved).isEmpty())
    }

    @Test fun samePaymentTwiceWithNoStatementIsAPossibleDuplicate() {
        val day = LocalDate.of(2026, 3, 9)
        val rows = listOf(row(day, -250, "Cafe Aroma", hour = 9), row(day, -250, "Cafe Aroma", hour = 18), row(day, -99, "Corner Depot"), row(day, -99, "Corner Depot", inStatement = true))
        assertEquals(listOf(2), LedgerHealth.possibleDuplicates(rows, zone).map { it.size })
    }

    @Test fun aGoalSpreadsWhatIsLeftOverTheMonthsLeft() {
        val g = GoalStore.Goal(1, "Trip", 1_200_000, LocalDate.of(2026, 9, 15), 0)
        val p = GoalStore.progress(g, 300_000, LocalDate.of(2026, 4, 20))
        assertEquals(900_000L, p.leftMinor); assertEquals(6, p.monthsLeft); assertEquals(150_000L, p.perMonthMinor); assertEquals(0.25f, p.share, 0.001f)
        assertTrue(GoalStore.progress(g, 1_300_000, LocalDate.of(2026, 4, 20)).reached)
    }

    @Test fun notesTagsAndSharesSurviveBeingStored() {
        val x = TxnExtras.Extra("Team lunch, split", listOf("work", "claim"), "Asha", 40_000, false)
        assertEquals(x, TxnExtras.decode(TxnExtras.encode(x)))
        assertEquals(listOf("Work", "Goa trip"), TxnExtras.tags("#Work,  Goa   trip , work"))
        assertTrue(x.owing); assertFalse(x.copy(settled = true).owing); assertTrue(TxnExtras.Extra().empty)
    }

    @Test fun anAutopayIsRegularOnTheBanksWordEvenWithTwoPaymentsOfDifferentAmounts() {
        val rows = listOf(row(LocalDate.of(2026, 2, 16), -119, "Stream Co").copy(mode = "MANDATE"), row(LocalDate.of(2026, 3, 16), -89, "Stream Co").copy(mode = "MANDATE"), row(LocalDate.of(2026, 3, 2), -60, "Cafe Aroma"), row(LocalDate.of(2026, 3, 9), -61, "Cafe Aroma"))
        val s = Recurring.find(rows, outgoing = true, today = LocalDate.of(2026, 3, 20), zone = zone).single()
        assertEquals("Stream Co", s.name); assertTrue(s.autopay); assertEquals(8_900L, s.typicalMinor); assertFalse(s.rhythmKnown); assertFalse(s.late)
    }

    @Test fun anAutopayIsFoundEvenWhenTheBankCutItsNameShortOnce() {
        val a = row(LocalDate.of(2026, 2, 16), -119, "Stream Play").copy(mode = "MANDATE")
        val b = row(LocalDate.of(2026, 3, 16), -89, "Stream Play").copy(payeeRaw = "Stream Pl", mode = "MANDATE")
        assertEquals(2, Recurring.find(listOf(a, b), outgoing = true, today = LocalDate.of(2026, 3, 20), zone = zone).single().count)
    }

    private fun goal(id: Long, rupees: Long, month: Int, account: Long = 0, saved: Long? = null) = GoalStore.Goal(id, "g$id", rupees * 100, LocalDate.of(2027, month, 28), account, saved?.times(100))

    @Test fun theBalanceIsSharedAcrossGoalsEarliestFirstAndNeverCountedTwice() {
        val goals = listOf(goal(1, 300_000, 11), goal(2, 85_000, 2), goal(3, 270_000, 3), goal(4, 275_000, 8))
        val shares = GoalStore.allocate(goals) { 345_000_00 }
        assertEquals(85_000_00L, shares[2]); assertEquals(260_000_00L, shares[3]); assertEquals(0L, shares[4]); assertEquals(0L, shares[1])
        assertEquals(345_000_00L, shares.values.sum())
    }

    @Test fun anAmountTheOwnerTypedIsUsedAndComesOutOfWhatIsLeftForTheRest() {
        val goals = listOf(goal(1, 100_000, 2), goal(2, 200_000, 3, saved = 150_000), goal(3, 500_000, 9))
        val shares = GoalStore.allocate(goals) { 300_000_00 }
        assertEquals(100_000_00L, shares[1]); assertEquals(150_000_00L, shares[2]); assertEquals(50_000_00L, shares[3])
    }

    @Test fun aGoalTiedToOneAccountDrawsOnlyOnThatAccount() {
        val goals = listOf(goal(1, 100_000, 2, account = 7), goal(2, 400_000, 3))
        val shares = GoalStore.allocate(goals) { id -> if (id == 7L) 30_000_00 else 300_000_00 }
        assertEquals(30_000_00L, shares[1]); assertEquals(270_000_00L, shares[2])
    }
}
