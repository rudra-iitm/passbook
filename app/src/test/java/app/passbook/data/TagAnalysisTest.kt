package app.passbook.data

import app.passbook.data.TagAnalysis.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

/** A tag's page, figure by figure. Invented payees and amounts; today is Wednesday 2 December 2026 in India. */
class TagAnalysisTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 2)
    private var next = 0L
    private fun at(day: String, time: String) = LocalDateTime.parse("${day}T$time").atZone(zone).toInstant().toEpochMilli()

    private fun row(day: String, time: String, rupees: Long, payee: String = "R. Venkat", cat: String = "People", kind: String = "expense", source: String? = "cloud",
        month: String = day.take(7), mode: String = "UPI", account: String = "Teal Bank", masked: String = "3141", excluded: Boolean = false) =
        TxnRow(++next, at(day, time), rupees * 100, payee, 1, cat, kind, account, masked, true, month, payee, source, mode, excluded)

    private fun ride(day: String, time: String, rupees: Long = 120, payee: String = "R. Venkat") = row(day, time, -rupees, payee)

    @Test fun onlyCountedRowsOnCountedAccountsCarryingTheTagInAnyCaseAreTaken() {
        val a = ride("2026-11-02", "09:10"); val b = ride("2026-11-02", "19:00"); val c = row("2026-11-03", "09:00", -100, excluded = true)
        val d = row("2026-11-04", "09:00", -100, account = "Side Wallet", masked = "9999"); val e = ride("2026-11-05", "09:00")
        val tags = mapOf(a.id to listOf("Office travel"), b.id to listOf("office TRAVEL", "Work"), c.id to listOf("Office travel"), d.id to listOf("Office travel"), e.id to listOf("Goa"))
        val i = TagAnalysis.input(listOf(a, b, c, d, e), tags, "Office Travel", outOfSpend = setOf("Side Wallet" to "9999"))
        assertEquals(listOf(b.id, a.id), i.rows.map { it.id })
        assertEquals(2, i.leftOut)
    }

    @Test fun monthsAreTheLedgersIndianMonthsAndTheTimeOfDayIsIndian() {
        // 00:15 on Tuesday 1 December in India is 18:45 on 30 November in UTC; the ledger files it in December.
        val late = row("2026-12-01", "00:15", -150, month = "2026-12")
        val nov = ride("2026-11-30", "23:50")
        val rows = listOf(late, nov)
        assertEquals(15_000L, TagAnalysis.figures(rows, TagAnalysis.range(Period.ThisMonth, today)).spentMinor)
        assertEquals(12_000L, TagAnalysis.figures(rows, TagAnalysis.range(Period.LastMonth, today)).spentMinor)
        assertEquals(TagAnalysis.DayPart.Night, TagAnalysis.partOf(15))
        val many = (1..10).map { row("2026-12-01", "00:15", -10, month = "2026-12") }
        val p = TagAnalysis.pattern(many, TagAnalysis.range(Period.All, today), zone)!!
        assertEquals(10, p.cell(DayOfWeek.TUESDAY, TagAnalysis.DayPart.Night).count)
    }

    @Test fun aMatchedRefundIsTakenOffItsPaymentsMonthNeverBelowNothingAndIsNotReceived() {
        val pay = row("2026-10-10", "09:00", -500, cat = "Transport")
        val back = row("2026-11-03", "10:00", 200, cat = "Transport", source = "refund", month = "2026-10")
        val f = TagAnalysis.figures(listOf(pay, back), TagAnalysis.range(Period.All, today))
        assertEquals(30_000L, f.spentMinor); assertEquals(0L, f.receivedMinor); assertEquals(1, f.payments); assertEquals(20_000L, f.refundsMinor)
        // November has the refund's posting but not its month: nothing spent there.
        assertEquals(0L, TagAnalysis.figures(listOf(pay, back), TagAnalysis.range(Period.LastMonth, today)).spentMinor)
        val big = row("2026-10-20", "10:00", 900, cat = "Transport", source = "refund", month = "2026-10")
        assertEquals(0L, TagAnalysis.figures(listOf(pay, big), TagAnalysis.range(Period.All, today)).spentMinor)
    }

    @Test fun receivedIsShownApartFromSpentWithANetAndOwnTransfersAreNeither() {
        val rows = listOf(ride("2026-11-02", "09:00", 100), ride("2026-11-02", "19:00", 140),
            row("2026-11-28", "11:00", 1_500, payee = "Northwind Labs", cat = "Other income", kind = "income"),
            row("2026-11-29", "11:00", 5_000, payee = "Me", cat = "Own transfer", kind = "transfer", source = "transfer"))
        val f = TagAnalysis.figures(rows, TagAnalysis.range(Period.LastMonth, today))
        assertEquals(24_000L, f.spentMinor); assertEquals(150_000L, f.receivedMinor); assertEquals(-126_000L, f.netMinor); assertEquals(2, f.payments)
    }

    @Test fun moneyBackWithNoPaymentMatchedIsNotReceivedAsCashFlowHasIt() {
        // ₹2,000 spent, ₹5,000 of it paid back by a friend, and ₹350 back from a shop that no payment was matched to (filed under Refund).
        val spent = row("2026-11-10", "09:00", -2_000, payee = "Lantern Cabs", cat = "Transport")
        val share = row("2026-11-20", "10:00", 5_000, payee = "Kabir N", cat = "Other income", kind = "income")
        val back = row("2026-11-22", "10:00", 350, payee = "Greenleaf Mart", cat = "Refund", kind = "income").copy(categoryId = Seed.REFUND)
        val rows = listOf(spent, share, back)
        val f = TagAnalysis.figures(rows, TagAnalysis.range(Period.LastMonth, today))
        // The cash-flow page's own sums of the same rows: money in leaves the refund out and counts it on a line of its own.
        val flow = CashFlow.of(rows.map { FlowRow(it.postedAt, it.amountMinor, Spending.nets(it), it.cashflowMonth, Spending.isUnmatchedRefund(it)) }, zone)
        assertEquals(500_000L, flow.inMinor); assertEquals(35_000L, flow.refundsMinor)
        assertEquals("received is cash flow's money in", flow.inMinor, f.receivedMinor)
        assertEquals("money back is its own figure", flow.refundsMinor, f.backMinor)
        assertEquals(200_000L, f.spentMinor)
        // It did arrive, so it is in the net: 2,000 spent, less 5,000 received and 350 back. The same sum as cash flow's net, the other way up.
        assertEquals(-335_000L, f.netMinor)
        assertEquals(-flow.netMinor, f.netMinor)
        // Month by month and in the list's month groups, received is the same figure.
        assertEquals(500_000L, TagAnalysis.months(rows, today).single { it.month == YearMonth.of(2026, 11) }.receivedMinor)
        assertEquals(500_000L, TagAnalysis.groups(rows, TagAnalysis.range(Period.LastMonth, today)).single().receivedMinor)
        assertFalse(TagAnalysis.isReceived(back)); assertTrue(TagAnalysis.isReceived(share))
    }

    @Test fun thisMonthIsComparedWithLastMonthByTheSameDay() {
        val rows = listOf(ride("2026-12-01", "09:00", 100), ride("2026-11-01", "09:00", 80), ride("2026-11-02", "19:00", 90), ride("2026-11-03", "09:00", 500))
        val c = TagAnalysis.comparison(rows, Period.ThisMonth, today, zone = zone)!!
        assertEquals(17_000L, c.beforeMinor); assertEquals("by this day last month", c.words)
        assertEquals("₹70 less than by this day last month", TagAnalysis.against(10_000, c))
        // On the last day of a month the whole of the month before is the comparison, 31 days or not.
        val end = LocalDate.of(2026, 11, 30)
        val oct = listOf(ride("2026-10-31", "09:00", 60))
        assertEquals(6_000L, TagAnalysis.comparison(oct, Period.ThisMonth, end, zone = zone)!!.beforeMinor)
        assertNull(TagAnalysis.comparison(rows, Period.All, today))
        assertEquals("in October", TagAnalysis.comparison(rows, Period.LastMonth, today)!!.words)
        assertEquals("in October", TagAnalysis.comparison(rows, Period.ThisMonth, today, YearMonth.of(2026, 11))!!.words)
        assertEquals("Nothing by this day last month", TagAnalysis.against(5, TagAnalysis.Comparison(0, "by this day last month")))
        assertEquals("₹5 more than in October", TagAnalysis.against(1_500, TagAnalysis.Comparison(1_000, "in October")))
    }

    @Test fun twelveMonthsWithEmptyOnesAndTheCurrentOneMarkedPartial() {
        val rows = listOf(ride("2026-08-04", "09:00", 100), ride("2026-10-06", "09:00", 200), ride("2026-10-06", "19:00", 100), ride("2026-12-01", "09:00", 50))
        val m = TagAnalysis.months(rows, today)
        assertEquals(12, m.size); assertEquals(YearMonth.of(2026, 1), m.first().month); assertEquals(YearMonth.of(2026, 12), m.last().month)
        assertTrue(m.last().partial); assertFalse(m[10].partial)
        assertEquals(0L, m[8].spentMinor); assertEquals(0, m[8].payments)              // September: nothing, still a month
        assertEquals(30_000L, m[9].spentMinor); assertEquals(2, m[9].payments); assertEquals(15_000L, m[9].perPaymentMinor)
        assertNull(m[8].perPaymentMinor)
        val table = TagAnalysis.table(m, rows)
        assertEquals(listOf(12, 11, 10, 9, 8), table.map { it.month.monthValue })     // from the first tagged month, newest first
    }

    @Test fun averagesCountWholeMonthsSinceTheFirstPaymentWithEmptyOnesAsNothing() {
        val rows = listOf(ride("2026-08-04", "09:00", 100), ride("2026-10-06", "09:00", 300), ride("2026-11-06", "09:00", 600), ride("2026-12-01", "09:00", 999))
        val a = TagAnalysis.averages(rows, today)
        assertEquals(YearMonth.of(2026, 8), a.since); assertEquals(4, a.months); assertEquals(25_000L, a.perMonth)   // (100 + 0 + 300 + 600) / 4
        assertEquals(3, a.activeMonths); assertEquals(33_333L, a.perActiveMonth)                                     // 1,000 / 3, half up
        val fresh = TagAnalysis.averages(listOf(ride("2026-12-01", "09:00")), today)
        assertNull(fresh.perMonth); assertNull(fresh.perActiveMonth); assertEquals(0, fresh.months)
    }

    @Test fun workingDaysAreMondayToFridayFromTheFirstPaymentToToday() {
        // November 2026: 30 days, 21 of them Monday to Friday. Two rides a weekday for a week, and one on Saturday 7 November.
        val week = listOf("02", "03", "04", "05", "06").flatMap { listOf(ride("2026-11-$it", "09:00"), ride("2026-11-$it", "19:00")) }
        val rows = week + ride("2026-11-07", "10:00", 200)
        val s = TagAnalysis.stats(rows, TagAnalysis.range(Period.LastMonth, today), today, zone)
        // The first tagged payment was on 2 November, so the days run 2–30 November: 29 days, 21 working days.
        assertEquals(29, s.days); assertEquals(21, s.workingDays); assertEquals(10, s.weekdayPayments); assertEquals(11, s.payments)
        assertEquals("0.5", TagAnalysis.oneDecimal(s.perWorkingDay!!)); assertEquals("2.7", TagAnalysis.oneDecimal(s.perWeek!!))
        assertTrue(s.mostlyWorkingDays)
        assertEquals(12_727L, s.perPaymentMinor)       // 1,400 / 11, half up
        assertEquals(-20_000L, s.largest!!.amountMinor)
        // This month so far: Tuesday 1 and Wednesday 2 December.
        val now = TagAnalysis.stats(rows + ride("2026-12-01", "09:00"), TagAnalysis.range(Period.ThisMonth, today), today, zone)
        assertEquals(2, now.days); assertEquals(2, now.workingDays); assertEquals("0.5", TagAnalysis.oneDecimal(now.perWorkingDay!!))
        val weekend = TagAnalysis.stats(listOf(ride("2026-11-07", "10:00"), ride("2026-11-08", "10:00")), TagAnalysis.range(Period.LastMonth, today), today, zone)
        assertFalse(weekend.mostlyWorkingDays)
    }

    @Test fun thePatternNeedsTenPaymentsAndLeavesOutTimesNobodyKnows() {
        val nine = (1..9).map { ride("2026-11-02", "09:00") }
        assertNull(TagAnalysis.pattern(nine, TagAnalysis.range(Period.All, today), zone))
        val rows = nine + ride("2026-11-03", "19:30", 150) + ride("2026-11-04", "12:00")     // noon exactly: the placeholder for an unknown time
        val p = TagAnalysis.pattern(rows, TagAnalysis.range(Period.All, today), zone)!!
        assertEquals(9, p.cell(DayOfWeek.MONDAY, TagAnalysis.DayPart.Morning).count)
        assertEquals(108_000L, p.cell(DayOfWeek.MONDAY, TagAnalysis.DayPart.Morning).minor)
        assertEquals(1, p.cell(DayOfWeek.TUESDAY, TagAnalysis.DayPart.Evening).count)
        assertEquals(1, p.unknownTime); assertEquals(28, p.cells.size); assertEquals(108_000L, p.peakMinor)
        assertTrue(p.words().startsWith("By part of day: morning 9, evening 1. 10 of 10 on Monday to Friday. Busiest: Monday morning, 9 payments, ₹1,080"))
        assertTrue(p.words().endsWith("1 left out, time not known."))
    }

    @Test fun breakdownsNetRefundsRankByTotalThenCountThenNameAndFoldTheRest() {
        val rows = listOf(ride("2026-11-02", "09:00", 100, "Asha"), ride("2026-11-02", "19:00", 100, "Bala"), ride("2026-11-03", "09:00", 50, "Bala"),
            ride("2026-11-03", "19:00", 50, "Chitra"), ride("2026-11-04", "19:00", 200, "Dev"),
            row("2026-11-05", "10:00", 60, payee = "Dev", source = "refund"))
        val list = TagAnalysis.breakdown(rows, TagAnalysis.range(Period.All, today), TagAnalysis::payeeOf)
        assertEquals(listOf("Bala" to 15_000L, "Dev" to 14_000L, "Asha" to 10_000L, "Chitra" to 5_000L), list.map { it.name to it.minor })
        val tie = TagAnalysis.breakdown(listOf(ride("2026-11-02", "09:00", 100, "Zed"), ride("2026-11-02", "10:00", 100, "Amar")), TagAnalysis.range(Period.All, today), TagAnalysis::payeeOf)
        assertEquals(listOf("Amar", "Zed"), tie.map { it.name })
        val (top, rest) = TagAnalysis.top(list, 2)
        assertEquals(2, top.size); assertEquals(TagAnalysis.Share("2 others", 15_000, 2), rest)
        assertNull(TagAnalysis.top(list, 8).second)
        assertEquals("Teal Bank ··3141", TagAnalysis.accountOf(rows[0])); assertEquals("UPI", TagAnalysis.modeOf(rows[0]))
    }

    @Test fun theListIsByMonthNewestFirstWithSubtotals() {
        val rows = listOf(ride("2026-10-06", "09:00", 200), ride("2026-11-06", "09:00", 100), ride("2026-11-07", "09:00", 50),
            row("2026-11-20", "11:00", 300, cat = "Other income", kind = "income"))
        val g = TagAnalysis.groups(rows, TagAnalysis.range(Period.All, today))
        assertEquals(listOf(YearMonth.of(2026, 11), YearMonth.of(2026, 10)), g.map { it.month })
        assertEquals(15_000L, g[0].spentMinor); assertEquals(30_000L, g[0].receivedMinor); assertEquals(3, g[0].rows.size)
        assertTrue(g[0].rows.zipWithNext().all { (a, b) -> a.postedAt >= b.postedAt })
    }

    @Test fun theSpreadsheetHasOneLinePerRowAndNoInventedTime() {
        val rows = listOf(ride("2026-11-02", "09:05", 120, "R. Venkat, driver"), ride("2026-11-03", "12:00", 90))
        val lines = TagAnalysis.csv(rows, zone).trim().split("\r\n")
        assertEquals("date,time,payee,amount_rupees,category,account,mode,month", lines[0])
        assertEquals("2026-11-03,,R. Venkat,-90.00,People,Teal Bank ··3141,UPI,2026-11", lines[1])
        assertEquals("2026-11-02,09:05,\"R. Venkat, driver\",-120.00,People,Teal Bank ··3141,UPI,2026-11", lines[2])
    }

    @Test fun theListOfTagsSortsByThisMonthByNameOrByUse() {
        val a = ride("2026-12-01", "09:00", 300); val b = ride("2026-11-10", "09:00", 900); val c = ride("2026-11-11", "09:00", 50); val d = ride("2026-12-01", "10:00", 20)
        val tags = mapOf(a.id to listOf("Office travel"), b.id to listOf("Goa trip"), c.id to listOf("goa trip"), d.id to listOf("Chai"), 999L to listOf("Old"))
        val s = TagAnalysis.summaries(listOf(a, b, c, d), tags, today)
        val goa = s.first { it.name == "Goa trip" }
        assertEquals(0L, goa.thisMonth); assertEquals(95_000L, goa.lastMonth); assertEquals(2, goa.count); assertEquals(6, goa.spark.size); assertEquals(95_000L, goa.spark[4])
        assertEquals(listOf("Office travel", "Chai", "Goa trip", "Old"), TagAnalysis.sort(s, TagAnalysis.Order.ThisMonth).map { it.name })
        assertEquals(listOf("Chai", "Goa trip", "Office travel", "Old"), TagAnalysis.sort(s, TagAnalysis.Order.Name).map { it.name })
        assertEquals("Goa trip", TagAnalysis.sort(s, TagAnalysis.Order.MostUsed).first().name)
    }

    @Test fun aTagsLimitIsSetAgainstEachOfTheLastSixMonthsFromItsFirst() {
        val rows = listOf(ride("2026-09-04", "09:00", 6_000), ride("2026-11-06", "09:00", 4_000), ride("2026-12-01", "09:00", 500))
        val h = TagAnalysis.limitHistory(rows, 5_500_00, today)
        assertEquals(listOf(12, 11, 10, 9), h.map { it.month.monthValue })
        assertTrue(h[0].partial); assertEquals(-5_000_00L, h[0].overMinor)
        assertEquals(-1_500_00L, h[1].overMinor); assertEquals(-5_500_00L, h[2].overMinor); assertEquals(50_000L, h[3].overMinor)
    }

    @Test fun periodsCoverTheRightMonths() {
        assertEquals(listOf("2026-10", "2026-11", "2026-12"), TagAnalysis.range(Period.ThreeMonths, today).months!!.map { it.toString() })
        assertEquals(12, TagAnalysis.range(Period.ThisYear, today).months!!.size)
        assertNull(TagAnalysis.range(Period.All, today).months)
        assertEquals("October 2026", TagAnalysis.range(Period.All, today, YearMonth.of(2026, 10)).words)
        assertEquals(Period.ThisMonth, Period.of("nonsense"))
    }
}

class TagSuggestTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private var next = 0L
    private fun at(day: String, time: String) = LocalDateTime.parse("${day}T$time").atZone(zone).toInstant().toEpochMilli()
    private fun f(day: String, time: String, rupees: Long, mode: String = "UPI", shop: Boolean = false, known: Boolean = true, source: String? = "cloud",
        kind: String? = "expense", category: Long? = Seed.PEOPLE, excluded: Boolean = false) =
        Routines.Facts(++next, -rupees * 100, at(day, time), known, mode, "Teal Bank|3141", "Driver $next", shop, false, category, source, kind, excluded)

    // Six rides tagged by hand: mornings 9:10–10:05, evenings 6:30–7:20, ₹80 to ₹150, on weekdays, by UPI to people.
    private val tagged = listOf(f("2026-11-02", "09:10", 80), f("2026-11-02", "18:30", 150), f("2026-11-03", "09:40", 120),
        f("2026-11-03", "19:05", 100), f("2026-11-04", "10:05", 110), f("2026-11-04", "19:20", 130))

    @Test fun thePatternIsDerivedFromTheTaggedPayments() {
        val d = TagSuggest.derive(tagged, zone)!!
        assertEquals(6_000L, d.routine.minMinor)      // ₹80 less 15% is ₹68, down to ₹60
        assertEquals(18_000L, d.routine.maxMinor)     // ₹150 and 15% is ₹172.50, up to ₹180
        assertEquals(listOf(Routines.Window(520, 635), Routines.Window(1080, 1190)), d.routine.windows)
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY), d.routine.days)
        assertEquals("UPI", d.routine.mode); assertTrue(d.routine.peopleOnly); assertEquals(6, d.from)
        assertEquals("Payments of ₹60 to ₹180 by UPI, to people rather than shops, on Mon, Tue, Wed, between 8:40 and 10:35 am or 6 and 7:50 pm.", d.words)
    }

    @Test fun timesThatFollowOneAnotherThroughTheDayAreNotChainedIntoOneLongWindow() {
        // Every 80 minutes from 8:00 to 14:40: each is within 90 minutes of the last, but a window may span two hours at most.
        val day = listOf("08:00", "09:20", "10:40", "12:00", "13:20", "14:40").map { f("2026-11-02", it, 100) }
        val w = TagSuggest.derive(day, zone)!!.routine.windows
        assertTrue(w.toString(), w.all { it.to - it.from <= 120 + 60 + 5 })
        assertEquals(listOf(Routines.Window(450, 590), Routines.Window(610, 750), Routines.Window(770, 910)), w)
        val overlap = listOf("08:00", "08:05", "09:20", "10:10", "11:00").map { f("2026-11-03", it, 100) }
        assertEquals(listOf(Routines.Window(450, 690)), TagSuggest.derive(overlap, zone)!!.routine.windows)
        val card = f("2026-11-09", "09:20", 120, mode = "CARD")
        assertEquals("₹120 · Mon 9 Nov, 9:20 am · Card, not a known shop", TagSuggest.reason(card, zone))
    }

    @Test fun fewerThanFiveTaggedPaymentsSuggestNothing() {
        assertNull(TagSuggest.derive(tagged.take(4), zone))
    }

    @Test fun onlyUntaggedCountedPaymentsThatFitAreSuggestedNewestFirst() {
        val d = TagSuggest.derive(tagged, zone)!!
        val fit = f("2026-11-09", "09:20", 120)
        val newer = f("2026-11-10", "19:00", 90, source = "you")                 // the owner chose its category: still a candidate
        val notCounted = f("2026-11-09", "09:30", 120, excluded = true)
        val own = f("2026-11-09", "09:35", 120, kind = "transfer", source = "transfer", category = Seed.OWN_TRANSFER)
        val refund = Routines.Facts(++next, 12_000, at("2026-11-09", "09:40"), true, "UPI", "Teal Bank|3141", "Driver", false, false, Seed.PEOPLE, "refund", "expense", false)
        val shop = f("2026-11-09", "09:45", 120, shop = true)
        val tooBig = f("2026-11-09", "09:50", 300)
        val wrongTime = f("2026-11-09", "14:00", 120)
        val saturday = f("2026-11-07", "09:20", 120)
        val card = f("2026-11-09", "09:25", 120, mode = "CARD")
        val unknown = f("2026-11-11", "12:00", 100, known = false)
        val all = tagged + listOf(fit, newer, notCounted, own, refund, shop, tooBig, wrongTime, saturday, card, unknown)
        val found = TagSuggest.find(d, all, tagged.map { it.id }.toSet(), zone)
        assertEquals(listOf(newer.id, fit.id), found.fits.map { it.f.id })
        assertEquals(listOf(unknown.id), found.timeUnknown.map { it.f.id })
        assertEquals("₹120 · Mon 9 Nov, 9:20 am · UPI to a person", found.fits[1].reason)
        assertEquals("₹100 · Wed 11 Nov, time not known · UPI to a person", found.timeUnknown[0].reason)
    }

    @Test fun onePaymentTaggedByHandMakesANarrowerPatternForThePrompt() {
        val d = TagSuggest.single(f("2026-11-02", "09:10", 100), zone)
        assertEquals(8_000L, d.routine.minMinor); assertEquals(12_000L, d.routine.maxMinor)
        assertEquals(listOf(Routines.Window(505, 595)), d.routine.windows)
        assertEquals(Routines.WEEKDAYS, d.routine.days)
        val unknownTime = TagSuggest.single(f("2026-11-07", "12:00", 100, known = false), zone)
        assertTrue(unknownTime.routine.windows.isEmpty()); assertEquals(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), unknownTime.routine.days)
    }
}
