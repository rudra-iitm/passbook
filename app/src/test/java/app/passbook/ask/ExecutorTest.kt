package app.passbook.ask

import app.passbook.ask.AskFixture.answer
import app.passbook.ask.AskFixture.ledger
import app.passbook.bills.Bill
import app.passbook.bills.BillStates
import app.passbook.bills.BillStatus
import app.passbook.bills.BillTxn
import app.passbook.bills.BillsUi
import app.passbook.data.CashFlow
import app.passbook.data.FlowRow
import app.passbook.data.TxnRow
import app.passbook.data.Spending
import app.passbook.ui.Coverage
import app.passbook.ui.InvestedValue
import app.passbook.ui.NetWorth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/** Every intent run on the fixture ledger, with the figures worked out by hand. */
class ExecutorTest {
    private val f = AskFixture
    private fun money(a: Answer) = (a.figure as Figure.Money).minor
    private fun count(a: Answer) = (a.figure as Figure.Count).n
    private val thisMonth = Period.Named(NamedPeriod.ThisMonth)
    private fun spend(p: Period? = thisMonth, filters: Filters = Filters()) = AskQuery(Intent.Total, Measure.Spending, p, filters = filters)

    @Test fun spendingThisMonthNetsRefundsAndLeavesOutWhatIsNotCounted() {
        val a = answer(spend())
        assertEquals(28_099_25L, money(a))
        // Not counted, an account kept out of spending, transfers, the card bill and investments are never in it.
        listOf(f.notCounted, f.sideSpend, f.ownOut, f.cardBill, f.novFund).forEach { assertFalse(it.payee, it in a.rows) }
        assertTrue("the refund netted off is shown with the payments", f.matchedBack in a.rows)
        assertEquals("Spending across all payees, 1–20 Nov 2026, all accounts · 11 payments", a.restatement)
        assertEquals("You spent ₹28,099.25 across all payees, 1–20 Nov 2026.", a.sentence)
    }

    @Test fun aRefundIsNettedInThePaymentsMonthAndNeverBelowNothing() {
        // October's shoes came back in November: October's Shopping is nothing, and November is untouched by it.
        val oct = answer(spend(Period.Month(YearMonth.of(2026, 10))))
        assertEquals(1_050_50L, money(oct))
        val shoppingOct = answer(spend(Period.Month(YearMonth.of(2026, 10)), Filters(categories = listOf("Shopping"))))
        assertEquals(0L, money(shoppingOct))
        // A week holding only a refund is nothing spent, not less than nothing.
        val week = answer(spend(Period.Named(NamedPeriod.ThisWeek), Filters(categories = listOf("Eating out"))))
        assertEquals(0L, money(week))
    }

    @Test fun eachMeasureMatchesItsOwnDefinition() {
        assertEquals(90_000_00L, money(answer(AskQuery(Intent.Total, Measure.Income, thisMonth))))
        assertEquals(5_000_00L, money(answer(AskQuery(Intent.Total, Measure.Invested, thisMonth))))
        assertEquals(275_00L, money(answer(AskQuery(Intent.Total, Measure.Refunds, thisMonth))))
        assertEquals(61_975_75L, money(answer(AskQuery(Intent.Total, Measure.Net, thisMonth))))
    }

    @Test fun officeTravelIsRidesAtOfficeHoursForTheUsualFare() {
        val windows = listOf(TimeWindow(LocalTime.of(10, 30), LocalTime.of(11, 30)), TimeWindow(LocalTime.of(19, 0), LocalTime.of(20, 0)))
        val rides = Filters(minMinor = 100_00, maxMinor = 150_00, times = windows)
        val a = answer(spend(filters = rides))
        assertEquals(500_00L, money(a))
        assertEquals(setOf(f.ride1, f.ride2, f.ride3, f.ride4), a.rows.toSet())   // lunch at 1 pm is not a ride
        assertTrue(a.restatement, a.restatement.contains("₹100 to ₹150, paid 10:30 am to 11:30 am or 7 pm to 8 pm"))
        assertTrue(a.sentence, a.sentence.startsWith("You spent ₹500 across all payees, on payments of ₹100 to ₹150, paid 10:30 am"))
        val weekdays = answer(spend(filters = rides.copy(weekdays = DayOfWeek.entries.take(5).toSet())))
        assertEquals(370_00L, money(weekdays))
        assertTrue(weekdays.restatement.contains("on weekdays"))
    }

    @Test fun periodsAreIndianAndFinancialYearsRunAprilToMarch() {
        // Paid at 00:30 on 1 November in India: November's, though it was still 31 October in London.
        assertEquals(90_000_00L, money(answer(AskQuery(Intent.Total, Measure.Income, Period.Month(YearMonth.of(2026, 11))))))
        assertEquals(90_000_00L, money(answer(AskQuery(Intent.Total, Measure.Income, Period.Range(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 1))))))
        assertEquals(90_000_00L, money(answer(AskQuery(Intent.Total, Measure.Income, Period.Month(YearMonth.of(2026, 10))))))
        val fy25 = answer(spend(Period.FinancialYear(2025), Filters(categories = listOf("Health"))))
        assertEquals(3_000_00L, money(fy25)); assertTrue(fy25.restatement.contains("FY 2025-26, 1 Apr 2025 – 31 Mar 2026"))
        val fy26 = answer(spend(Period.Named(NamedPeriod.ThisFy), Filters(categories = listOf("Health"))))
        assertEquals(4_999_00L, money(fy26)); assertTrue(fy26.restatement.contains("FY 2026-27, 1 Apr – 20 Nov 2026"))
        assertEquals(510_00L, money(answer(spend(Period.Named(NamedPeriod.ThisWeek)))))   // Monday 16 to Friday 20 November
        assertEquals(999_00L, money(answer(spend(Period.Named(NamedPeriod.LastWeek)))))
        assertEquals(450_00L, money(answer(spend(Period.Named(NamedPeriod.Yesterday)))))
        assertEquals(510_00L, money(answer(spend(Period.LastDays(5)))))
        assertEquals("last 3 months, 1 Sep – 20 Nov 2026", Periods.resolve(Period.LastMonths(3), f.today).label)
        assertEquals("1–30 Nov 2026", Periods.resolve(Period.Named(NamedPeriod.ThisMonth), LocalDate.of(2026, 11, 30)).label)
        assertEquals("1–31 Dec 2026", Periods.resolve(Period.Month(YearMonth.of(2026, 12)), LocalDate.of(2027, 1, 1)).label)
        assertEquals("FY 2025-26, 1 Apr 2025 – 31 Mar 2026", Periods.resolve(Period.Named(NamedPeriod.ThisFy), LocalDate.of(2026, 3, 31)).label)
        assertEquals("FY 2026-27, 1 Apr 2026", Periods.resolve(Period.Named(NamedPeriod.ThisFy), LocalDate.of(2026, 4, 1)).label)
        assertEquals(listOf(YearMonth.of(2025, 4)), Periods.resolve(Period.Named(NamedPeriod.LastFy), LocalDate.of(2026, 5, 1)).months!!.take(1))
    }

    @Test fun nothingMatchingIsSaidPlainly() {
        val a = answer(spend(Period.Month(YearMonth.of(2026, 1))))
        assertEquals(0L, money(a)); assertEquals("You spent nothing across all payees, 1–31 Jan 2026.", a.sentence); assertNotNull(a.note)
        val l = answer(AskQuery(Intent.List, Measure.Spending, Period.Named(NamedPeriod.Today)))
        assertEquals(0, count(l)); assertTrue(l.rows.isEmpty())
        assertEquals(Figure.Words("Nothing to rank"), answer(AskQuery(Intent.Top, Measure.Spending, Period.Named(NamedPeriod.Today), by = GroupBy.Payee)).figure)
        assertEquals(Figure.Words("None"), answer(AskQuery(Intent.Largest, Measure.Spending, Period.Named(NamedPeriod.Today))).figure)
    }

    @Test fun listsSortAndLimitAndCountCountsPaymentsNotRefunds() {
        val newest = answer(AskQuery(Intent.List, Measure.Spending, thisMonth, limit = 3))
        assertEquals(listOf(f.unknown, f.matchedBack, f.metro), newest.rows)
        val biggest = answer(AskQuery(Intent.List, Measure.Spending, thisMonth, sort = Sort.Largest, limit = 2))
        assertEquals(listOf(f.novRent, f.novPharma), biggest.rows)
        val c = answer(AskQuery(Intent.Count, Measure.Spending, thisMonth, filters = Filters(categories = listOf("Eating out"))))
        assertEquals(1, count(c))
        assertEquals(3, count(answer(AskQuery(Intent.Count, Measure.Spending, thisMonth, filters = Filters(payees = listOf("venkat"))))))
        val upi = answer(AskQuery(Intent.Count, null, thisMonth, filters = Filters(modes = listOf("CARD"))))
        assertEquals(setOf(f.cab, f.novFood, f.unmatchedBack, f.matchedBack), upi.rows.toSet())
        val notInStatement = answer(AskQuery(Intent.List, null, thisMonth, filters = Filters(inStatement = false)))
        assertEquals(listOf(f.novFood), notInStatement.rows)
        val text = answer(AskQuery(Intent.List, null, Period.Named(NamedPeriod.All), filters = Filters(text = "lotus")))
        assertEquals(3, text.rows.size)
    }

    @Test fun topGroupsNetTheSameWayAndRankByTotalOrCount() {
        val cats = answer(AskQuery(Intent.Top, Measure.Spending, thisMonth, by = GroupBy.Category, n = 3))
        assertEquals(listOf("Rent" to 25_000_00L, "Health" to 999_00L, "People" to 650_00L), cats.items.map { it.label to it.minor })
        assertEquals("Rent", cats.heroLabel)
        val payees = answer(AskQuery(Intent.Top, Measure.Spending, thisMonth, by = GroupBy.Payee, rank = Rank.Count, n = 1))
        assertEquals("R. Venkat", payees.items.single().label); assertEquals(Figure.Count(3, "payments"), payees.figure)
        val tags = answer(AskQuery(Intent.Top, Measure.Spending, Period.Named(NamedPeriod.All), by = GroupBy.Tag))
        assertEquals(listOf("Hill trip" to 2_720_00L, "Hilltop dinner" to 820_25L, "Work" to 320_00L), tags.items.map { it.label to it.minor })
        // Tapping a line asks for that one's total.
        assertEquals(listOf("Rent"), cats.items.first().ask!!.filters.categories)
    }

    @Test fun comparingTwoPeriodsUsesTheSameFilters() {
        val a = answer(AskQuery(Intent.Compare, Measure.Spending, thisMonth, Period.Named(NamedPeriod.LastMonth), Filters(categories = listOf("Eating out"))))
        assertEquals(620_25L, money(a))
        assertEquals(listOf(620_25L, 1_050_50L), a.bars.map { it.minor })
        assertTrue(a.sentence, a.sentence.contains("₹430.25 less than ₹1,050.50"))
        assertEquals("The first period is not over yet.", a.note)
    }

    @Test fun averagesCountOnlyDaysTheRecordsCover() {
        val day = answer(AskQuery(Intent.Average, Measure.Spending, thisMonth, per = Per.Day))
        assertEquals(1_404_96L, money(day))   // ₹28,099.25 over 20 days, rounded half up
        val week = answer(AskQuery(Intent.Average, Measure.Spending, thisMonth, per = Per.Week))
        assertEquals(9_834_74L, money(week))
        // The records begin on 28 March; a year asked for from January is averaged from there, and says so.
        val year = answer(AskQuery(Intent.Average, Measure.Spending, Period.Named(NamedPeriod.ThisYear), per = Per.Month))
        assertTrue(year.note!!.contains("28 Mar 2026"))
    }

    @Test fun biggestAndSmallestArePaymentsNotRefunds() {
        val big = answer(AskQuery(Intent.Largest, Measure.Spending, thisMonth))
        assertEquals(25_000_00L, money(big)); assertEquals("Lakeview Homes", big.heroLabel)
        val small = answer(AskQuery(Intent.Smallest, Measure.Spending, thisMonth, n = 2))
        assertEquals(listOf(f.metro, f.ride3), small.rows)
        val anyBig = answer(AskQuery(Intent.Largest, null, thisMonth))
        assertEquals(f.novSalary, anyBig.rows.single())
    }

    @Test fun moneyOutIsTheCashFlowPagesFigureWhichIsNotAlwaysSpending() {
        // ₹1,500 of pay handed back to the employer, filed under Other income: it left the account, so the cash-flow page counts it
        // as money out; it is not spending, which counts expense categories only.
        val back = TxnRow(9_101, f.at("2026-11-18", "10:00"), -1_500_00, "Northwind Labs", 17, "Other income", "income", f.teal.name, f.teal.masked, true, "2026-11", "Northwind Labs", "cloud", "NEFT", false)
        val l = f.ledger(f.rows + back)
        val nov = Period.Month(YearMonth.of(2026, 11))
        // The cash-flow page's own sum of November's rows (Home's IS_FLOW: counted, on a counted account, not a transfer).
        val flow = CashFlow.of(l.rows.filter { it.cashflowMonth == "2026-11" && l.counts(it) && it.categoryKind != "transfer" }
            .map { FlowRow(it.postedAt, it.amountMinor, Spending.nets(it), it.cashflowMonth, Spending.isUnmatchedRefund(it)) }, f.zone)
        val out = answer(AskQuery(Intent.Total, Measure.MoneyOut, nov), l)
        val spent = answer(AskQuery(Intent.Total, Measure.Spending, nov), l)
        assertEquals("Home's Money out", flow.outMinor, money(out))
        assertEquals("spending leaves the handed-back pay out", money(spent) + 1_500_00L, money(out))
        assertTrue(back in out.rows); assertFalse(back in spent.rows)
        assertEquals("${Executor.rs(flow.outMinor)} went out across all payees, 1–20 Nov 2026.", out.sentence)
        assertEquals("Money out across all payees, 1–20 Nov 2026, all accounts · ${flow.outCount} payments out", out.restatement)
        // In, out and net are the one page's three figures: they add up as that page's do.
        val moneyIn = money(answer(AskQuery(Intent.Total, Measure.Income, nov), l)); val net = money(answer(AskQuery(Intent.Total, Measure.Net, nov), l))
        assertEquals(net, moneyIn + flow.refundsMinor + flow.refundedBeyondMinor - money(out))
        // The largest payment out is the rent, whichever of the two is asked.
        assertEquals(f.novRent, answer(AskQuery(Intent.Largest, Measure.MoneyOut, nov), l).rows.single())
    }

    @Test fun aTrendIsOneBarPerMonthFromWhereTheRecordsBegin() {
        val t = answer(AskQuery(Intent.Trend, Measure.Spending, Period.LastMonths(3)))
        assertEquals(listOf("Sep" to 0L, "Oct" to 1_050_50L, "Nov" to 28_099_25L), t.bars.map { it.label to it.minor })
        assertEquals(29_149_75L, money(t))
        assertEquals("Nov 2026 so far", t.items.first().label)
    }

    @Test fun balancesAndNetWorthAreTheScreensOwnFigures() {
        val n = NetWorth.of(f.accounts, InvestedValue(10_000_00, 0, 0), "purchases read from email", emptyList())
        val l = Ledger(f.rows, f.accounts, f.today, f.zone, netWorth = n)
        val nw = answer(AskQuery(Intent.Balance, balance = BalanceOf.NetWorth), l)
        // The figure Home and the net worth page draw: each balance as it reads (₹1,23,457 and ₹5,000), plus ₹10,000 invested, less
        // ₹12,345 on the card. The exact ₹1,26,111.78 is drawn on no screen.
        assertEquals(n.totalShownMinor, money(nw))
        assertEquals(1_23_457_00L + 5_000_00L + 10_000_00L - 12_345_00L, money(nw))
        assertEquals("Your net worth is ₹1,26,112: ₹1,28,457 in bank, plus ₹10,000 invested, less ₹12,345 on cards.", nw.sentence)
        assertTrue(nw.note!!.contains("1 account has no known balance"))
        // The bank total is each balance as it reads, added up (₹1,23,457 and ₹5,000), as the Accounts page and Home's "In bank" add them.
        assertEquals(1_28_457_00L, money(answer(AskQuery(Intent.Balance, balance = BalanceOf.All), l)))
        assertEquals(n.bankShownMinor, money(answer(AskQuery(Intent.Balance, balance = BalanceOf.All), l)))
        assertEquals(12_345_00L, money(answer(AskQuery(Intent.Balance, balance = BalanceOf.CardOwed), l)))
        val one = answer(AskQuery(Intent.Balance, balance = BalanceOf.Account, filters = Filters(account = "3141")), l)
        assertEquals(1_23_456_78L, money(one)); assertTrue(one.sentence.startsWith("Teal Bank Savings ··3141: ₹1,23,456.78"))
        assertEquals(Figure.Words("Not known yet"), answer(AskQuery(Intent.Balance, balance = BalanceOf.Account, filters = Filters(account = "heron")), l).figure)
        assertTrue(Executor.run(AskQuery(Intent.Balance, balance = BalanceOf.NetWorth), ledger()) is Outcome.CantAnswer)
    }

    @Test fun billsAnswerFromTheBillsPagesOwnStates() {
        val txns = f.rows.filter { it.amountMinor < 0 }.map { BillTxn(it.id, it.postedAt, it.amountMinor, it.payee, it.payeeRaw, it.categoryName, it.categoryKind, it.categorySource, it.mode, it.accountName, it.masked) }
        val rent = Bill(1, "Lakeview Homes", "lakeview homes", 25_000_00, "monthly", LocalDate.of(2026, 11, 2).toEpochDay(), Bill.ACTIVE, Bill.MANUAL, 0)
        val pharma = Bill(2, "Lotus Pharmacy", "lotus pharmacy", 999_00, "monthly", LocalDate.of(2026, 11, 25).toEpochDay(), Bill.ACTIVE, Bill.MANUAL, 0)
        val gym = Bill(3, "Peak Gym", "peak gym", 1_500_00, "monthly", LocalDate.of(2026, 11, 5).toEpochDay(), Bill.ACTIVE, Bill.MANUAL, 0)
        val ui = BillsUi.build(listOf(rent, pharma, gym), txns, f.today, f.zone)
        val l = Ledger(f.rows, f.accounts, f.today, f.zone, bills = ui)
        val next = answer(AskQuery(Intent.Bills, bills = BillsShow.Next), l)
        assertEquals("Lotus Pharmacy", next.heroLabel); assertEquals(999_00L, money(next))
        assertTrue(next.sentence, next.sentence.startsWith("Next: Lotus Pharmacy, ₹999, due in 5 days, 25 Nov 2026."))
        val overdue = answer(AskQuery(Intent.Bills, bills = BillsShow.Overdue), l)
        assertEquals(ui.overdueMinor, money(overdue)); assertEquals(listOf("Peak Gym"), overdue.items.map { it.label })
        val paid = answer(AskQuery(Intent.Bills, bills = BillsShow.Paid), l)
        assertEquals(ui.paidMinor, money(paid)); assertEquals(listOf(f.novRent), paid.rows)
        val one = answer(AskQuery(Intent.Bills, filters = Filters(payees = listOf("lakeview"))), l)
        assertTrue(one.sentence, one.sentence.startsWith("Lakeview Homes was paid, ₹25,000 on 2 Nov 2026"))
    }

    private fun billPaid(id: Long, payee: String, date: String, rupees: Long) = BillTxn(id, f.at(date), -rupees * 100, payee, payee, "Subscriptions", "expense", "cloud", "CARD", "Orbit Card", "2718")
    private fun dueNext(bills: List<Bill>, paid: List<BillTxn>, today: LocalDate): Pair<BillsUi, Answer> {
        val ui = BillsUi.build(bills, paid, today, f.zone)
        return ui to answer(AskQuery(Intent.Bills, bills = BillsShow.Next), Ledger(emptyList(), f.accounts, today, f.zone, bills = ui))
    }

    @Test fun whatIsDueNextIsAnsweredWithTheOverdueBillWhenEveryBillIsOverdue() {
        // One bill, Streamly at ₹199 a month, paid on 5 October and 5 November. On 6 December it is a day late.
        val streamly = Bill(1, "Streamly", "streamly", 199_00, "monthly", LocalDate.of(2026, 11, 5).toEpochDay(), Bill.ACTIVE, Bill.SUGGESTED, 0)
        val paid = listOf(billPaid(1, "Streamly", "2026-10-05", 199), billPaid(2, "Streamly", "2026-11-05", 199))
        val (ui, next) = dueNext(listOf(streamly), paid, LocalDate.of(2026, 12, 6))
        assertEquals(listOf("Overdue"), ui.sections.map { it.title }); assertNull(ui.next)
        // It said "No bills yet. You have no bills set up yet."
        assertEquals("Streamly", next.heroLabel); assertEquals(199_00L, money(next))
        assertEquals("Streamly, ₹199, was due yesterday (5 Dec 2026) and is overdue. It is due again 5 Jan 2027.", next.sentence)
        assertEquals(listOf("Streamly"), next.items.map { it.label })
        // With two overdue and nothing else, both are the answer, at what the page's "Overdue now" comes to.
        val gym = Bill(2, "Harbour Gym", "harbour gym", 1_500_00, "monthly", LocalDate.of(2026, 11, 3).toEpochDay(), Bill.ACTIVE, Bill.SUGGESTED, 0)
        val (both, two) = dueNext(listOf(streamly, gym), paid + billPaid(3, "Harbour Gym", "2026-11-03", 1_500), LocalDate.of(2026, 12, 6))
        assertEquals(both.overdueMinor, money(two)); assertEquals("2 bills are overdue, ₹1,699 in all. No other bill is set up.", two.sentence)
        // Only with no bill at all does it say none is set up.
        val (_, none) = dueNext(emptyList(), paid, LocalDate.of(2026, 12, 6))
        assertEquals(Figure.Words("No bills yet"), none.figure); assertEquals("You have no bills set up yet.", none.sentence)
    }

    @Test fun whatIsDueNextSaysSoWhenTheOnlyBillIsACardsBill() {
        // ₹12,000 goes to the card on the 18th, and that is tracked as a bill. The Bills page keeps it under "Card bills", out of its lists.
        val card = Bill(1, "Kaveri Bank Card", "kaveri bank card", 12_000_00, "monthly", LocalDate.of(2026, 11, 18).toEpochDay(), Bill.ACTIVE, Bill.SUGGESTED, 0)
        val paid = listOf("2026-10-18", "2026-11-18").mapIndexed { i, d -> billPaid(i + 1L, "Kaveri Bank Card", d, 12_000).copy(categoryName = "Card payment", categoryKind = "transfer") }
        val (ui, next) = dueNext(listOf(card), paid, LocalDate.of(2026, 12, 11))
        assertTrue(ui.sections.isEmpty()); assertEquals(listOf(1L), ui.cardSide.map { it.bill.id })
        assertEquals(Figure.Words("Card bills only"), next.figure)
        assertEquals("The only bill set up is a card bill: Kaveri Bank Card. The Bills page lists it under Card bills.", next.sentence)
    }

    @Test fun whatIsDueNextIsTheBillsPagesFirstUpcomingLine() {
        // 17 December. The milk round is paid for this week and due again on the 23rd; FibreNet is due on the 25th.
        val milk = Bill(1, "Milk Round", "milk round", 250_00, "weekly", LocalDate.of(2026, 12, 9).toEpochDay(), Bill.ACTIVE, Bill.SUGGESTED, 0)
        val net = Bill(2, "FibreNet Broadband", "fibrenet broadband", 999_00, "monthly", LocalDate.of(2026, 11, 25).toEpochDay(), Bill.ACTIVE, Bill.SUGGESTED, 0)
        val paid = listOf(billPaid(1, "Milk Round", "2026-12-09", 250), billPaid(2, "Milk Round", "2026-12-16", 250), billPaid(3, "FibreNet Broadband", "2026-11-25", 999))
        val (ui, next) = dueNext(listOf(milk, net), paid, LocalDate.of(2026, 12, 17))
        val first = ui.sections.single { it.title == "Upcoming" }.rows.first()
        assertEquals("Milk Round", first.state.bill.name); assertEquals("paid 16 Dec, due again in 6 days", first.words)
        // It named FibreNet, "due in 8 days", passing over the line above it on the page.
        assertEquals(first.state.bill.name, next.heroLabel); assertEquals(first.amountMinor, money(next))
        // The period holds the milk round on 23 and 30 December and 6 and 13 January, and FibreNet once.
        assertEquals(4 * 250_00L + 999_00L, ui.dueSoonMinor)
        assertEquals("Next: Milk Round, ₹250, next due 23 Dec 2026. 5 payments come to ₹1,999 in the next 30 days.", next.sentence)
    }

    @Test fun aLateBillIsWordedAsTheBillsPageWordsItFromTheStateThatPageShows() {
        val txns = f.rows.filter { it.amountMinor < 0 }.map { BillTxn(it.id, it.postedAt, it.amountMinor, it.payee, it.payeeRaw, it.categoryName, it.categoryKind, it.categorySource, it.mode, it.accountName, it.masked) }
        fun monthly(id: Long, name: String, rupees: Long, day: Int) = Bill(id, name, name.lowercase(), rupees * 100, "monthly", LocalDate.of(2026, 11, day).toEpochDay(), Bill.ACTIVE, Bill.MANUAL, 0)
        // Today is 20 November. The shoe shop's instalment was due on the 5th and the cab pass on the 17th: both are late, and a bill
        // is overdue from the day after it was due, so the Bills page lists both under Overdue. The pharmacy is due on the 25th.
        val ui = BillsUi.build(listOf(monthly(3, "Brightloom", 2_400, 5), monthly(4, "Swift Cabs", 320, 17), monthly(5, "Lotus Pharmacy", 999, 25)), txns, f.today, f.zone)
        val l = Ledger(f.rows, f.accounts, f.today, f.zone, bills = ui)
        fun about(name: String) = answer(AskQuery(Intent.Bills, filters = Filters(payees = listOf(name))), l).sentence
        val shoes = ui.overdue.single { it.bill.name == "Brightloom" }; val cabs = ui.overdue.single { it.bill.name == "Swift Cabs" }
        assertEquals(BillStatus.Overdue, shoes.status); assertEquals(BillStatus.Overdue, cabs.status)
        assertEquals(listOf("Lotus Pharmacy"), ui.upcoming.map { it.bill.name })
        assertEquals("was due 15 days ago", BillStates.dueWords(shoes.daysUntilDue))
        assertEquals("Brightloom, ₹2,400, was due 15 days ago (5 Nov 2026) and is overdue.", about("brightloom"))
        // Three days late is overdue as well, on the Bills page and here: there are no days of grace in which the two could differ.
        assertEquals("Swift Cabs, ₹320, was due 3 days ago (17 Nov 2026) and is overdue.", about("swift cabs"))
        assertEquals("Lotus Pharmacy, ₹999, is due in 5 days (25 Nov 2026).", about("lotus pharmacy"))
        for (s in listOf(about("brightloom"), about("swift cabs"), about("lotus pharmacy"))) assertFalse(s, s.contains("since"))
    }

    @Test fun holdingsAreValuedAsTheInvestmentsPageDoes() {
        val lines = listOf(HoldingLine("Aster Flexi Cap Fund", 6_200_00, 5_000_00), HoldingLine("Banyan Index Fund", 4_100_00, 5_000_00), HoldingLine("Cedar Gold Fund", null, 1_000_00))
        val n = NetWorth.of(f.accounts, InvestedValue(10_300_00, 0, 1), "purchases read from email", emptyList())
        val l = Ledger(f.rows, f.accounts, f.today, f.zone, netWorth = n, holdings = lines)
        val v = answer(AskQuery(Intent.Holdings, holdings = HoldingsShow.Value), l)
        assertEquals(n.investedShownMinor, money(v)); assertEquals("Aster Flexi Cap Fund", v.items.first().label); assertEquals("1 holding not valued", v.note)
        val g = answer(AskQuery(Intent.Holdings, holdings = HoldingsShow.Gain), l)
        assertEquals(300_00L, money(g)); assertTrue(g.note!!.startsWith("1 holding left out"))
    }

    @Test fun aHoldingAtAnOlderPriceIsSaidWithThatPricesDate() {
        // Banyan's last price is 1 October's; Dune's is older still, from last year. Cedar has no price. The figure counts the two
        // at those prices, and the answer says of which day, as the Investments page does.
        val oct = LocalDate.of(2026, 10, 1); val lastYear = LocalDate.of(2025, 12, 30)
        val one = listOf(HoldingLine("Aster Flexi Cap Fund", 6_200_00, 5_000_00), HoldingLine("Banyan Index Fund", 4_100_00, 5_000_00, oct), HoldingLine("Cedar Gold Fund", null, 1_000_00))
        val n = NetWorth.of(f.accounts, InvestedValue(10_300_00, 1, 1), "purchases read from email", emptyList())
        val v = answer(AskQuery(Intent.Holdings, holdings = HoldingsShow.Value), Ledger(f.rows, f.accounts, f.today, f.zone, netWorth = n, holdings = one))
        assertEquals("Includes 1 holding at its price as of 1 Oct; 1 holding not valued", v.note)
        assertEquals("₹5,000 paid · at its price as of 1 Oct", v.items.single { it.label == "Banyan Index Fund" }.detail)
        assertEquals("₹5,000 paid", v.items.single { it.label == "Aster Flexi Cap Fund" }.detail)
        // Several: how many, and the oldest day, with its year when it is not this one. Said the same with net worth still being worked out.
        val two = one + HoldingLine("Dune Bond Fund", 2_000_00, 2_000_00, lastYear)
        val w = answer(AskQuery(Intent.Holdings, holdings = HoldingsShow.Value), Ledger(f.rows, f.accounts, f.today, f.zone, holdings = two))
        assertEquals("Includes 2 holdings at older prices, the oldest as of 30 Dec 2025; 1 holding not valued", w.note)
        // Full context is handed the day as a day, since it never reads one out of words.
        val pack = ContextPack.build(Ledger(f.rows, f.accounts, f.today, f.zone, holdings = two)).getJSONObject("holdings").getJSONObject("older_prices")
        assertEquals(2, pack.getInt("count")); assertEquals("2025-12-30", pack.getString("as_of"))
        // With no day handed over (a ledger built without them), the note is the one net worth already gave.
        assertEquals("1 holding not valued", answer(AskQuery(Intent.Holdings), Ledger(f.rows, f.accounts, f.today, f.zone, netWorth = NetWorth.of(f.accounts, InvestedValue(10_300_00, 0, 1), "purchases read from email", emptyList()),
            holdings = listOf(HoldingLine("Aster Flexi Cap Fund", 6_200_00, 5_000_00), HoldingLine("Cedar Gold Fund", null, 1_000_00)))).note)
    }

    @Test fun reviewCountsWhatTheReviewQueueHolds() {
        val a = answer(AskQuery(Intent.Review))
        assertEquals(listOf(f.unknown), a.rows)
        assertEquals(1, count(a))
    }

    @Test fun coverageSaysWhatTheSourcesPageSays() {
        val ok = Coverage.of(listOf(Coverage.Stmt(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31), true)), LocalDate.of(2026, 10, 1), f.today)
        val gap = Coverage.of(listOf(Coverage.Stmt(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30), true), Coverage.Stmt(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 15), true)), LocalDate.of(2026, 9, 1), f.today)
        val l = Ledger(f.rows, f.accounts, f.today, f.zone, coverage = listOf(AccountCoverage(f.teal, ok), AccountCoverage(f.orbit, gap)))
        val a = answer(AskQuery(Intent.Coverage), l)
        assertEquals(Figure.Count(1, "account with a gap"), a.figure)
        assertTrue(a.sentence, a.sentence.contains("Orbit Card ··2718: Statements cover 1 – 30 Sep, 1 – 15 Nov. Missing: 1 – 31 Oct."))
    }

    @Test fun whenGivesTheFirstOrLastPayment() {
        val last = answer(AskQuery(Intent.When, Measure.Spending, filters = Filters(payees = listOf("lotus"))))
        assertEquals(listOf(f.novPharma), last.rows); assertEquals("Lotus Pharmacy", last.heroLabel)
        val first = answer(AskQuery(Intent.When, Measure.Spending, filters = Filters(payees = listOf("lotus")), which = Which.First))
        assertEquals(listOf(f.oldMarch), first.rows)
        assertTrue(first.sentence, first.sentence.startsWith("Your first payment to Lotus Pharmacy was ₹3,000 on Sat, 28 Mar 2026"))
    }

    @Test fun regularPaymentsAreTheRegularMoneyPagesOwnList() {
        // Harbour Gym is found from its payments. FibreNet is found at ₹999 and tracked at ₹1,099. Streamly is tracked, with two
        // payments read. Ridge Insurance, ₹24,000 a year, was typed in and has not been paid yet.
        val today = LocalDate.of(2026, 11, 20)
        var id = 9000L
        fun paid(payee: String, months: IntRange, day: Int, rupees: Long) = months.map { billPaid(id++, payee, "2026-%02d-%02d".format(it, day), rupees) }
        val txns = paid("Harbour Gym", 8..11, 5, 1_500) + paid("FibreNet", 8..11, 10, 999) + paid("Streamly", 10..11, 15, 199)
        fun bill(id: Long, name: String, rupees: Long, cadence: String, anchor: String) = Bill(id, name, name.lowercase(), rupees * 100, cadence, LocalDate.parse(anchor).toEpochDay(), Bill.ACTIVE, Bill.MANUAL, 0)
        val ui = BillsUi.build(listOf(bill(1, "FibreNet", 1_099, "monthly", "2026-11-10"), bill(2, "Streamly", 199, "monthly", "2026-11-15"), bill(3, "Ridge Insurance", 24_000, "yearly", "2027-03-01")), txns, today, f.zone)
        val rows = txns.map { app.passbook.data.TxnRow(it.id, it.postedAt, it.amountMinor, it.payee, 7, "Subscriptions", "expense", "Orbit Card", "2718", true, YearMonth.from(Instant.ofEpochMilli(it.postedAt).atZone(f.zone)).toString(), it.payeeRaw, "cloud", "CARD") }
        // What the Regular money page lists, from the function the page itself calls: four lines, ₹57,576 a year.
        val page = app.passbook.bills.RegularPayments.goingOut(rows, ui.active, today, f.zone)
        assertEquals(listOf("Ridge Insurance", "Harbour Gym", "FibreNet", "Streamly"), page.map { it.name })
        assertEquals(57_576_00L, app.passbook.bills.RegularPayments.yearlyTotal(page))
        // Ask said "2 regular payments, about ₹29,988 a year": the found rhythms alone, and FibreNet at ₹999, not at what is tracked.
        val out = answer(AskQuery(Intent.Recurring, flow = Flow.Out), Ledger(rows, f.accounts, today, f.zone, bills = ui))
        assertEquals(page.map { it.name }, out.items.map { it.label }); assertEquals(page.map { it.usualMinor }, out.items.map { it.minor })
        assertEquals(app.passbook.bills.RegularPayments.yearlyTotal(page), money(out))
        assertEquals("4 regular payments, about ₹57,576 a year at their usual amounts.", out.sentence)
        // A tracked bill's line is the page's line for it; a found rhythm's says its rhythm and when it is next expected.
        assertEquals(app.passbook.bills.RegularPayments.trackedWords(ui.find(1)!!, today), out.items[2].detail)
        assertEquals("Bill you track · ₹24,000 every year · due in 101 days", out.items[0].detail)
        assertEquals("every month · 4 so far · next 5 Dec 2026", out.items[1].detail)
        // A bill with payments read can be opened as a list of them; one with none has nothing to list.
        assertNull(out.items[0].ask); assertEquals(listOf("fibrenet"), out.items[2].ask?.filters?.payees)
        // With no bill and nothing found there is nothing regular, going out or coming in.
        val none = Ledger(f.rows, f.accounts, f.today, f.zone)
        assertEquals(Figure.Words("None found"), answer(AskQuery(Intent.Recurring, flow = Flow.Out), none).figure)
        assertEquals(Figure.Count(0, "regular incomes"), answer(AskQuery(Intent.Recurring, flow = Flow.In), none).figure)   // two salaries are not yet a rhythm
    }

    @Test fun regularPaymentsWithNoSteadyRhythmAreNotGivenAYearlyFigure() {
        // Ridge Fuels is paid ₹2,000 every ten days: regular, but at no rhythm that says what a year costs.
        val today = LocalDate.of(2026, 12, 15)
        val fills = listOf("2026-11-02", "2026-11-12", "2026-11-22", "2026-12-02", "2026-12-12").mapIndexed { i, d -> billPaid(9100L + i, "Ridge Fuels", d, 2_000) }
        val rows = fills.map { app.passbook.data.TxnRow(it.id, it.postedAt, it.amountMinor, it.payee, 7, "Transport", "expense", "Orbit Card", "2718", true, YearMonth.from(Instant.ofEpochMilli(it.postedAt).atZone(f.zone)).toString(), it.payeeRaw, "cloud", "CARD") }
        val out = answer(AskQuery(Intent.Recurring, flow = Flow.Out), Ledger(rows, f.accounts, today, f.zone))
        // It said "1 regular payment, about ₹0 a year at their usual amounts".
        assertEquals(Figure.Count(1, "regular payment"), out.figure)
        assertEquals("1 regular payment, at no rhythm that gives a yearly figure.", out.sentence)
        // Beside a payment with a rhythm, it is counted and left out of the yearly figure, as the page leaves it out.
        val gym = listOf("2026-09-05", "2026-10-05", "2026-11-05", "2026-12-05").mapIndexed { i, d -> billPaid(9200L + i, "Harbour Gym", d, 1_500) }
        val both = (fills + gym).map { app.passbook.data.TxnRow(it.id, it.postedAt, it.amountMinor, it.payee, 7, "Transport", "expense", "Orbit Card", "2718", true, YearMonth.from(Instant.ofEpochMilli(it.postedAt).atZone(f.zone)).toString(), it.payeeRaw, "cloud", "CARD") }
        val mixed = answer(AskQuery(Intent.Recurring, flow = Flow.Out), Ledger(both, f.accounts, today, f.zone))
        assertEquals(18_000_00L, money(mixed))
        assertEquals("2 regular payments, about ₹18,000 a year at their usual amounts, leaving out 1 whose rhythm gives no yearly figure.", mixed.sentence)
    }

    @Test fun accountsNarrowByKindNameOrDigits() {
        val cards = answer(spend(filters = Filters(account = "card")))
        assertTrue(cards.restatement, cards.restatement.contains("1–20 Nov 2026, cards only"))
        assertTrue(cards.rows.all { it.accountName == "Orbit Card" })
        assertEquals(940_25L, money(cards))   // ₹320 cab + ₹820.25 dinner less the ₹200 refund
        assertEquals(money(answer(spend(filters = Filters(account = "teal")))), money(answer(spend(filters = Filters(account = "3141")))))
    }

    @Test fun aPayeeThatFitsSeveralIsAskedBackNotPicked() {
        val o = Executor.run(spend(Period.Named(NamedPeriod.All), Filters(payees = listOf("tamarind"))), ledger())
        o as Outcome.Clarify
        assertEquals("Did you mean Tamarind Kitchen or Tamarind Kitchen Express?", o.question)
        // A whole word more is as likely another place: asked, with "same person" first.
        assertEquals(listOf("All 2 · same person", "Tamarind Kitchen", "Tamarind Kitchen Express"), o.choices.map { it.label })
        assertEquals(1_460_25L - 200_00L, money(answer(o.choices[1].query)))   // ₹640 + ₹820.25 − ₹200
        assertEquals(410_50L, money(answer(o.choices[2].query)))
        assertEquals(1_670_75L, money(answer(o.choices[0].query)))
        // An exact, single match is not asked about.
        assertEquals(999_00L + 3_000_00 + 4_000_00, money(answer(spend(Period.Named(NamedPeriod.All), Filters(payees = listOf("Lotus Pharmacy"))))))
    }

    @Test fun tagsResolveOnThePhoneAndAPayeeWordMayBeATag() {
        // A tag's total nets only refunds that carry the tag too, as the Tags page does: the shoes' refund is not tagged.
        assertEquals(2_720_00L, money(answer(spend(Period.Named(NamedPeriod.All), Filters(tags = listOf("hill trip"))))))
        val viaPayee = answer(spend(Period.Named(NamedPeriod.All), Filters(payees = listOf("hilltop dinner"))))
        assertEquals(820_25L, money(viaPayee))
        assertTrue(viaPayee.restatement, viaPayee.restatement.startsWith("Spending tagged Hilltop dinner"))
        val o = Executor.run(spend(Period.Named(NamedPeriod.All), Filters(tags = listOf("hill"))), ledger())
        assertTrue(o is Outcome.Clarify)
    }

    @Test fun somethingNotInTheLedgerIsSaidNotGuessed() {
        val o = Executor.run(spend(filters = Filters(payees = listOf("office travel"))), ledger())
        o as Outcome.CantAnswer
        assertEquals("I can't find a payee or tag matching “office travel”.", o.message)
        assertTrue(o.suggestions.size in 2..3)
        assertTrue(Executor.run(spend(filters = Filters(account = "zephyr")), ledger()) is Outcome.CantAnswer)
    }

    @Test fun theFixtureTotalsAgreeWithSpendingOfRows() {
        val nov = f.rows.filter { !it.excluded && it.cashflowMonth == "2026-11" && it.accountName != "Side Wallet" }
        assertEquals(Spending.ofRows(nov), money(answer(spend())))
        assertNull(answer(spend()).note)
    }
}
