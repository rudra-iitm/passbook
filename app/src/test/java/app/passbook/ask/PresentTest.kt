package app.passbook.ask

import app.passbook.ui.NetWorth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/** How answers are set out: callouts, the chart each kind of question gets, source chips, next questions, and the text that is copied. */
class PresentTest {
    private val f = AskFixture
    private val l = f.ledger()
    private val known = Rules.Known.of(l)
    private fun money(q: AskQuery, ledger: Ledger = l) = ((Executor.run(q, ledger) as Outcome.Answered).answer.figure as Figure.Money).minor
    private val thisMonth = Period.Named(NamedPeriod.ThisMonth)
    private val spentThisMonth = AskQuery(Intent.Total, Measure.Spending, thisMonth)

    // ---- Callouts ----

    @Test fun aRunningMonthIsSetAgainstLastMonthByTheSameDay() {
        val a = f.answer(spentThisMonth)
        val then = money(spentThisMonth.copy(period = Period.Range(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 20))))
        val d = (a.figure as Figure.Money).minor - then
        val c = Callouts.vsLast(a, l)!!
        assertEquals("${Executor.rs(kotlin.math.abs(d))} ${if (d > 0) "more" else "less"} than by this day last month", c.text)
    }

    @Test fun aFinishedMonthIsSetAgainstTheWholeMonthBefore() {
        val q = AskQuery(Intent.Total, Measure.Spending, Period.Named(NamedPeriod.LastMonth))
        val c = Callouts.vsLast(f.answer(q), l)
        // The records begin in March, so September is there to compare with (as nothing).
        assertTrue(c!!.text, c.text.endsWith("than in September"))
        assertNull("a month before the records begin is not compared", Callouts.vsLast(f.answer(q.copy(period = Period.Month(YearMonth.of(2026, 3)))), l))
    }

    @Test fun aSliceSaysItsShareOfAllSpending() {
        val q = AskQuery(Intent.Total, Measure.Spending, thisMonth, filters = Filters(categories = listOf("Transport")))
        val part = money(q); val all = money(spentThisMonth)
        assertEquals("${Math.round(part * 100.0 / all)}% of this month's spending", Callouts.share(f.answer(q), l)!!.text)
        assertNull("the whole has no share", Callouts.share(f.answer(spentThisMonth), l))
    }

    @Test fun aShareIsRoundedHalfUpNeverCutDown() {
        fun spent(id: Long, rupees: Double, category: String, payee: String) = app.passbook.data.Seed.categories.first { it.name == category }.let { c ->
            app.passbook.data.TxnRow(id, f.at("2026-11-10"), -Math.round(rupees * 100), payee, c.id, c.name, c.kind, f.teal.name, f.teal.masked, true, "2026-11", payee, "cloud", "UPI", false) }
        fun shareOf(part: Double, rest: Double): String? {
            val ledger = Ledger(listOf(spent(1, part, "Groceries", "Greenleaf Mart"), spent(2, rest, "Rent", "Maple Court")), f.accounts, f.today, f.zone)
            return Callouts.share(f.answer(AskQuery(Intent.Total, Measure.Spending, thisMonth, filters = Filters(categories = listOf("Groceries"))), ledger), ledger)?.text
        }
        // ₹649 of ₹1,000 is 64.9 percent: said as 65, never cut down to 64. ₹157.60 of ₹1,000 is 15.76 percent: 16.
        assertEquals("65% of this month's spending", shareOf(649.0, 351.0))
        assertEquals("16% of this month's spending", shareOf(157.6, 842.4))
        assertEquals("64% of this month's spending", shareOf(644.9, 355.1))
        // Half a percent is 1; less than that is no share worth saying.
        assertEquals("1% of this month's spending", shareOf(5.0, 995.0))
        assertNull(shareOf(4.0, 996.0))
    }

    @Test fun onePaymentFarAboveThePayeesUsualIsCalledOut() {
        val big = f.ledger(f.rows + f.ride1.copy(id = 9001, amountMinor = -480_00, postedAt = f.at("2026-11-19")))
        val q = AskQuery(Intent.Largest, Measure.Spending, thisMonth, filters = Filters(payees = listOf("Venkat")))
        val c = Callouts.large(f.answer(q, big), big)!!
        assertEquals("About 4× what you usually pay R. Venkat (typically ₹120)", c.text)
        assertNull("an ordinary one is not", Callouts.large(f.answer(q), l))
    }

    @Test fun statementsAndNotCountedRowsAreSaid() {
        val eating = f.answer(AskQuery(Intent.List, Measure.Spending, thisMonth, filters = Filters(categories = listOf("Eating out"))))
        // The November dinner is not in a statement yet; the refund is.
        assertEquals("1 of 2 are in your November statements", Callouts.statements(eating)!!.text)
        val shopping = f.answer(AskQuery(Intent.Total, Measure.Spending, thisMonth, filters = Filters(categories = listOf("Shopping"))))
        assertEquals("1 row marked Not counted is left out", Callouts.notCounted(shopping, l)!!.text)
        assertNull(Callouts.notCounted(f.answer(AskQuery(Intent.Total, Measure.Spending, thisMonth, filters = Filters(categories = listOf("Health")))), l))
    }

    @Test fun neverMoreThanTwoCallouts() {
        f.rows.map { it.categoryName }.distinct().forEach { cat ->
            val a = f.answer(AskQuery(Intent.Total, Measure.Spending, thisMonth, filters = Filters(categories = listOfNotNull(cat))))
            assertTrue(Callouts.of(a, l).size <= Callouts.MAX)
        }
    }

    // ---- Charts by intent ----

    @Test fun eachKindOfQuestionGetsItsChart() {
        val trend = Present.chart(f.answer(AskQuery(Intent.Trend, Measure.Spending, Period.LastMonths(3))), l) as AskChart.Months
        assertEquals(listOf(false, false, true), trend.bars.map { it.partial })
        assertTrue(trend.bars.all { it.ask != null })
        val versus = Present.chart(f.answer(AskQuery(Intent.Compare, Measure.Spending, thisMonth, Period.Named(NamedPeriod.LastMonth))), l) as AskChart.Versus
        val d = versus.a.minor - versus.b.minor
        assertEquals("${Executor.rs(kotlin.math.abs(d))} ${if (d > 0) "more" else "less"}", versus.difference)
        assertEquals(money(AskQuery(Intent.Total, Measure.Spending, thisMonth)), versus.a.minor)
        val ranked = Present.chart(f.answer(AskQuery(Intent.Top, Measure.Spending, thisMonth, by = GroupBy.Payee)), l) as AskChart.Ranked
        assertEquals(1f, ranked.bars.first().fraction); assertTrue(ranked.bars.first().logo); assertEquals(RowMark.Payee(ranked.bars.first().label), ranked.bars.first().mark)
        val cum = Present.chart(f.answer(spentThisMonth), l) as AskChart.Cumulative
        assertEquals(20, cum.now.size); assertEquals(30, cum.days)
        assertEquals("the line ends at the answer's own figure", money(spentThisMonth), cum.now.last())
        assertEquals(money(spentThisMonth.copy(period = Period.Named(NamedPeriod.LastMonth))), cum.before!!.last())
        val nw = NetWorth(1_00_000_00, 50_000_00, 20_000_00, 0, "statement", emptyList())
        val split = Present.chart(f.answer(AskQuery(Intent.Balance, balance = BalanceOf.NetWorth), Ledger(f.rows, f.accounts, f.today, f.zone, f.tags, netWorth = nw)), Ledger(f.rows, f.accounts, f.today, f.zone, f.tags, netWorth = nw)) as AskChart.Split
        assertEquals(listOf("accounts", "networth", "cards"), split.parts.map { it.route })
        assertNull(Present.chart(f.answer(AskQuery(Intent.List, Measure.Spending, thisMonth)), l))
    }

    @Test fun aMonthOnlyDaysOldGetsNoBuildUpLine() {
        val early = Ledger(f.rows, f.accounts, LocalDate.of(2026, 11, 2), f.zone, f.tags)
        assertNull(Present.chart(f.answer(spentThisMonth, early), early))
    }

    @Test fun everyChartHasWordsForAScreenReader() {
        val a = f.answer(AskQuery(Intent.Trend, Measure.Spending, Period.LastMonths(3)))
        val alt = Present.alt(Present.chart(a, l)!!, a)
        assertTrue(alt, alt.startsWith("Bar chart, spending by month: ") && alt.contains("so far"))
    }

    // ---- Sources ----

    @Test fun sourceChipsComeFromTheRowsOwnProvenance() {
        val spans = listOf(StatementSpan(f.orbit.id, LocalDate.of(2026, 10, 15), LocalDate.of(2026, 11, 14)), StatementSpan(f.teal.id, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)))
        val ledger = Ledger(f.rows, f.accounts, f.today, f.zone, f.tags, statements = spans)
        val a = f.answer(AskQuery(Intent.List, Measure.Spending, thisMonth, filters = Filters(categories = listOf("Transport"))), ledger)
        // The cab is on the Orbit card, in its statement to 14 Nov; the metro on Teal, in its November one.
        val chips = Sources.of(a, ledger)
        assertEquals(listOf("2 transactions", "Teal ··3141 · Nov statement · 1 row", "Orbit ··2718 · Nov statement · 1 row", "Teal ··3141", "Orbit ··2718"), chips.map { it.label })
        assertEquals(listOf(null, "proof/1", "proof/2", "account/1", "card/2"), chips.map { it.route })
        val one = f.answer(AskQuery(Intent.Largest, Measure.Spending, thisMonth), ledger)
        assertEquals(SourceChip("Open the email it came from", SourceKind.Email, "txn/${f.novRent.id}"), Sources.of(one, ledger).last())
        // The dinner is in no statement; the refund after it falls past the end of the card's statement read so far.
        assertTrue("rows no read statement holds give no statement chip", Sources.of(f.answer(AskQuery(Intent.List, Measure.Spending, thisMonth, filters = Filters(categories = listOf("Eating out"))), ledger), ledger).none { it.kind == SourceKind.Statement })
    }

    // ---- Next questions ----

    private val asked = listOf(
        spentThisMonth,
        AskQuery(Intent.Total, Measure.Spending, thisMonth, filters = Filters(categories = listOf("Eating out"))),
        AskQuery(Intent.Total, Measure.Spending, Period.Named(NamedPeriod.All), filters = Filters(payees = listOf("Tamarind"))),
        AskQuery(Intent.List, Measure.Spending, Period.Named(NamedPeriod.LastMonth)),
        AskQuery(Intent.Top, Measure.Spending, thisMonth, by = GroupBy.Payee, n = 5),
        AskQuery(Intent.Compare, Measure.Spending, thisMonth, Period.Named(NamedPeriod.LastMonth)),
        AskQuery(Intent.Trend, Measure.Spending, Period.LastMonths(6)),
        AskQuery(Intent.Balance, balance = BalanceOf.NetWorth),
        AskQuery(Intent.Bills, bills = BillsShow.Next),
        AskQuery(Intent.Largest, Measure.Spending, thisMonth),
    )

    @Test fun everyNextQuestionIsReadByTheRulesAsWhatItSays() {
        asked.forEach { q ->
            FollowUps.of(q, f.today, known).forEach { chip ->
                assertEquals("${chip.label} after $q", chip.query, FollowUps.read(chip.question, q, f.today, known))
                assertFalse(chip.query == q)
            }
        }
    }

    @Test fun nextQuestionsFitTheAnswer() {
        val total = FollowUps.of(spentThisMonth, f.today, known)
        assertEquals(listOf("Last month", "This year", "Compare with last month", "By category", "By payee", "Only cards"), total.map { it.label })
        assertEquals(Period.Named(NamedPeriod.LastMonth), total[0].query.period)
        assertEquals("card", total.first { it.label == "Only cards" }.query.filters.account)
        val eating = FollowUps.of(asked[1], f.today, known)
        assertTrue(eating.all { it.query.filters.categories == listOf("Eating out") || it.query.intent == Intent.Compare })
        assertTrue(eating.any { it.label == "Compare with last month" && it.query.intent == Intent.Compare && it.query.filters.categories == listOf("Eating out") })
        val top = FollowUps.of(asked[4], f.today, known)
        assertTrue(top.any { it.label == "By category" && it.query.by == GroupBy.Category })
        assertTrue(FollowUps.of(asked[7], f.today, known).any { it.query.intent == Intent.Holdings })
    }

    @Test fun nextQuestionsKnowTheTagOrTitleAsked() {
        val titled = Ledger(f.rows, f.accounts, f.today, f.zone, f.tags, titles = mapOf(f.lunch.id to "Hair oil", f.novPharma.id to "Hair oil"))
        val k = Rules.Known.of(titled)
        fun read(q: String) = (Rules.parse(q, f.today, k) as Rules.Understood).query
        val tag = read("how much on hill trip this month")
        assertEquals(listOf("Hill trip"), tag.filters.tags)
        val next = FollowUps.of(tag, f.today, k)
        assertTrue(next.map { it.label }.toString(), next.any { it.label == "By month" && it.query.intent == Intent.Trend && it.query.filters.tags == tag.filters.tags })
        assertTrue(next.map { it.label }.toString(), next.any { it.label == "Its payees" && it.query.intent == Intent.Top && it.query.by == GroupBy.Payee && it.query.filters.tags == tag.filters.tags })
        assertEquals("its payees over the same month, not all time", tag.period, next.first { it.label == "Its payees" }.query.period)
        val trend = read("hill trip by month")
        assertTrue(FollowUps.of(trend, f.today, k).any { it.query.intent == Intent.Total && it.query.filters.tags == tag.filters.tags })
        val title = read("how much on hair oil this month")
        // A next question never drops the title it was about.
        FollowUps.of(title, f.today, k).forEach { assertEquals(it.label, "Hair oil", it.query.filters.text) }
        listOf(tag, trend, title).forEach { q -> FollowUps.of(q, f.today, k).forEach { chip -> assertEquals(chip.label, chip.query, FollowUps.read(chip.question, q, f.today, k)) } }
    }

    @Test fun categoriesRankedAsSharesOfAWholeAreARingPayeesAreBars() {
        val cats = Present.chart(f.answer(AskQuery(Intent.Top, Measure.Spending, thisMonth, by = GroupBy.Category, n = 20)), l) as AskChart.Ranked
        assertTrue(cats.donut)
        assertFalse("the top two of more are not the whole", (Present.chart(f.answer(AskQuery(Intent.Top, Measure.Spending, thisMonth, by = GroupBy.Category, n = 2)), l) as AskChart.Ranked).donut)
        val payees = Present.chart(f.answer(AskQuery(Intent.Top, Measure.Spending, thisMonth, by = GroupBy.Payee)), l) as AskChart.Ranked
        assertFalse(payees.donut)
    }

    // ---- Copy and share ----

    @Test fun copiedTextIsTheQuestionTheSentenceAndWhatWasCounted() {
        val a = f.answer(spentThisMonth)
        val text = AnswerText.of("how much did I spend this month?", Outcome.Answered(a), Source.Rules, listOf("₹10 more than by this day last month"))
        assertEquals(listOf("Q: how much did I spend this month?", "", a.sentence, "₹10 more than by this day last month", a.restatement, "", "Understood on this phone, worked out by Passbook from my own records."), text.lines())
        assertTrue(AnswerText.of("buy gold?", Outcome.Advice(AskFlow.NO_ADVICE), null).contains(AskFlow.NO_ADVICE))
    }

    @Test fun blocksComeInTheirOrder() {
        val b = Present.blocks(f.answer(spentThisMonth), l, known)
        assertTrue(b.first() is Block.Headline)
        val kinds = b.map { it::class.simpleName }
        assertTrue(kinds.toString(), kinds.indexOf("Chart") < kinds.indexOf("Txns") && kinds.indexOf("Txns") < kinds.indexOf("Sources") && kinds.last() == "FollowUps")
        assertEquals(AskFlow.SHOWN, (b.first { it is Block.Txns } as Block.Txns).rows.size)
        val top = Present.blocks(f.answer(asked[4]), l, known)
        assertTrue("a ranked chart stands for its table", top.none { it is Block.Table } && top.any { it is Block.Chart })
    }

    @Test fun theStructuredQueryReadsInPlainWords() {
        val lines = QueryWords.lines(AskQuery(Intent.Total, Measure.Spending, thisMonth, filters = Filters(categories = listOf("Transport"), modes = listOf("UPI"))), f.today).toMap()
        assertEquals("total", lines["Asked for"]); assertEquals("spending", lines["Counting"]); assertEquals("1–20 Nov 2026", lines["Over"])
        assertEquals("Transport", lines["Categories"]); assertEquals("UPI", lines["Paid by"])
        assertNotNull(QueryJson.encode(AskQuery(Intent.Total)))
    }
}
